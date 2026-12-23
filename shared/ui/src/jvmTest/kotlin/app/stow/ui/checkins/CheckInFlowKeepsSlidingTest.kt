package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.ui.checkins.CheckInUiFixtures.instant
import app.stow.ui.checkins.CheckInUiFixtures.now
import app.stow.ui.checkins.CheckInUiFixtures.only
import app.stow.ui.checkins.CheckInUiFixtures.slidingCopy
import app.stow.ui.checkins.CheckInUiFixtures.zone
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-10 the check-in cards' state holder, "This one keeps sliding" (spec 004 AC-18), on the JVM over
 * [FakeQueue]. Today is Tuesday 15 December 2026, 12:00 in Copenhagen; the daily vacuuming and the one-off
 * letter both have a `KEEPS_SLIDING` signal today (see [CheckInUiFixtures]). The API is described in
 * [CheckInFlowAppointmentTest].
 *
 * Readings chosen (spec 004 AC-18 does not say more):
 * - Every answer is recorded with `AnswerCheckIn` as soon as it is final: Keep and Make smaller at the tap,
 *   Let it go on a repeating task at the tap, Let it go on a one-off task when the deletion is confirmed.
 *   So closing the edit form after Make smaller does not bring the question back ("asks once").
 * - Make smaller hands the occurrence id to the `makeSmaller` callback, which opens the edit form through
 *   `TaskFormFlow.openSmaller` (see `app.stow.ui.task.TaskFormFlowSmallerTest`).
 * - Let it go on a repeating task sends `MarkSkipped` for the occurrence the question is about (its repeat
 *   date); on a one-off task it first asks (`CheckInState.confirmLetGo`), and only Yes sends `DeleteTask`.
 *   Cancelling sends nothing and the question stays. The answer must still be kept when the task is deleted
 *   (so the answer is queued before the deletion; `LocalApply` refuses an answer about a task it no longer has).
 */
class CheckInFlowKeepsSlidingTest {
    private lateinit var queue: FakeQueue
    private val smaller = mutableListOf<String>()

    private fun flowOver(copy: ServerCopy = slidingCopy()): CheckInFlow {
        queue = FakeQueue(copy) { now(12) }
        return CheckInFlow(queue.plan, { instant(12) }, { zone }, queue::enqueue, { "task-new-1" }) {
            smaller += it
        }
    }

    private fun CheckInFlow.card(taskId: String): CheckInCard =
        state.value.cards.single { it.question.kind == CheckInKind.KEEPS_SLIDING && it.question.taskId == taskId }

    private fun shown(): ShownPlan = assertNotNull(queue.plan.value)

    private fun asked(taskId: String): Boolean = shown().wasAsked(CheckInKind.KEEPS_SLIDING, taskId, TODAY)

    private fun answers(): List<CheckInAnswer?> = queue.enqueued.only<Action.AnswerCheckIn>().map { it.answer }

