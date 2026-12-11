package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason.ANCHORED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.Priority
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.MutableClock
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalTime
import org.junit.jupiter.api.BeforeAll
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-7 (AC-18, with AC-16; CLAUDE.md hard gate, Tasks "Anchor icon"): no
 * server code path moves an Anchored occurrence. Only `Unanchor` changes it,
 * after which it is an ordinary task.
 *
 * "Not moved" means: every occurrence of an Anchored task stays on the day
 * its repeat rule gave it, at the task's time, and no move is stored for it.
 *
 * Contract assumed here (for the implementer):
 * - `MoveByHand` and `UndoMoves` that would move an occurrence of a task
 *   that is Anchored now get `Rejected(ANCHORED)` and change nothing.
 * - `PushRestOfToday` and the planner after each batch leave Anchored
 *   occurrences where they are; at the end of its day an undone one is Missed.
 *
 * Scenarios: "D" is Tuesday 15 December 2026; times are the user's (Copenhagen).
 */
class AnchoredGuardTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val clock = MutableClock(at(D, time(9)))
    private val plan = settings()

    private data class User(
        val token: String,
        val id: Long,
    )

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                // No scheduler thread: here re-planning only follows action batches (T-10).
                module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer(), jobsPollingInterval = null)
            }
            block()
        }

    private suspend fun ApplicationTestBuilder.signedIn(
        settings: PlanSettingsDto,
        vararg tasks: TaskDto,
    ): User {
        val token = signIn("alice@example.test", clock)
        val actions =
            listOf(Action.UpdatePlanSettings("setup-settings", settings)) +
                tasks.mapIndexed { index, task -> add("setup-$index", task) }
        withClue("setup") {
            postActions(token, *actions.toTypedArray()).results() shouldContainExactly
                actions.map { applied(it.clientActionId) }
        }
        return User(token, accountIdOf("alice@example.test"))
    }

    /** Every occurrence of [taskId] is on its own day at [time], and no move was ever stored for it. */
    private fun shouldNotHaveMoved(
        user: User,
        taskId: String,
        time: LocalTime?,
    ) {
        withClue("Anchored $taskId") {
            val stored = occurrencesOf(user.id, taskId)
            stored.shouldNotBeEmpty()
            stored.forEach { occurrence ->
                withClue(occurrence.repeatDate) {
                    (occurrence.date to occurrence.time) shouldBe (occurrence.repeatDate to time)
                }
            }
            movesOf(user.id, taskId).shouldBeEmpty()
        }
    }

    private val pill = planTask("pill", anchored = true, repeat = RepeatRuleDto.Daily)
    private val dentist = planTask("dentist", time = time(10), anchored = true)

    @Test
    fun `AC-18 MoveByHand of an Anchored task is rejected ANCHORED, changes nothing, and later actions still apply`() =
        withServer {
            val alice = signedIn(plan, dentist, planTask("t1", date = day(2)))

            val response =
                postActions(
                    alice.token,
                    Action.MoveByHand("c1", "dentist", D, day(1), time(10)),
                    Action.MoveByHand("c2", "dentist", D, D, time(14)),
                    Action.MoveByHand("c3", "t1", day(2), day(4), null),
                )

            response.results() shouldContainExactly
                listOf(rejected("c1", ANCHORED), rejected("c2", ANCHORED), applied("c3"))
            shouldNotHaveMoved(alice, "dentist", time(10))
            occurrence(alice.id, "t1", day(2)).date shouldBe day(4)
        }

    @Test
    fun `AC-18 PushRestOfToday leaves Anchored tasks on today`() =
        withServer {
            clock.setTo(at(D, time(14)))
            val alice = signedIn(plan, pill, planTask("evening-pill", time = time(20), anchored = true), planTask("m"))

            postActions(alice.token, Action.PushRestOfToday("c1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            shouldNotHaveMoved(alice, "pill", null)
            shouldNotHaveMoved(alice, "evening-pill", time(20))
            occurrence(alice.id, "pill", D).status shouldBe PLANNED
            occurrence(alice.id, "m", D).date shouldBeGreaterThan D
        }

    @Test
    fun `AC-18 the planner after a batch never moves an Anchored task, and at the end of its day it is Missed`() =
        withServer {
            val alice = signedIn(plan, pill, dentist)

            clock.setTo(at(D, time(11, 30)))
            tick(alice.token, plan)
            withClue("11:30, past the dentist's grace period") { shouldNotHaveMoved(alice, "dentist", time(10)) }

            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)

            shouldNotHaveMoved(alice, "pill", null)
            shouldNotHaveMoved(alice, "dentist", time(10))
            occurrence(alice.id, "pill", D).status shouldBe MISSED
            occurrence(alice.id, "dentist", D).status shouldBe MISSED
        }

    @Test
    fun `AC-18 an Anchored task is never moved aside to make room for a more important one`() =
        withServer {
            val onePerDay = settings(tasksPerDay = 1)
            val urgent = planTask("form", priority = Priority.HIGH, doneBy = day(1))
            val alice = signedIn(onePerDay, pill, urgent)
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, onePerDay)

            shouldNotHaveMoved(alice, "pill", null)
            withClue("the form goes on its Done by day, even over") {
                occurrence(alice.id, "form", D).date shouldBe day(1)
            }
        }

    @Test
    fun `AC-18 UndoMoves never moves an occurrence of a task that is Anchored now`() =
        withServer {
            val t1 = planTask("t1", date = day(2))
            val alice = signedIn(plan, t1)
            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(4), null))
            val handMove = movesOf(alice.id, "t1").single()
            postActions(alice.token, edit("c2", t1.copy(anchored = true))).results() shouldContainExactly
                listOf(applied("c2"))

            postActions(alice.token, Action.UndoMoves("c3", listOf(handMove.id))).results() shouldContainExactly
                listOf(rejected("c3", ANCHORED))

            occurrence(alice.id, "t1", day(2)).date shouldBe day(4)
            movesOf(alice.id, "t1") shouldContainExactly listOf(handMove)
        }

    @Test
    fun `AC-18 after Unanchor the task is re-planned like any other task`() =
        withServer {
            val alice = signedIn(plan, planTask("a", anchored = true))
            clock.setTo(at(D, time(21)))
            postActions(alice.token, Action.Unanchor("c1", "a")).results() shouldContainExactly listOf(applied("c1"))

            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)

            occurrence(alice.id, "a", D).date shouldBeGreaterThan D
            movesOf(alice.id, "a").single().reason shouldBe MoveReasonDto.Automatic
        }

    @Test
    fun `AC-18 no action and no planner run over two days moves an Anchored task`() =
        withServer {
            val alice = signedIn(plan, pill, dentist, planTask("m1"), planTask("m2", time = time(9, 30)))

            clock.setTo(at(D, time(11, 30)))
            val response =
                postActions(
                    alice.token,
                    Action.MoveByHand("c1", "dentist", D, day(1), time(10)),
                    Action.MoveByHand("c2", "pill", D, day(1), null),
                    Action.MoveByHand("c3", "pill", day(2), day(3), null),
                    Action.PostponeReminder("c4", "dentist", D, 15),
                    Action.PushRestOfToday("c5", D),
                    Action.ReplanExpired("c6", "dentist", D),
                    Action.MarkDone("c7", "pill", D),
                    edit("c8", dentist.copy(title = "Tandlæge, ny adresse")),
                )
            response.results() shouldContainExactly
                listOf(
                    rejected("c1", ANCHORED),
                    rejected("c2", ANCHORED),
                    rejected("c3", ANCHORED),
                    applied("c4"),
                    applied("c5"),
                    rejected("c6", NOT_APPLICABLE),
                    applied("c7"),
                    applied("c8"),
                )

            clock.setTo(at(D, time(12)))
            val pushed = plans.moves(alice.id).map { it.id }
            postActions(alice.token, Action.UndoMoves("c9", pushed)).results() shouldContainExactly
                listOf(applied("c9"))

            listOf(at(D, time(22, 30)), at(day(1), time(9)), at(day(1), time(22, 30))).forEach { now ->
                clock.setTo(now)
                tick(alice.token, plan)
            }

            shouldNotHaveMoved(alice, "pill", null)
            shouldNotHaveMoved(alice, "dentist", time(10))
            occurrence(alice.id, "dentist", D).status shouldBe MISSED
            occurrence(alice.id, "pill", day(1)).status shouldBe MISSED
        }
}
