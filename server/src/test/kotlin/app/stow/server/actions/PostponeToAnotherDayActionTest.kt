package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason.ANCHORED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.SKIPPED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.planner.Planner
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plannerInput
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * T-31 (spec 003 AC-47, AC-24 "Another day"; OQ-2 (a) #71; CLAUDE.md
 * "Anchored tasks never move"): `PostponeToAnotherDay(taskId, repeatDate)`
 * through `POST /api/actions`.
 *
 * Contract assumed here (for the implementer), beyond [PlanServerTest]:
 * - `Action.PostponeToAnotherDay(clientActionId, taskId, repeatDate)` re-plans
 *   that one occurrence at once as `Planner.postponeToAnotherDay(input,
 *   occurrence, now)` does (the push rules, searching from tomorrow: the first
 *   day with room, else the waiting list), at the clock's "now".
 * - Its move is stored with reason `MoveReasonDto.Postponed` (wire name
 *   "postponed") and actor `USER`, made at "now"; nothing else is moved.
 * - An occurrence of a task that is Anchored now gets `Rejected(ANCHORED)`;
 *   a Done, Skipped or Expired one gets `Rejected(NOT_APPLICABLE)`. Both
 *   change nothing and store no move.
 * - An occurrence the account does not have gets `Rejected(TASK_NOT_FOUND)`.
 * - `UndoMoves` of the postpone move brings the occurrence back (as for the
 *   other moves, [MoveActionsTest]).
 *
 * Scenarios: "D" is Tuesday 15 December 2026, 09:00 in Copenhagen unless a
 * test says otherwise; 20 points and 10 tasks a day.
 */
class PostponeToAnotherDayActionTest : PlanServerTest() {
    // ---- where it lands ----