    @Test
    fun `AC-18 a KEEPS_SLIDING signal shows the keeps sliding question in Today with the title`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals("Støvsugning", flow.card("task-vacuum").title)
            assertEquals("Brev til kommunen", flow.card("task-letter").title)
        }

    @Test
    fun `AC-18 at None the keeps sliding question is not shown to the user`() =
        runBlocking {
            val flow = flowOver(slidingCopy(level = FollowUpLevel.NONE))
            flow.refresh()

            assertTrue(
                flow.state.value.cards
                    .none { it.question.kind == CheckInKind.KEEPS_SLIDING },
            )
        }

    @Test
    fun `AC-18 Keep closes the question and changes nothing else`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.card("task-vacuum"), CheckInAnswer.KEEP)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.KEEP), answers())
            assertEquals(1, queue.enqueued.size, "Keep sends only the answer")
            assertTrue(asked("task-vacuum"))
            assertTrue(
                flow.state.value.cards
                    .none { it.question.taskId == "task-vacuum" },
            )
            assertEquals(OccurrenceStatus.PLANNED, shown().occurrences.first { it.id == "occ-vacuum" }.status)
        }

    @Test
    fun `AC-18 Make smaller opens the edit form for the occurrence`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.card("task-vacuum"), CheckInAnswer.SMALLER)

            assertEquals(listOf("occ-vacuum"), smaller)
        }

    @Test
    fun `AC-18 Make smaller is recorded so the question is asked only once`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.card("task-vacuum"), CheckInAnswer.SMALLER)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.SMALLER), answers())
            assertTrue(asked("task-vacuum"))
            assertTrue(
                flow.state.value.cards
                    .none { it.question.taskId == "task-vacuum" },
            )
        }

    @Test
    fun `AC-18 Let it go on a repeating task skips this occurrence at once`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.card("task-vacuum"), CheckInAnswer.LET_GO)

            val skipped = queue.enqueued.only<Action.MarkSkipped>().single()
            assertEquals("task-vacuum" to TODAY, skipped.taskId to skipped.repeatDate)
            assertTrue(queue.enqueued.only<Action.DeleteTask>().isEmpty(), "a repeating task is not deleted")
            assertEquals(OccurrenceStatus.SKIPPED, shown().occurrences.first { it.id == "occ-vacuum" }.status)
            assertNull(flow.state.value.confirmLetGo, "a repeating task needs no confirmation")
        }

    @Test
    fun `AC-18 Let it go on a repeating task is recorded so the question does not come back`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.card("task-vacuum"), CheckInAnswer.LET_GO)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.LET_GO), answers())
            assertTrue(asked("task-vacuum"))
            assertTrue(
                flow.state.value.cards
                    .none { it.question.taskId == "task-vacuum" },
            )
        }

    @Test
    fun `AC-18 Let it go on a one-off task asks for confirmation first and sends nothing yet`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            val card = flow.card("task-letter")

            flow.answer(card, CheckInAnswer.LET_GO)

            assertEquals(card, flow.state.value.confirmLetGo)
            assertTrue(queue.enqueued.isEmpty())
        }

    @Test
    fun `AC-18 confirming Let it go deletes the one-off task with DeleteTask`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.answer(flow.card("task-letter"), CheckInAnswer.LET_GO)

            flow.confirmLetGo()

            assertEquals(
                "task-letter",
                queue.enqueued
                    .only<Action.DeleteTask>()
                    .single()
                    .taskId,
            )
            assertTrue(queue.enqueued.only<Action.MarkSkipped>().isEmpty())
            assertTrue(shown().tasks.none { it.id == "task-letter" })
            assertNull(flow.state.value.confirmLetGo)
        }

    @Test
    fun `AC-18 confirming Let it go on a one-off task keeps the answer so the question does not come back`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.answer(flow.card("task-letter"), CheckInAnswer.LET_GO)

            flow.confirmLetGo()

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.LET_GO), answers())
            assertTrue(asked("task-letter"), "the answer is kept although the task is gone")
            assertTrue(
                flow.state.value.cards
                    .none { it.question.taskId == "task-letter" },
            )
        }

    @Test
    fun `AC-18 cancelling the confirmation keeps the one-off task and the question`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            val card = flow.card("task-letter")
            flow.answer(card, CheckInAnswer.LET_GO)

            flow.cancelLetGo()
            flow.refresh()

            assertNull(flow.state.value.confirmLetGo)
            assertTrue(queue.enqueued.isEmpty())
            assertTrue(shown().tasks.any { it.id == "task-letter" })
            assertEquals(card, flow.card("task-letter"))
        }

    @Test
    fun `AC-20 dismissing the keeps sliding question records a dismissal and it does not come back`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.dismiss(flow.card("task-vacuum"))

            val sent = queue.enqueued.single() as Action.AnswerCheckIn
            assertEquals(CheckInKind.KEEPS_SLIDING to "task-vacuum", sent.kind to sent.taskId)
            assertNull(sent.answer)
            assertTrue(asked("task-vacuum"))
            assertTrue(
                flow.state.value.cards
                    .none { it.question.taskId == "task-vacuum" },
            )
        }
}
