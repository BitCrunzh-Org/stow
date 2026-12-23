package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Spec 006 T-2: `MarkSubtask(taskId, repeatDate, subtaskId, done)` through
 * `POST /api/actions`.
 *
 * - AC-3: it sets or clears one subtask's done mark for one occurrence and
 *   never marks the main task. An unknown subtask, a deleted task, or an
 *   occurrence that is not Planned (Missed is allowed within the
 *   late-marking limit, 7 days in [PlanServerTest]) is `Rejected(NOT_APPLICABLE)`.
 * - AC-3a: the user may always tick their own subtasks; nothing else can
 *   reach them. Helper sessions do not exist on the server yet, so the
 *   helper permission tests (tick only where the helper may mark the main
 *   task done, never on a private task, refused as forbidden before any read)
 *   land with slice 005's helper sessions. Here: the user's own session is
 *   accepted, no session gets 401, and another account cannot tick them.
 * - AC-4: marks are kept per occurrence (task + repeat date). The next repeat
 *   starts unticked; a moved occurrence keeps its marks.
 *
 * Readings chosen:
 * - A Done or Skipped occurrence is "not Planned", so ticking it is
 *   `NOT_APPLICABLE` (AC-3 as written; AC-11's "when the occurrence is
 *   already Done, ticking never asks" is then only a phone-side rule).
 * - A Missed occurrence older than the late-marking limit is
 *   `NOT_APPLICABLE` (AC-3), not `TOO_LATE`.
 * - Another account's task gets the same refusal as a deleted one, so the
 *   answer never tells whether another account has a task with that id.
 * - Ticking an already ticked subtask (or unticking an unticked one) is
 *   `Applied` and changes nothing.
 * - `MarkSubtask` is recorded for idempotency like every action.
 *
 * "D" is Tuesday 15 December 2026, 09:00 in Copenhagen.
 */
class MarkSubtaskActionTest : PlanServerTest() {
    private val laundry = withSubtasks(planTask("laundry"), "Sortere tøj", "Starte maskinen", "Hænge op")

    /** Anchored daily task "pill", open for the day, from D, with two steps; it goes Missed when a day ends. */
    private val pill =
        withSubtasks(planTask("pill", anchored = true, repeat = RepeatRuleDto.Daily), "Hente glas vand", "Tage pille")

    private fun OccurrenceDto.withoutMarks(): OccurrenceDto = copy(subtasksDone = emptyList())

    // ---- AC-3 sets and clears one mark ----

    @Test
    fun `AC-3 MarkSubtask done true ticks one subtask of the occurrence`() =
        withServer {
            val alice = signedIn(plan, laundry)

            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))

            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s2")
        }

    @Test
    fun `AC-3 MarkSubtask done false clears the mark and leaves the other marks`() =
        withServer {
            val alice = signedIn(plan, laundry)
            postActions(alice.token, mark("m1", "laundry", D, "s1"), mark("m2", "laundry", D, "s3"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))

            postActions(alice.token, mark("m3", "laundry", D, "s1", done = false)).results() shouldContainExactly
                listOf(applied("m3"))

            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s3")
        }

    @Test
    fun `AC-3 ticking an already ticked subtask is applied and keeps one mark`() =
        withServer {
            val alice = signedIn(plan, laundry)

            postActions(alice.token, mark("m1", "laundry", D, "s1"), mark("m2", "laundry", D, "s1"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))

            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-3 unticking a subtask that is not ticked is applied and changes nothing`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val before = occurrence(alice.id, "laundry", D)

            postActions(alice.token, mark("m1", "laundry", D, "s1", done = false)).results() shouldContainExactly
                listOf(applied("m1"))

            occurrence(alice.id, "laundry", D) shouldBe before
        }

    @Test
    fun `AC-3 ticking every subtask never marks the main task done`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val before = occurrence(alice.id, "laundry", D)

            postActions(
                alice.token,
                mark("m1", "laundry", D, "s1"),
                mark("m2", "laundry", D, "s2"),
                mark("m3", "laundry", D, "s3"),
            ).results() shouldContainExactly listOf(applied("m1"), applied("m2"), applied("m3"))

            val after = occurrence(alice.id, "laundry", D)
            after.status shouldBe PLANNED
            after.subtasksDone shouldContainExactlyInAnyOrder listOf("s1", "s2", "s3")
            after.withoutMarks() shouldBe before.withoutMarks()
        }

    @Test
    fun `AC-3 MarkSubtask sent again with the same id is not applied again`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
            postActions(alice.token, mark("m2", "laundry", D, "s1", done = false)).results() shouldContainExactly
                listOf(applied("m2"))

            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))

            occurrence(alice.id, "laundry", D).subtasksDone.shouldBeEmpty()
        }

    // ---- AC-3 refusals ----

    @Test
    fun `AC-3 marking a subtask the task does not have is rejected NOT_APPLICABLE and later actions still apply`() =
        withServer {
            val alice = signedIn(plan, laundry)

            postActions(alice.token, mark("m1", "laundry", D, "s9"), mark("m2", "laundry", D, "s1"))
                .results() shouldContainExactly listOf(rejected("m1", NOT_APPLICABLE), applied("m2"))

            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-3 marking a subtask on a task without subtasks is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, planTask("plain"))

            postActions(alice.token, mark("m1", "plain", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            occurrence(alice.id, "plain", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3 marking a subtask of a deleted task is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, laundry)

            postActions(alice.token, delete("d1", "laundry"), mark("m1", "laundry", D, "s1"))
                .results() shouldContainExactly listOf(applied("d1"), rejected("m1", NOT_APPLICABLE))

            plans.occurrences(alice.id).shouldBeEmpty()
        }

    @Test
    fun `AC-3 ticking a subtask of a Done occurrence is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, Action.MarkDone("c1", "laundry", D))

            postActions(alice.token, mark("m1", "laundry", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            val stored = occurrence(alice.id, "laundry", D)
            stored.status shouldBe DONE
            stored.subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3 ticking a subtask of a Skipped occurrence is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, laundry)
            postActions(alice.token, Action.MarkSkipped("c1", "laundry", D)).results() shouldContainExactly
                listOf(applied("c1"))

            postActions(alice.token, mark("m1", "laundry", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            occurrence(alice.id, "laundry", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3 ticking a subtask of a waiting task is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = withBWaiting()
            shouldApply(alice.token, Action.EditTask("e1", withSubtasks(planTask("b"), "Trin")))

            postActions(alice.token, mark("m1", "b", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            occurrence(alice.id, "b", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3 ticking a subtask of an expired task is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = withEExpired()
            postActions(alice.token, Action.EditTask("e1", withSubtasks(planTask("e", doneBy = D), "Trin")))
                .results() shouldContainExactly listOf(applied("e1"))

            postActions(alice.token, mark("m1", "e", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            occurrence(alice.id, "e", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3 a subtask of a Missed occurrence can be ticked and unticked within the late-marking limit`() =
        withServer {
            // D ends with the Anchored "pill" not done, so D's occurrence is Missed; 7 days later is still allowed.
            val alice = signedIn(plan, pill)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)
            withClue("precondition: Missed") { occurrence(alice.id, "pill", D).status shouldBe MISSED }
            clock.setTo(at(day(7), time(9)))

            postActions(alice.token, mark("m1", "pill", D, "s1"), mark("m2", "pill", D, "s2"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))
            postActions(alice.token, mark("m3", "pill", D, "s2", done = false)).results() shouldContainExactly
                listOf(applied("m3"))

            val stored = occurrence(alice.id, "pill", D)
            stored.status shouldBe MISSED
            stored.subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-3 a subtask of a Missed occurrence older than the late-marking limit is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, pill)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)
            clock.setTo(at(day(8), time(9)))
            tick(alice.token, plan)
            withClue("precondition: Missed") { occurrence(alice.id, "pill", D).status shouldBe MISSED }

            postActions(alice.token, mark("m1", "pill", D, "s1"), mark("m2", "pill", day(8), "s1"))
                .results() shouldContainExactly listOf(rejected("m1", NOT_APPLICABLE), applied("m2"))

            occurrence(alice.id, "pill", D).subtasksDone.shouldBeEmpty()
            occurrence(alice.id, "pill", day(8)).subtasksDone shouldContainExactly listOf("s1")
        }

    // ---- AC-3a who may tick ----

    @Test
    fun `AC-3a the user may tick the subtasks of their own task with their own session`() =
        withServer {
            val alice = signedIn(plan, laundry)

            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
        }

    @Test
    fun `AC-3a MarkSubtask without a session gets 401 and marks nothing`() =
        withServer {
            val alice = signedIn(plan, laundry)

            postActions(null, mark("m1", "laundry", D, "s1")).status shouldBe HttpStatusCode.Unauthorized

            occurrence(alice.id, "laundry", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-3a another account cannot tick the user's subtasks and gets the same answer as for a deleted task`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val bob = signedIn(plan, email = "bob@example.test")

            postActions(bob.token, mark("m1", "laundry", D, "s1")).results() shouldContainExactly
                listOf(rejected("m1", NOT_APPLICABLE))

            occurrence(alice.id, "laundry", D).subtasksDone.shouldBeEmpty()
            plans.occurrences(bob.id).shouldBeEmpty()
        }

    // ---- AC-4 marks per occurrence ----

    @Test
    fun `AC-4 the next repeat of a repeating task starts with every subtask unticked`() =
        withServer {
            val alice = signedIn(plan, pill)

            postActions(alice.token, mark("m1", "pill", D, "s1"), mark("m2", "pill", D, "s2"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))

            occurrence(alice.id, "pill", D).subtasksDone shouldContainExactlyInAnyOrder listOf("s1", "s2")
            occurrence(alice.id, "pill", day(1)).subtasksDone.shouldBeEmpty()
            occurrence(alice.id, "pill", day(2)).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-4 ticking a subtask on one repeat leaves the same subtask on another repeat as it was`() =
        withServer {
            val alice = signedIn(plan, pill)
            shouldApply(alice.token, mark("m1", "pill", day(1), "s1"))

            postActions(alice.token, mark("m2", "pill", D, "s1"), mark("m3", "pill", D, "s1", done = false))
                .results() shouldContainExactly listOf(applied("m2"), applied("m3"))

            occurrence(alice.id, "pill", D).subtasksDone.shouldBeEmpty()
            occurrence(alice.id, "pill", day(1)).subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-4 an occurrence moved by hand keeps its marks`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))

            postActions(alice.token, Action.MoveByHand("v1", "laundry", D, day(2), null)).results() shouldContainExactly
                listOf(applied("v1"))

            val moved = occurrence(alice.id, "laundry", D)
            moved.date shouldBe day(2)
            moved.subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-4 an occurrence moved by the planner keeps its marks and can still be ticked by its repeat date`() =
        withServer {
            // 22:30: D has ended with "laundry" not done, so the planner moves it to a later day.
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            withClue("precondition: the planner moved it") {
                occurrence(alice.id, "laundry", D).date shouldBeGreaterThan D
            }
            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s1")
            shouldApply(alice.token, mark("m2", "laundry", D, "s2"))
            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactlyInAnyOrder listOf("s1", "s2")
        }
}