    @Test
    fun `AC-47 PostponeToAnotherDay puts a task due today on tomorrow when tomorrow has room`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", D)
            (stored.date to stored.status) shouldBe (day(1) to PLANNED)
            stored.moveCount shouldBe 1
        }

    @Test
    fun `AC-47 PostponeToAnotherDay never puts a fixed-time task later today even when today has room`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(16)))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", D).date shouldBe day(1)
        }

    @Test
    fun `AC-47 PostponeToAnotherDay skips a full tomorrow and lands on the first day with room`() =
        withServer {
            val onePerDay = settings(tasksPerDay = 1)
            val alice = signedIn(onePerDay, planTask("a", date = day(1), anchored = true), planTask("t1"))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", D).date shouldBe day(2)
            occurrence(alice.id, "a", day(1)).date shouldBe day(1)
        }

    @Test
    fun `AC-47 PostponeToAnotherDay puts the task on the waiting list when no day has room`() =
        withServer {
            // Each day holds 2 points; the task needs 3, so no day in the look-ahead fits it.
            val twoPoints = settings(energyPerDay = 2)
            val alice = signedIn(twoPoints, planTask("t1", energy = 3))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", D).status shouldBe WAITING
        }

    @Test
    fun `AC-47 PostponeToAnotherDay places the task where the shared planner places it`() =
        withServer {
            val alice = withDayToPush()
            val now = at(D, time(14))
            val input = plannerInput(alice.id, now)
            val p2 = input.occurrences.single { it.taskId.value == "p2" }
            val expected = Planner.postponeToAnotherDay(input, p2, input.now).occurrences
            val planned = expected.single { it.taskId.value == "p2" }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "p2", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "p2", D)
            Triple(stored.date, stored.time, stored.status) shouldBe Triple(planned.date, planned.time, planned.status)
        }

    // ---- only this one occurrence ----

    @Test
    fun `AC-47 PostponeToAnotherDay moves only the named task and leaves the rest of today`() =
        withServer {
            val alice = withDayToPush()

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "p1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "p1", D).date shouldBe day(1)
            listOf("p2", "x", "y", "z").forEach { id ->
                withClue(id) {
                    occurrence(alice.id, id, D).date shouldBe D
                    movesOf(alice.id, id).shouldBeEmpty()
                }
            }
            occurrence(alice.id, "p2", D).time shouldBe time(16)
        }

    @Test
    fun `AC-47 PostponeToAnotherDay moves only this time of a weekly task`() =
        withServer {
            val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))
            val alice = signedIn(plan, weekly)
            val nextWeekBefore = occurrence(alice.id, "w", day(7))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "w", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "w", D).date shouldBe day(1)
            occurrence(alice.id, "w", day(7)) shouldBe nextWeekBefore
            movesOf(alice.id, "w") shouldHaveSize 1
        }

    // ---- the stored move ----

    @Test
    fun `AC-47 the postpone is stored as a move with reason postponed by the user`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))

            movesOf(alice.id, "t1").map(::withoutId) shouldContainExactly
                listOf(
                    MoveDto(
                        id = 0,
                        taskId = "t1",
                        fromDate = D,
                        fromTime = null,
                        to = MoveTargetDto.Slot(day(1), null),
                        reason = MoveReasonDto.Postponed,
                        actor = ActorDto.USER,
                        madeAt = kotlinInstant(at(D, time(9))),
                    ),
                )
        }

    @Test
    fun `AC-47 a postpone to the waiting list is stored with reason postponed by the user`() =
        withServer {
            val twoPoints = settings(energyPerDay = 2)
            val alice = signedIn(twoPoints, planTask("t1", energy = 3))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))

            val move = movesOf(alice.id, "t1").single()
            move.to shouldBe MoveTargetDto.Waiting
            move.reason shouldBe MoveReasonDto.Postponed
            move.actor shouldBe ActorDto.USER
        }

    @Test
    fun `AC-47 PostponeToAnotherDay sent again with the same id is applied once`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", D).date shouldBe day(1)
            movesOf(alice.id, "t1") shouldHaveSize 1
        }

    @Test
    fun `AC-47 a postponed task stays on its new day when the planner runs later today`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))
            clock.setTo(at(D, time(15)))

            tick(alice.token, plan)

            occurrence(alice.id, "t1", D).date shouldBe day(1)
            movesOf(alice.id, "t1") shouldHaveSize 1
        }

    // ---- Undo ----

    @Test
    fun `AC-47 UndoMoves of the postpone brings the task back to today`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(16)))
            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))
            val postpone = movesOf(alice.id, "t1").single()

            postActions(alice.token, Action.UndoMoves("c2", listOf(postpone.id))).results() shouldContainExactly
                listOf(applied("c2"))

            val stored = occurrence(alice.id, "t1", D)
            Triple(stored.date, stored.time, stored.status) shouldBe Triple(D, time(16), PLANNED)
            val undo = movesOf(alice.id, "t1").last()
            (undo.reason to undo.actor) shouldBe (MoveReasonDto.Undo to ActorDto.USER)
            undo.to shouldBe MoveTargetDto.Slot(D, time(16))
        }

    @Test
    fun `AC-47 UndoMoves of a postpone to the waiting list brings the task back to today`() =
        withServer {
            val twoPoints = settings(energyPerDay = 2)
            val alice = signedIn(twoPoints, planTask("t1", energy = 3))
            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D))
            val postpone = movesOf(alice.id, "t1").single()

            postActions(alice.token, Action.UndoMoves("c2", listOf(postpone.id))).results() shouldContainExactly
                listOf(applied("c2"))

            val stored = occurrence(alice.id, "t1", D)
            (stored.date to stored.status) shouldBe (D to PLANNED)
        }

    // ---- the Anchored guard ----

    @Test
    fun `AC-47 PostponeToAnotherDay of an Anchored task is rejected ANCHORED and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("a", time = time(20), anchored = true))
            val before = occurrence(alice.id, "a", D)

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "a", D)).results() shouldContainExactly
                listOf(rejected("c1", ANCHORED))

            occurrence(alice.id, "a", D) shouldBe before
            movesOf(alice.id, "a").shouldBeEmpty()
        }

    @Test
    fun `AC-47 PostponeToAnotherDay of one time of an Anchored daily task is rejected ANCHORED`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            val before = occurrencesOf(alice.id, "r")

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "r", D)).results() shouldContainExactly
                listOf(rejected("c1", ANCHORED))

            occurrencesOf(alice.id, "r") shouldBe before
            movesOf(alice.id, "r").shouldBeEmpty()
        }

    @Test
    fun `AC-47 after Unanchor the task can be postponed to another day in the same batch`() =
        withServer {
            val alice = signedIn(plan, planTask("a", anchored = true))

            val response =
                postActions(alice.token, Action.Unanchor("c1", "a"), Action.PostponeToAnotherDay("c2", "a", D))

            response.results() shouldContainExactly listOf(applied("c1"), applied("c2"))
            occurrence(alice.id, "a", D).date shouldBe day(1)
        }

    // ---- the status guard ----

    @Test
    fun `AC-47 PostponeToAnotherDay of a Done task is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.MarkDone("c0", "t1", D))
            val before = occurrence(alice.id, "t1", D)
            withClue("precondition: done") { before.status shouldBe DONE }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "t1", D) shouldBe before
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-47 PostponeToAnotherDay of a Skipped task is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.MarkSkipped("c0", "t1", D))
            val before = occurrence(alice.id, "t1", D)
            withClue("precondition: skipped") { before.status shouldBe SKIPPED }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "t1", D) shouldBe before
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-47 PostponeToAnotherDay of an Expired task is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = withEExpired()
            val before = occurrence(alice.id, "e", D)
            val movesBefore = movesOf(alice.id, "e")

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "e", D)).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "e", D).status shouldBe EXPIRED
            occurrence(alice.id, "e", D) shouldBe before
            movesOf(alice.id, "e") shouldBe movesBefore
        }

    @Test
    fun `AC-47 PostponeToAnotherDay of a task the account does not have is rejected TASK_NOT_FOUND`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            val movesBefore = plans.moves(alice.id)

            val results =
                postActions(
                    alice.token,
                    Action.PostponeToAnotherDay("c1", "no-such-task", D),
                    Action.PostponeToAnotherDay("c2", "t1", day(3)),
                ).results()

            results shouldContainExactly listOf(rejected("c1", TASK_NOT_FOUND), rejected("c2", TASK_NOT_FOUND))
            occurrence(alice.id, "t1", D).date shouldBe D
            plans.moves(alice.id) shouldBe movesBefore
        }
}
