package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RejectReason.TOO_LATE
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.planner.Planner
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.BeforeAll
import kotlin.test.BeforeTest

/**
 * Base for the T-7 action tests (AC-13 to AC-16 for the nine plan actions;
 * Tasks "Task status and repetition", "Push the rest of the day, manual moves
 * and history", "Expired tasks"; Views "Postpone"): what each plan action
 * does through `POST /api/actions`, and its rejection reasons.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00, missed tasks re-planned the same day, 30 minutes after a task's 30,
 * late marking 7 days); "D" is Tuesday 15
 * December 2026 and "D+n" the days after it. Stored effects are read through
 * `PlanStore` (contract on `PlanTestSupport`) and `TaskStore`.
 *
 * Contract assumed here (for the implementer), beyond `ActionsRouteTest`:
 * - Occurrences are named by task id and repeat date. One the account does
 *   not have (no such task, another account's task, or a date the task's rule
 *   never gave) gets `Rejected(TASK_NOT_FOUND)`, for every action that names one.
 *   Before the account has plan settings, an action naming a task it has gets
 *   `Rejected(NOT_APPLICABLE)` instead (T-7a, `NoPlanSettingsYetTest`).
 * - `MarkDone` / `MarkSkipped` set the status to Done / Skipped, also for a
 *   Missed or Waiting occurrence and up to 7 days back (the late-marking
 *   limit: today minus 7 days is still allowed). Older gets `TOO_LATE`.
 * - `PostponeReminder` keeps the occurrence on its slot and sets
 *   `postponedTo`; re-planning waits until the task's duration and the grace
 *   period after it.
 *   Anchored occurrences can be postponed too.
 * - `MoveByHand` puts a movable occurrence on any day, also over capacity,
 *   Planned and hand-placed, and stores a move with reason `ByHand` and
 *   actor `USER`.
 * - `Unanchor` sets the task's `anchored` to false and changes nothing else.
 * - `PushRestOfToday` does what `Planner.pushRestOfDay` does; each placing
 *   move is stored with reason `Push`.
 * - `UndoMoves` does what `Planner.undoMoves` does, and stores one move per
 *   undone move with reason `Undo` and actor `USER`, from where the move put
 *   the occurrence to where it is put back. A move id the account does not
 *   have is rejected, the same way for another account's move.
 * - `ReplanExpired` applies only to an Expired occurrence (else
 *   `NOT_APPLICABLE`) and puts it back in the plan, only this time: that
 *   occurrence ignores its Done by date and the task keeps it (T-7a,
 *   `ReplanExpiredOnlyThisTimeTest`).
 * - `UpdatePlanSettings` stores the settings exactly as sent; a time zone
 *   that is not an IANA region name gets 400 (T-7a, `PlanSettingsActionTest`).
 * - Each of these actions is recorded for idempotency: sent again with the
 *   same id, it gets its first result and is not applied again.
 */
abstract class PlanServerTest {
    companion object {
        /** Starts the test database before any test runs (see `AuthLinkRouteTest`). */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        const val UNKNOWN_MOVE_ID = 999_999_999L
    }

    protected val clock = MutableClock(at(D, time(9)))
    protected val plan = settings()

    data class User(
        val token: String,
        val id: Long,
    )

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    protected fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                // No scheduler thread: here re-planning only follows action batches (T-10).
                module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer(), jobsPollingInterval = null)
            }
            block()
        }

    /** Signs in [email], stores [settings] and adds [tasks] in one batch. */
    protected suspend fun ApplicationTestBuilder.signedIn(
        settings: PlanSettingsDto,
        vararg tasks: TaskDto,
        email: String = "alice@example.test",
    ): User {
        val token = signIn(email, clock)
        val actions =
            listOf(Action.UpdatePlanSettings("setup-settings", settings)) +
                tasks.mapIndexed { index, task -> add("setup-$index", task) }
        withClue("setup") {
            postActions(token, *actions.toTypedArray()).results() shouldContainExactly
                actions.map { applied(it.clientActionId) }
        }
        return User(token, accountIdOf(email))
    }

    /**
     * Every day is full of busy-time energy except D+1, where the Anchored task
     * "a" fills the one task a day may hold. Movable "b" is open on D. When D
     * ends (22:30) "b" finds no slot and goes to the waiting list.
     */
    protected val waitingPlan = settings(energyPerDay = 10, tasksPerDay = 1, busy = busyAllDayEnergy(10, day(1)))

    protected suspend fun ApplicationTestBuilder.withBWaiting(): User {
        clock.setTo(at(D, time(9)))
        val user = signedIn(waitingPlan, planTask("a", date = day(1), anchored = true), planTask("b"))
        clock.setTo(at(D, time(22, 30)))
        tick(user.token, waitingPlan)
        withClue("precondition: b waits") { occurrence(user.id, "b", D).status shouldBe WAITING }
        return user
    }

    /** Movable "e", open on D with Done by D, expires when D ends (22:30). */
    protected suspend fun ApplicationTestBuilder.withEExpired(): User {
        clock.setTo(at(D, time(9)))
        val user = signedIn(plan, planTask("e", doneBy = D))
        clock.setTo(at(D, time(22, 30)))
        tick(user.token, plan)
        withClue("precondition: e expired") { occurrence(user.id, "e", D).status shouldBe EXPIRED }
        return user
    }

    /** An Anchored daily task "r", open for the day, from D. */
    protected val dailyAnchored = planTask("r", anchored = true, repeat = RepeatRuleDto.Daily)

    /** At 14:00 on D: two movable tasks left today, two Anchored ones, one done, one on another day. */
    protected suspend fun ApplicationTestBuilder.withDayToPush(): User {
        clock.setTo(at(D, time(14)))
        val user =
            signedIn(
                plan,
                planTask("p1"),
                planTask("p2", time = time(16)),
                planTask("x", anchored = true),
                planTask("y", time = time(20), anchored = true),
                planTask("z"),
                planTask("o", date = day(3)),
            )
        postActions(user.token, Action.MarkDone("setup-done", "z", D))
        return user
    }
}
