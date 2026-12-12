package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.PlanSettingsDto
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.domain.Priority
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.ReplanJobsServerTest
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Issue #60: a task pushed off today stays off today (server AC-15, AC-17,
 * AC-18; spec 001 AC-10, AC-17, AC-20; *Tasks* "Push the rest of the day":
 * pushed tasks are placed by the re-planning rules "starting tomorrow").
 *
 * A push that finds no room in the look-ahead sends a task to the waiting
 * list. The server then re-plans after the batch (AC-17), after every later
 * batch, and on its own schedule (AC-22), and each of those runs tries the
 * waiting list again. None of them may put the pushed task back on today,
 * even when today has room; from tomorrow on it is placed as soon as room
 * appears. This follows the owner's answer to #39 for tasks taken off today
 * (never placed later the same day, only on later days). Anchored tasks stay
 * where they are throughout.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00); "D" is Tuesday 15 December 2026. These tests drive scheduled
 * re-plans through [ReplanJobsServerTest.jobs] with the test clock, with no
 * scheduler thread running.
 */
class PushedStaysOffTodayTest : ReplanJobsServerTest() {
    /**
     * The scenario of issue #60 (as found while writing the T-9 tests): every
     * day holds 1 task and busy time uses every day's energy, except on D and
     * D+1, where it is paused. D has no other busy time, so D has room.
     */
    private val tight: PlanSettingsDto =
        settings(energyPerDay = 10, tasksPerDay = 1, busy = busyAllDayEnergy(10, D, day(1)))

    /**
     * At 14:00 on D, movable "a" (Normal) and "b" (Low) are open on D. The
     * push puts "a" on D+1 (Normal goes first) and "b" on the waiting list, as
     * no later day in the look-ahead has room. D is then empty.
     */
    private suspend fun ApplicationTestBuilder.pushedBToWaiting(): User {
        clock.setTo(at(D, time(14)))
        val user = signedIn(tight, planTask("a"), planTask("b", priority = Priority.LOW))
        push(user)
        withClue("precondition: the push sent a to D+1 and b to the waiting list") {
            movesOf(user.id, "a").filter { it.reason == MoveReasonDto.Push }.map { it.to } shouldContainExactly
                listOf(MoveTargetDto.Slot(day(1), null))
            movesOf(user.id, "b").filter { it.reason == MoveReasonDto.Push }.map { it.to } shouldContainExactly
                listOf(MoveTargetDto.Waiting)
        }
        return user
    }

    private suspend fun ApplicationTestBuilder.push(user: User) {
        withClue("the push") {
            postActions(user.token, Action.PushRestOfToday("push-${user.id}", D)).results() shouldContainExactly
                listOf(applied("push-${user.id}"))
        }
    }

    /** No stored occurrence of [taskId] is Planned on D, and no stored move put it on D. */
    private fun assertOffToday(
        user: User,
        taskId: String,
    ) {
        withClue("$taskId was pushed off today and must not be Planned on it again") {
            occurrencesOf(user.id, taskId).filter { it.date == D && it.status == PLANNED }.shouldBeEmpty()
        }
        withClue("no move puts $taskId back on today") {
            movesOf(user.id, taskId).filter { (it.to as? MoveTargetDto.Slot)?.date == D }.shouldBeEmpty()
        }
    }

    @Test
    fun `AC-17 the re-plan after the push batch does not put a pushed waiting task back on today`() =
        withServer {
            val alice = pushedBToWaiting()

            assertOffToday(alice, "b")
            occurrence(alice.id, "b", D).status shouldBe WAITING
        }

    @Test
    fun `AC-17 a later batch the same day does not put a pushed waiting task on today`() =
        withServer {
            val alice = pushedBToWaiting()
            clock.setTo(at(D, time(16)))

            tick(alice.token, tight)

            assertOffToday(alice, "b")
            occurrence(alice.id, "b", D).status shouldBe WAITING
        }

    @Test
    fun `AC-22 a scheduled re-plan later the same day does not put a pushed waiting task on today`() =
        withServer {
            val alice = pushedBToWaiting()
            // At 14:30 the user adds movable "c" at 15:00 on D, so a scheduled re-plan is due at 16:00.
            // That run moves "c" off D, which leaves D with room again.
            clock.setTo(at(D, time(14, 30)))
            withClue("adding c") {
                postActions(alice.token, add("add-c", planTask("c", time = time(15)))).results() shouldContainExactly
                    listOf(applied("add-c"))
            }
            withClue("precondition: a re-plan is scheduled at c's grace end") {
                jobs.nextRunFor(alice.id) shouldBe at(D, time(16))
            }

            clock.setTo(at(D, time(16)))
            jobs.runDue()

            withClue("precondition: the scheduled run happened and took c off its 15:00 slot") {
                val c = occurrence(alice.id, "c", D)
                (c.status to c.time) shouldNotBe (PLANNED to time(15))
            }
            assertOffToday(alice, "b")
        }

    @Test
    fun `AC-17 a pushed waiting task is placed from tomorrow on when room appears the same day`() =
        withServer {
            val alice = pushedBToWaiting()
            // At 16:00 the user raises every day to 2 tasks: D (empty) and D+1 (holding "a") both have room.
            clock.setTo(at(D, time(16)))
            val roomier = settings(energyPerDay = 10, tasksPerDay = 2, busy = busyAllDayEnergy(10, D, day(1)))

            tick(alice.token, roomier)

            assertOffToday(alice, "b")
            val b = occurrence(alice.id, "b", D)
            (b.status to b.date) shouldBe (PLANNED to day(1))
            movesOf(alice.id, "b").map { it.to } shouldContain MoveTargetDto.Slot(day(1), null)
        }

    @Test
    fun `AC-18 an Anchored task left today stays on its day and time while the pushed task stays off today`() =
        withServer {
            // Each day holds 2 tasks. D: Anchored "m" at 20:00, movable "a" and "b" (Low).
            // D+1 already holds Anchored "n", so it takes "a" only; later days have no energy.
            clock.setTo(at(D, time(14)))
            val twoADay = settings(energyPerDay = 10, tasksPerDay = 2, busy = busyAllDayEnergy(10, D, day(1)))
            val alice =
                signedIn(
                    twoADay,
                    planTask("m", time = time(20), anchored = true),
                    planTask("a"),
                    planTask("b", priority = Priority.LOW),
                    planTask("n", date = day(1), anchored = true),
                )
            val mBefore = occurrence(alice.id, "m", D)
            val nBefore = occurrence(alice.id, "n", day(1))

            push(alice)

            withClue("precondition: the push sent b to the waiting list") {
                movesOf(alice.id, "b").filter { it.reason == MoveReasonDto.Push }.map { it.to } shouldContainExactly
                    listOf(MoveTargetDto.Waiting)
            }
            assertOffToday(alice, "b")
            occurrence(alice.id, "m", D) shouldBe mBefore
            occurrence(alice.id, "n", day(1)) shouldBe nBefore
            movesOf(alice.id, "m").shouldBeEmpty()
            movesOf(alice.id, "n").shouldBeEmpty()
        }
}
