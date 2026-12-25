package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RejectReason.TOO_LATE
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.SKIPPED
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.test.Test

/**
 * T-7 (AC-15, AC-16; Tasks "Task status and repetition" rule 4, Views
 * "Postpone"): MarkDone, MarkSkipped (also late) and PostponeReminder.
 * Scenarios and the contract are described on [PlanServerTest].
 */
class MarkAndPostponeActionsTest : PlanServerTest() {
    // ---- MarkDone and MarkSkipped ----

    @Test
    fun `AC-15 MarkDone marks today's occurrence Done and leaves it on its day`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))

            postActions(alice.token, Action.MarkDone("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", D)
            stored.status shouldBe DONE
            stored.date shouldBe D
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-15 MarkSkipped marks today's occurrence Skipped and leaves it on its day`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))

            postActions(alice.token, Action.MarkSkipped("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", D)
            stored.status shouldBe SKIPPED
            stored.date shouldBe D
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-15 MarkDone marks an occurrence of a repeating task done late, 3 days back, and only that one`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(day(3), time(9)))

            postActions(alice.token, Action.MarkDone("c1", "r", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "r", D).status shouldBe DONE
            occurrence(alice.id, "r", day(1)).status shouldNotBe DONE
            occurrence(alice.id, "r", day(3)).status shouldBe PLANNED
        }

    @Test
    fun `AC-15 MarkSkipped marks an occurrence skipped late, 3 days back`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(day(3), time(9)))

            postActions(alice.token, Action.MarkSkipped("c1", "r", day(1))).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "r", day(1)).status shouldBe SKIPPED
        }

    @Test
    fun `AC-15 marking done late is still allowed exactly 7 days back`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(day(7), time(9)))

            postActions(alice.token, Action.MarkDone("c1", "r", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "r", D).status shouldBe DONE
        }

    @Test
    fun `AC-15 marking done or skipped 8 days back is rejected TOO_LATE and changes nothing`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(day(8), time(9)))
            tick(alice.token, plan)
            val before = occurrence(alice.id, "r", D)

            val response =
                postActions(
                    alice.token,
                    Action.MarkDone("c1", "r", D),
                    Action.MarkSkipped("c2", "r", D),
                    Action.MarkDone("c3", "r", day(2)),
                )

            response.results() shouldContainExactly
                listOf(rejected("c1", TOO_LATE), rejected("c2", TOO_LATE), applied("c3"))
            occurrence(alice.id, "r", D) shouldBe before
            occurrence(alice.id, "r", day(2)).status shouldBe DONE
        }

    @Test
    fun `AC-15 MarkDone takes a waiting task off the waiting list`() =
        withServer {
            val alice = withBWaiting()

            postActions(alice.token, Action.MarkDone("c1", "b", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "b", D).status shouldBe DONE
        }

    @Test
    fun `AC-15 skipping a task frees room, so a waiting task is placed on that day`() =
        withServer {
            val alice = withBWaiting()
            clock.setTo(at(day(1), time(9)))

            postActions(alice.token, Action.MarkSkipped("c1", "a", day(1))).results() shouldContainExactly
                listOf(applied("c1"))

            val b = occurrence(alice.id, "b", D)
            b.status shouldBe PLANNED
            b.date shouldBe day(1)
        }

    @Test
    fun `AC-16 Done on a deleted task is rejected TASK_NOT_FOUND and the actions after it still apply`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"), planTask("t2"))

            val response =
                postActions(
                    alice.token,
                    delete("c1", "t1"),
                    Action.MarkDone("c2", "t1", D),
                    Action.MarkDone("c3", "t2", D),
                )

            response.results() shouldContainExactly
                listOf(applied("c1"), rejected("c2", TASK_NOT_FOUND), applied("c3"))
            occurrence(alice.id, "t2", D).status shouldBe DONE
        }

    @Test
    fun `AC-16 an action on an occurrence that does not exist is rejected TASK_NOT_FOUND and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            val before = plans.occurrences(alice.id)
            val noSuchDay = day(3)

            val actions =
                listOf(
                    Action.MarkDone("c1", "t1", noSuchDay),
                    Action.MarkSkipped("c2", "t1", noSuchDay),
                    Action.PostponeReminder("c3", "t1", noSuchDay, 15),
                    Action.MoveByHand("c4", "t1", noSuchDay, day(5), null),
                    Action.ReplanExpired("c5", "t1", noSuchDay),
                    Action.MarkDone("c6", "missing", day(2)),
                    Action.MarkSkipped("c7", "missing", day(2)),
                    Action.PostponeReminder("c8", "missing", day(2), 30),
                    Action.MoveByHand("c9", "missing", day(2), day(5), null),
                    Action.Unanchor("c10", "missing"),
                    Action.ReplanExpired("c11", "missing", day(2)),
                    Action.UnmarkDone("c12", "t1", noSuchDay),
                    Action.UnmarkDone("c13", "missing", day(2)),
                )
            val response = postActions(alice.token, *actions.toTypedArray())

            response.results() shouldContainExactly actions.map { rejected(it.clientActionId, TASK_NOT_FOUND) }
            plans.occurrences(alice.id) shouldContainExactly before
            plans.moves(alice.id).shouldBeEmpty()
        }

    // ---- PostponeReminder ----

    @Test
    fun `AC-15 PostponeReminder keeps the task on its slot and records the postponed time`() =
        withServer {
            clock.setTo(at(D, time(7)))
            val alice = signedIn(plan, planTask("t1", time = time(8)))
            clock.setTo(at(D, time(8)))

            postActions(alice.token, Action.PostponeReminder("c1", "t1", D, 60)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", D)
            stored.date shouldBe D
            stored.time shouldBe time(8)
            stored.status shouldBe PLANNED
            stored.postponedTo shouldBe time(9)
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-15 after a postpone re-planning waits until the grace period after the postponed time`() =
        withServer {
            clock.setTo(at(D, time(7)))
            val alice = signedIn(plan, planTask("t1", time = time(8)))
            clock.setTo(at(D, time(8)))
            postActions(alice.token, Action.PostponeReminder("c1", "t1", D, 60))

            clock.setTo(at(D, time(9, 30)))
            tick(alice.token, plan)
            withClue("09:30, inside the grace period after 09:00") {
                occurrence(alice.id, "t1", D).let { it.date to it.time } shouldBe (D to time(8))
                movesOf(alice.id, "t1").shouldBeEmpty()
            }

            clock.setTo(at(D, time(10, 30)))
            tick(alice.token, plan)
            withClue("10:30, past the grace period after 09:00") {
                val moves = movesOf(alice.id, "t1")
                moves shouldHaveSize 1
                moves.single().fromDate shouldBe D
                moves.single().fromTime shouldBe time(8)
                moves.single().reason shouldBe MoveReasonDto.Automatic
                occurrence(alice.id, "t1", D).let { it.date to it.time } shouldNotBe (D to time(8))
            }
        }

    @Test
    fun `AC-15 an Anchored task's reminder can be postponed and the task stays on its slot`() =
        withServer {
            clock.setTo(at(D, time(7)))
            val alice = signedIn(plan, planTask("med", time = time(8), anchored = true))
            clock.setTo(at(D, time(8)))

            postActions(alice.token, Action.PostponeReminder("c1", "med", D, 15)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "med", D)
            stored.date shouldBe D
            stored.time shouldBe time(8)
            stored.postponedTo shouldBe time(8, 15)
            movesOf(alice.id, "med").shouldBeEmpty()
        }
}
