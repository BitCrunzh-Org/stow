package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import app.stow.ui.checkins.CheckInUiFixtures.YESTERDAY
import app.stow.ui.checkins.CheckInUiFixtures.appointmentCopy
import app.stow.ui.checkins.CheckInUiFixtures.instant
import app.stow.ui.checkins.CheckInUiFixtures.now
import app.stow.ui.checkins.CheckInUiFixtures.only
import app.stow.ui.checkins.CheckInUiFixtures.zone
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-10 the check-in cards' state holder, the appointment question (spec 004 AC-17, with AC-20's dismissal),
 * on the JVM over [FakeQueue] (the real `LocalApply`). Today is Tuesday 15 December 2026, 12:00 in
 * Copenhagen; the dentist appointment yesterday ended Missed (see [CheckInUiFixtures]).
 *
 * API (names chosen here), package `app.stow.ui.checkins`:
 * - `data class CheckInCard(val question: CheckInQuestion, val title: String?)`: one question Today shows,
 *   from T-9's `CheckIns.shown`; [CheckInCard.title] is the title of the task it is about (null for the
 *   end-of-day question).
 * - `data class FollowUpOffer(val title: String, …)`: the ready follow-up task after No, titled from the
 *   resource `checkin_follow_up_title` ("Ny tid: %1$s"); any other fields the implementer adds have defaults
 *   (the screen test builds `FollowUpOffer(title = …)`).
 * - `data class CheckInState(val cards: List<CheckInCard> = emptyList(), val followUp: FollowUpOffer? = null,
 *    val confirmLetGo: CheckInCard? = null)`.
 * - `class CheckInFlow(plan: StateFlow<ShownPlan?>, now: () -> Instant, zone: () -> TimeZone,
 *    enqueue: suspend (Action) -> Action, newTaskId: () -> String, makeSmaller: (occurrenceId: String) -> Unit)`
 *   with `val state: StateFlow<CheckInState>`, `suspend fun refresh()`,
 *   `suspend fun answer(card: CheckInCard, answer: CheckInAnswer)`, `suspend fun dismiss(card: CheckInCard)`,
 *   `suspend fun addFollowUp()`, `fun closeFollowUp()`, `suspend fun confirmLetGo()`, `fun cancelLetGo()`.
 *   Every action works out the cards again itself.
 *
 * Readings chosen (spec 004 AC-17 does not say more):
 * - Each answer is sent as `AnswerCheckIn(kind, taskId, date, answer)` with the question's key; a dismissal
 *   sends `answer = null` (plan 004 "Actions"). Yes also sends `MarkDone` for the missed occurrence's repeat
 *   date.
 * - No is recorded at once; with "Suggest a follow-up task" the offer then shows, and closing the offer adds
 *   nothing (the question still does not come back).
 * - The follow-up task is movable: a new task (id from `newTaskId`), not Anchored, open for the day today,
 *   not repeating, titled "Ny tid: <titel>". It stays private when the appointment was private (design §8.2:
 *   a private task's text must not reach a helper through a copy of it).
 */
class CheckInFlowAppointmentTest {
    private lateinit var queue: FakeQueue
    private val smaller = mutableListOf<String>()

    private fun flowOver(
        copy: ServerCopy,
        hour: Int = 12,
    ): CheckInFlow {
        queue = FakeQueue(copy) { now(hour) }
        return CheckInFlow(queue.plan, { instant(hour) }, { zone }, queue::enqueue, { "task-new-1" }) {
            smaller += it
        }
    }

    private fun CheckInFlow.card(): CheckInCard {
        val cards = state.value.cards
        return cards.single { it.question.kind == CheckInKind.APPOINTMENT }
    }

    private fun shown(): ShownPlan = assertNotNull(queue.plan.value)

    private fun asked(): Boolean = shown().wasAsked(CheckInKind.APPOINTMENT, "task-dentist", YESTERDAY)

    @Test
    fun `AC-17 before the plan is loaded there are no cards`() =
        runBlocking {
            val flow = CheckInFlow(MutableStateFlow(null), { instant(12) }, { zone }, { it }, { "task-new-1" }) {}
            flow.refresh()

            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-17 the morning after a missed Anchored appointment Today asks about it with its title`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()

            val card = flow.card()
            assertEquals("Tandlæge", card.title)
            assertEquals("task-dentist", card.question.taskId)
            assertEquals(YESTERDAY, card.question.date)
        }

    @Test
    fun `AC-17 at None the appointment question still shows quietly in Today`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(level = FollowUpLevel.NONE))
            flow.refresh()

            assertEquals("Tandlæge", flow.card().title)
        }

    @Test
    fun `AC-17 Yes marks the missed appointment done late`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.YES)

            val done = queue.enqueued.only<Action.MarkDone>().single()
            assertEquals("task-dentist" to YESTERDAY, done.taskId to done.repeatDate)
            assertEquals(OccurrenceStatus.DONE, shown().occurrences.single().status)
        }

    @Test
    fun `AC-17 Yes is recorded so the question never comes back`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.YES)

            val answer = queue.enqueued.only<Action.AnswerCheckIn>().single()
            assertEquals(CheckInAnswer.YES, answer.answer)
            assertTrue(asked())
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-17 No with Suggest a follow-up task offers Ny tid with the title`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP))
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.NO)

            assertEquals("Ny tid: Tandlæge", assertNotNull(flow.state.value.followUp).title)
            assertTrue(queue.enqueued.only<Action.AddTask>().isEmpty(), "nothing is added before the tap")
            assertTrue(queue.enqueued.only<Action.MarkDone>().isEmpty())
        }

    @Test
    fun `AC-17 No is recorded so the question never comes back`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP))
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.NO)

            assertEquals(
                CheckInAnswer.NO,
                queue.enqueued
                    .only<Action.AnswerCheckIn>()
                    .single()
                    .answer,
            )
            assertTrue(asked())
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-17 one tap on the offer adds the movable follow-up task with AddTask`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP))
            flow.refresh()
            flow.answer(flow.card(), CheckInAnswer.NO)

            flow.addFollowUp()

            val added: TaskDto =
                queue.enqueued
                    .only<Action.AddTask>()
                    .single()
                    .task
            assertEquals("task-new-1", added.id)
            assertEquals("Ny tid: Tandlæge", added.title)
            assertFalse(added.anchored, "the follow-up task can be moved by the planner")
            assertEquals(TimeMode.OPEN_FOR_DAY, added.timeMode)
            assertNull(added.time)
            assertEquals(TODAY, added.date)
            assertEquals(RepeatRuleDto.None, added.repeat)
            assertTrue(shown().tasks.any { it.id == "task-new-1" }, "the shown plan has the new task")
            assertNull(flow.state.value.followUp)
        }

    @Test
    fun `AC-17 closing the offer adds nothing and the question stays answered`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP))
            flow.refresh()
            flow.answer(flow.card(), CheckInAnswer.NO)

            flow.closeFollowUp()
            flow.refresh()

            assertNull(flow.state.value.followUp)
            assertTrue(queue.enqueued.only<Action.AddTask>().isEmpty())
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-17 the follow-up task of a private appointment stays private`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP, private = true))
            flow.refresh()
            flow.answer(flow.card(), CheckInAnswer.NO)

            flow.addFollowUp()

            assertTrue(
                queue.enqueued
                    .only<Action.AddTask>()
                    .single()
                    .task.private,
            )
        }

    @Test
    fun `AC-17 No with Nothing just closes`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.NOTHING))
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.NO)

            assertNull(flow.state.value.followUp)
            assertEquals(listOf(CheckInAnswer.NO), queue.enqueued.map { (it as Action.AnswerCheckIn).answer })
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-17 No with Tell the helper behaves as Nothing until phase 6`() =
        runBlocking {
            val flow = flowOver(appointmentCopy(ifNotDone = IfNotDone.TELL_HELPER))
            flow.refresh()

            flow.answer(flow.card(), CheckInAnswer.NO)

            assertNull(flow.state.value.followUp)
            assertEquals(listOf(CheckInAnswer.NO), queue.enqueued.map { (it as Action.AnswerCheckIn).answer })
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-20 dismissing the appointment question records a dismissal and it does not come back`() =
        runBlocking {
            val flow = flowOver(appointmentCopy())
            flow.refresh()

            flow.dismiss(flow.card())

            val sent = queue.enqueued.single() as Action.AnswerCheckIn
            assertEquals(CheckInKind.APPOINTMENT, sent.kind)
            assertEquals("task-dentist" to YESTERDAY, sent.taskId to sent.date)
            assertNull(sent.answer)
            assertTrue(asked())
            assertTrue(
                flow.state.value.cards
                    .isEmpty(),
            )
            assertEquals(OccurrenceStatus.MISSED, shown().occurrences.single().status)
        }
}
