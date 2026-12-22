package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.CheckInKind.APPOINTMENT
import app.stow.domain.CheckInKind.DAY_FEELING
import app.stow.domain.CheckInKind.KEEPS_SLIDING
import app.stow.domain.FollowUpLevel
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-4 (spec 004 AC-20, AC-17 to AC-19): an answer or dismissal the
 * user gave shows at once, before it is sent, so the question is not asked
 * again while it waits in the queue, by the rules the server uses: the first
 * answer or dismissal per key (kind, task or none, day) is kept and a later
 * one changes nothing; an answer that does not fit its kind, or a question
 * about a task the plan does not have, is left out (the server refuses it);
 * answering never changes the plan (Yes, Let it go and the rest are sent as
 * their own actions). The planner's signals in the copy reach the shown plan
 * as stored.
 *
 * Required API (beyond slice 003's `LocalApply`):
 * - `ShownPlan.checkIns: List<CheckInDto> = emptyList()` and
 *   `ShownPlan.signals: List<SignalDto> = emptyList()`, after
 *   `reminderSettings`: the copy's check-ins with the unsent `AnswerCheckIn`
 *   on top, and the copy's signals.
 * - `ShownPlan.checkIn(kind: CheckInKind, taskId: String?, date: LocalDate): CheckInDto?`,
 *   the kept answer or dismissal for that question; null when it was never
 *   answered or dismissed.
 * - `ShownPlan.wasAsked(kind: CheckInKind, taskId: String?, date: LocalDate): Boolean`,
 *   true when [ShownPlan.checkIn] is not null: the question must not be asked
 *   again (AC-20).
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen. The phone has
 * laundry open on Monday, which keeps sliding, and a doctor's appointment
 * that was Missed on Monday at 10:00; the user already said on another phone
 * that Sunday felt heavier.
 */
class LocalApplyCheckInTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))
    private val sunday = LocalDate(2026, 12, 13)

    private val laundry = task("task-laundry", title = "Vasketøj")

    private val doctor =
        task("task-doctor", title = "Læge").copy(
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(10, 0),
            anchored = true,
        )

    private val sundayHeavier = CheckInDto(DAY_FEELING, null, sunday, CheckInAnswer.HEAVIER)
    private val laundrySliding = SignalDto(SignalKindDto.KEEPS_SLIDING, "task-laundry", MONDAY)

    private val copy =
        ServerCopy(
            tasks = listOf(laundry, doctor),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-doctor-mon", "task-doctor", status = OccurrenceStatus.MISSED)
                        .copy(time = LocalTime(10, 0)),
                ),
            moves = emptyList(),
            settings = settings(),
            reminderSettings = ReminderSettingsDto(followUp = FollowUpLevel.DAILY),
            checkIns = listOf(sundayHeavier),
            signals = listOf(laundrySliding),
        )

    private fun shown(vararg unsent: Action): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun answer(
        id: String,
        kind: CheckInKind,
        taskId: String?,
        answer: CheckInAnswer?,
        date: LocalDate = MONDAY,
    ) = Action.AnswerCheckIn(id, kind, taskId, date, answer)

    // What the copy holds

    @Test
    fun `AC-20 with nothing unsent the phone gets the check-ins of the server copy`() {
        assertEquals(listOf(sundayHeavier), shown().checkIns)
    }

    @Test
    fun `AC-20 a question answered on another phone counts as asked`() {
        assertTrue(shown().wasAsked(DAY_FEELING, null, sunday))
        assertEquals(sundayHeavier, shown().checkIn(DAY_FEELING, null, sunday))
    }

    @Test
    fun `AC-20 a question never answered or dismissed was not asked`() {
        val plan = shown()

        assertFalse(plan.wasAsked(APPOINTMENT, "task-doctor", MONDAY))
        assertNull(plan.checkIn(APPOINTMENT, "task-doctor", MONDAY))
    }

    @Test
    fun `AC-18 the keeps-sliding signals of the copy reach the shown plan`() {
        assertEquals(listOf(laundrySliding), shown().signals)
    }

    // Answers and dismissals shown at once

    @Test
    fun `AC-17 an unsent answer to the appointment question shows at once`() {
        val plan = shown(answer("a1", APPOINTMENT, "task-doctor", CheckInAnswer.NO))

        val expected = CheckInDto(APPOINTMENT, "task-doctor", MONDAY, CheckInAnswer.NO)
        assertEquals(expected, plan.checkIn(APPOINTMENT, "task-doctor", MONDAY))
    }

    @Test
    fun `AC-20 an unsent dismissal counts as asked`() {
        val plan = shown(answer("a1", KEEPS_SLIDING, "task-laundry", answer = null))

        assertTrue(plan.wasAsked(KEEPS_SLIDING, "task-laundry", MONDAY))
        assertEquals(true, plan.checkIn(KEEPS_SLIDING, "task-laundry", MONDAY)?.dismissed)
    }

    @Test
    fun `AC-19 an unsent end-of-day answer shows at once for that day only`() {
        val plan = shown(answer("a1", DAY_FEELING, null, CheckInAnswer.AS_PLANNED))

        assertEquals(CheckInAnswer.AS_PLANNED, plan.checkIn(DAY_FEELING, null, MONDAY)?.answer)
        assertFalse(plan.wasAsked(DAY_FEELING, null, TUESDAY))
    }

    @Test
    fun `AC-20 the same question about another task or another day was not asked`() {
        val plan = shown(answer("a1", KEEPS_SLIDING, "task-laundry", CheckInAnswer.KEEP))

        assertFalse(plan.wasAsked(KEEPS_SLIDING, "task-doctor", MONDAY))
        assertFalse(plan.wasAsked(KEEPS_SLIDING, "task-laundry", WEDNESDAY))
        assertFalse(plan.wasAsked(APPOINTMENT, "task-laundry", MONDAY))
    }

    // First answer kept

    @Test
    fun `AC-20 an unsent answer to a question answered on another phone keeps the first answer`() {
        val plan = shown(answer("a1", DAY_FEELING, null, CheckInAnswer.LIGHTER, date = sunday))

        assertEquals(listOf(sundayHeavier), plan.checkIns)
    }

    @Test
    fun `AC-20 of two unsent answers to the same question the first is kept`() {
        val plan =
            shown(
                answer("a1", KEEPS_SLIDING, "task-laundry", answer = null),
                answer("a2", KEEPS_SLIDING, "task-laundry", CheckInAnswer.LET_GO),
            )

        assertEquals(listOf(CheckInDto(KEEPS_SLIDING, "task-laundry", MONDAY, null)), plan.checkIns - sundayHeavier)
    }

    // Refused like on the server

    @Test
    fun `AC-20 an unsent answer that does not fit its question is left out`() {
        val plan = shown(answer("a1", APPOINTMENT, "task-doctor", CheckInAnswer.HEAVIER))

        assertFalse(plan.wasAsked(APPOINTMENT, "task-doctor", MONDAY))
    }

    @Test
    fun `AC-20 an unsent day question that names a task is left out`() {
        val plan = shown(answer("a1", DAY_FEELING, "task-laundry", CheckInAnswer.LIGHTER))

        assertEquals(listOf(sundayHeavier), plan.checkIns)
    }

    @Test
    fun `AC-20 an unsent task question without a task is left out`() {
        val plan = shown(answer("a1", KEEPS_SLIDING, null, CheckInAnswer.KEEP))

        assertEquals(listOf(sundayHeavier), plan.checkIns)
    }

    @Test
    fun `AC-20 an unsent answer about a task the plan does not have is left out`() {
        val plan = shown(answer("a1", APPOINTMENT, "task-gone", CheckInAnswer.YES))

        assertFalse(plan.wasAsked(APPOINTMENT, "task-gone", MONDAY))
    }

    // Answering never changes the plan

    @Test
    fun `AC-18 answering let it go changes no task occurrence move or setting`() {
        val before = shown()

        val after = shown(answer("a1", KEEPS_SLIDING, "task-laundry", CheckInAnswer.LET_GO))

        assertEquals(before.tasks, after.tasks)
        assertEquals(before.occurrences, after.occurrences)
        assertEquals(before.moves, after.moves)
        assertEquals(before.settings, after.settings)
        assertEquals(before.viewSettings, after.viewSettings)
        assertEquals(before.reminderSettings, after.reminderSettings)
        assertEquals(before.signals, after.signals)
    }

    @Test
    fun `AC-17 answering yes to the appointment question leaves the missed time missed`() {
        val plan = shown(answer("a1", APPOINTMENT, "task-doctor", CheckInAnswer.YES))

        assertEquals(OccurrenceStatus.MISSED, plan.occurrences.single { it.id == "occ-doctor-mon" }.status)
    }

    @Test
    fun `AC-17 an answer and the action it leads to both apply`() {
        val plan =
            shown(
                answer("a1", APPOINTMENT, "task-doctor", CheckInAnswer.YES),
                Action.MarkDone("a2", "task-doctor", MONDAY),
            )

        assertTrue(plan.wasAsked(APPOINTMENT, "task-doctor", MONDAY))
        assertEquals(OccurrenceStatus.DONE, plan.occurrences.single { it.id == "occ-doctor-mon" }.status)
    }

    @Test
    fun `AC-20 actions after a left-out answer still apply`() {
        val plan =
            shown(
                answer("a1", APPOINTMENT, "task-gone", CheckInAnswer.YES),
                Action.EditTask("a2", task("task-laundry", title = "Tøjvask")),
            )

        assertEquals("Tøjvask", plan.tasks.single { it.id == "task-laundry" }.title)
    }
}
