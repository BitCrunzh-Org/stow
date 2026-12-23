package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.ui.checkins.CheckInUiFixtures.copyWith
import app.stow.ui.checkins.CheckInUiFixtures.instant
import app.stow.ui.checkins.CheckInUiFixtures.now
import app.stow.ui.checkins.CheckInUiFixtures.zone
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-10 the check-in cards' state holder, the end-of-day question (spec 004 AC-19, with AC-20), on the JVM
 * over [FakeQueue]. Today is Tuesday 15 December 2026 in Copenhagen, waking hours 08:00 to 22:00, so the
 * question is due from 21:00. The plan has no tasks. The API is described in [CheckInFlowAppointmentTest].
 *
 * Readings chosen: the card shows in Today from the time its notification is due (T-9's `CheckIns.shown`);
 * ignoring it sends nothing; one tap sends `AnswerCheckIn(DAY_FEELING, null, today, answer)` and nothing else.
 */
class CheckInFlowDayFeelingTest {
    private lateinit var queue: FakeQueue

    private fun flowOver(
        level: FollowUpLevel = FollowUpLevel.DAILY,
        hour: Int = 21,
        minute: Int = 0,
    ): CheckInFlow {
        val copy: ServerCopy = copyWith(emptyList(), emptyList(), level)
        queue = FakeQueue(copy) { now(hour, minute) }
        return CheckInFlow(queue.plan, { instant(hour, minute) }, { zone }, queue::enqueue, { "task-new-1" }) {}
    }

    private fun CheckInFlow.dayCards(): List<CheckInCard> {
        val cards = state.value.cards
        return cards.filter { it.question.kind == CheckInKind.DAY_FEELING }
    }

    @Test
    fun `AC-19 at Daily the end-of-day question shows an hour before waking hours end`() =
        runBlocking {
            val flow = flowOver(hour = 21, minute = 0)
            flow.refresh()

            val card = flow.dayCards().single()
            assertEquals(TODAY, card.question.date)
            assertNull(card.question.taskId)
        }

    @Test
    fun `AC-19 the end-of-day question does not show earlier in the day`() =
        runBlocking {
            val flow = flowOver(hour = 20, minute = 59)
            flow.refresh()

            assertTrue(flow.dayCards().isEmpty())
        }

    @Test
    fun `AC-19 at Light there is no end-of-day question`() =
        runBlocking {
            val flow = flowOver(level = FollowUpLevel.LIGHT)
            flow.refresh()

            assertTrue(flow.dayCards().isEmpty())
        }

    @Test
    fun `AC-19 at None there is no end-of-day question`() =
        runBlocking {
            val flow = flowOver(level = FollowUpLevel.NONE)
            flow.refresh()

            assertTrue(flow.dayCards().isEmpty())
        }

    @Test
    fun `AC-19 one tap answers Tungere with a new action for the day`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.answer(flow.dayCards().single(), CheckInAnswer.HEAVIER)

            val sent = queue.enqueued.single() as Action.AnswerCheckIn
            assertEquals(CheckInKind.DAY_FEELING, sent.kind)
            assertNull(sent.taskId)
            assertEquals(TODAY, sent.date)
            assertEquals(CheckInAnswer.HEAVIER, sent.answer)
        }

    @Test
    fun `AC-19 each of Lettere Som planlagt and Tungere is one tap`() =
        runBlocking {
            listOf(CheckInAnswer.LIGHTER, CheckInAnswer.AS_PLANNED, CheckInAnswer.HEAVIER).forEach { answer ->
                val flow = flowOver()
                flow.refresh()

                flow.answer(flow.dayCards().single(), answer)

                assertEquals(answer, (queue.enqueued.single() as Action.AnswerCheckIn).answer)
                assertTrue(flow.dayCards().isEmpty(), "the question goes after $answer")
            }
        }

    @Test
    fun `AC-19 the end-of-day question can be ignored without sending anything`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.refresh()

            assertTrue(queue.enqueued.isEmpty())
            assertEquals(1, flow.dayCards().size)
        }

    @Test
    fun `AC-20 dismissing the end-of-day question records a dismissal and it does not come back`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.dismiss(flow.dayCards().single())
            flow.refresh()

            val sent = queue.enqueued.single() as Action.AnswerCheckIn
            assertEquals(CheckInKind.DAY_FEELING to null, sent.kind to sent.answer)
            assertTrue(flow.dayCards().isEmpty())
        }
}
