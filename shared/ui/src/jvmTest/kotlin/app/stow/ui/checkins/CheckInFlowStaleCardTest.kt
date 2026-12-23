package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.IfNotDone
import app.stow.ui.checkins.CheckInUiFixtures.appointmentCopy
import app.stow.ui.checkins.CheckInUiFixtures.instant
import app.stow.ui.checkins.CheckInUiFixtures.now
import app.stow.ui.checkins.CheckInUiFixtures.only
import app.stow.ui.checkins.CheckInUiFixtures.slidingCopy
import app.stow.ui.checkins.CheckInUiFixtures.zone
import app.stow.ui.next.FakeQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Review follow-up to T-10: answering a check-in card that is no longer among the shown cards does nothing
 * (spec 004 AC-17 "asks once", AC-18 "asks once", AC-20 "never asked twice"). The usual way to get there is a
 * quick double tap: the first tap answers and the card leaves `CheckInState.cards`, the second tap arrives with
 * the same card. It must send no second `AnswerCheckIn` and none of the answer's actions (`MarkDone`,
 * `MarkSkipped`, Make smaller, the follow-up offer, the Let it go confirmation) a second time.
 *
 * On the JVM over [FakeQueue]; today is Tuesday 15 December 2026, 12:00 in Copenhagen (see [CheckInUiFixtures]).
 * The API is described in [CheckInFlowAppointmentTest].
 */
class CheckInFlowStaleCardTest {
    private lateinit var queue: FakeQueue
    private val smaller = mutableListOf<String>()
    private var newIds = 0

    private fun flowOver(copy: ServerCopy): CheckInFlow {
        queue = FakeQueue(copy) { now(12) }
        val newTaskId = { "task-new-${++newIds}" }
        return CheckInFlow(queue.plan, { instant(12) }, { zone }, queue::enqueue, newTaskId) { smaller += it }
    }

    private fun CheckInFlow.card(
        kind: CheckInKind,
        taskId: String,
    ): CheckInCard = state.value.cards.single { it.question.kind == kind && it.question.taskId == taskId }

    private fun answers(): List<CheckInAnswer?> = queue.enqueued.only<Action.AnswerCheckIn>().map { it.answer }

    @Test
    fun `AC-17 a second Yes on the same appointment card sends no second answer and no second MarkDone`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.APPOINTMENT, "task-dentist")

            flow.answer(card, CheckInAnswer.YES)
            flow.answer(card, CheckInAnswer.YES)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.YES), answers())
            assertEquals(1, queue.enqueued.only<Action.MarkDone>().size, queue.enqueued.toString())
        }

    @Test
    fun `AC-17 a second No on the same appointment card sends no second answer`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP))
            flow.refresh()
            val card = flow.card(CheckInKind.APPOINTMENT, "task-dentist")
            flow.answer(card, CheckInAnswer.NO)
            flow.closeFollowUp()

            flow.answer(card, CheckInAnswer.NO)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.NO), answers())
            assertNull(flow.state.value.followUp, "the follow-up is not offered again")
        }

    @Test
    fun `AC-17 answering an appointment card that is no longer shown sends nothing`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.APPOINTMENT, "task-dentist")
            flow.dismiss(card)
            val sent = queue.enqueued.size

            flow.answer(card, CheckInAnswer.YES)

            assertEquals(sent, queue.enqueued.size, queue.enqueued.toString())
            assertTrue(queue.enqueued.only<Action.MarkDone>().isEmpty())
        }

    @Test
    fun `AC-18 a second Keep on the same keeps sliding card sends no second answer`() =
        runBlocking {
            val flow = flowOver(slidingCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.KEEPS_SLIDING, "task-vacuum")

            flow.answer(card, CheckInAnswer.KEEP)
            flow.answer(card, CheckInAnswer.KEEP)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.KEEP), answers())
            assertEquals(1, queue.enqueued.size, queue.enqueued.toString())
        }

    @Test
    fun `AC-18 a second Let it go on the same repeating task card skips the occurrence only once`() =
        runBlocking {
            val flow = flowOver(slidingCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.KEEPS_SLIDING, "task-vacuum")

            flow.answer(card, CheckInAnswer.LET_GO)
            flow.answer(card, CheckInAnswer.LET_GO)

            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.LET_GO), answers())
            assertEquals(1, queue.enqueued.only<Action.MarkSkipped>().size, queue.enqueued.toString())
        }

    @Test
    fun `AC-18 a second Make smaller on the same card opens the edit form only once`() =
        runBlocking {
            val flow = flowOver(slidingCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.KEEPS_SLIDING, "task-vacuum")

            flow.answer(card, CheckInAnswer.SMALLER)
            flow.answer(card, CheckInAnswer.SMALLER)

            assertEquals(listOf("occ-vacuum"), smaller)
            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.SMALLER), answers())
        }

    @Test
    fun `AC-18 Let it go on a one-off task card that is no longer shown asks for no confirmation`() =
        runBlocking {
            val flow = flowOver(slidingCopy())
            flow.refresh()
            val card = flow.card(CheckInKind.KEEPS_SLIDING, "task-letter")
            flow.answer(card, CheckInAnswer.KEEP)

            flow.answer(card, CheckInAnswer.LET_GO)

            assertNull(flow.state.value.confirmLetGo)
            assertEquals(listOf<CheckInAnswer?>(CheckInAnswer.KEEP), answers())
        }
}
