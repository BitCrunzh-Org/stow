package app.stow.client.checkins

import app.stow.api.CheckInDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.client.checkins.CheckInFixtures.MONDAY
import app.stow.client.checkins.CheckInFixtures.THURSDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.WEDNESDAY
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.occurrenceOf
import app.stow.client.checkins.CheckInFixtures.openTask
import app.stow.client.checkins.CheckInFixtures.plan
import app.stow.client.checkins.CheckInFixtures.zone
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-9 "This one keeps sliding" (spec 004 AC-18, AC-20; *Tasks* "Automatic
 * re-planning"; *Views* "Follow-up levels and check-ins").
 *
 * API: `CheckIns.due` and `CheckIns.shown`, see [CheckInsAppointmentTest].
 *
 * Readings chosen where the spec is open:
 * - The question is due as soon as the planner's `KEEPS_SLIDING` signal is
 *   in the synced plan ("when the signal reaches the phone"), on whatever
 *   date is asked about, until it is answered or dismissed. Its date is the
 *   signal's date, the key the answer is stored under.
 * - AC-18 names no notification (AC-17 and AC-19 do), and the questions
 *   channel serves the appointment and end-of-day questions, so this
 *   question shows in Today only: [CheckInQuestion.notifyAt] is null.
 * - [CheckInQuestion.occurrenceId] is the task's occurrence on the signal's
 *   date (the one Let it go skips), null when the plan has none there.
 * - A signal for a task that is no longer in the plan (deleted) asks nothing;
 *   other signal kinds ask nothing.
 * - At None the user is not asked (phase 6 sends it to a helper).
 *
 * Scenario: the planner moved laundry for the third time, to Wednesday 16
 * December 2026; the phone got the signal on Tuesday.
 */
class CheckInsKeepsSlidingTest {
    private val laundry = openTask("laundry", MONDAY)
    private val onWednesday = occurrenceOf(laundry, WEDNESDAY)
    private val sliding = SignalDto(SignalKindDto.KEEPS_SLIDING, laundry.id, WEDNESDAY)

    private val laundryQuestion =
        CheckInQuestion(
            kind = CheckInKind.KEEPS_SLIDING,
            taskId = laundry.id,
            date = WEDNESDAY,
            occurrenceId = occurrenceId(laundry, WEDNESDAY),
            notifyAt = null,
        )

    private fun slidingLaundry(level: FollowUpLevel): ShownPlan {
        val plan = plan(level, tasks = listOf(laundry), occurrences = listOf(onWednesday), signals = listOf(sliding))
        return plan
    }

    /** The questions of this test's kind due on [date]; at Daily the end-of-day question is due too. */
    private fun dueOn(
        plan: ShownPlan,
        date: LocalDate = TUESDAY,
    ): List<CheckInQuestion> {
        val due = CheckIns.due(plan = plan, date = date, zone = zone)
        return due.filter { it.kind == CheckInKind.KEEPS_SLIDING }
    }

    @Test
    fun `AC-18 at Light the keeps-sliding signal asks the question in Today`() {
        assertEquals(listOf(laundryQuestion), dueOn(slidingLaundry(LIGHT)))
    }

    @Test
    fun `AC-18 at Daily the keeps-sliding signal asks the question in Today`() {
        assertEquals(listOf(laundryQuestion), dueOn(slidingLaundry(DAILY)))
    }

    @Test
    fun `AC-18 at None the keeps-sliding question is not shown to the user`() {
        assertEquals(emptyList(), dueOn(slidingLaundry(NONE)))
    }

    @Test
    fun `AC-18 the question is asked as soon as the signal reaches the phone also before the signal's day`() {
        val plan = slidingLaundry(LIGHT)

        assertEquals(listOf(laundryQuestion), dueOn(plan, TUESDAY))
        assertEquals(listOf(laundryQuestion), dueOn(plan, THURSDAY))
        assertEquals(listOf(laundryQuestion), CheckIns.shown(plan, zone, at(TUESDAY, 6)))
    }

    @Test
    fun `AC-18 without an occurrence on the signal's day the question names no occurrence`() {
        val plan = slidingLaundry(LIGHT).copy(occurrences = listOf(occurrenceOf(laundry, THURSDAY)))

        assertEquals(listOf(laundryQuestion.copy(occurrenceId = null)), dueOn(plan))
    }

    @Test
    fun `AC-18 a signal for a task no longer in the plan asks nothing`() {
        val deleted = slidingLaundry(LIGHT).copy(tasks = emptyList(), occurrences = emptyList())

        assertEquals(emptyList(), dueOn(deleted))
    }

    @Test
    fun `AC-18 other planner signals ask nothing`() {
        val others =
            SignalKindDto.entries
                .filter { it != SignalKindDto.KEEPS_SLIDING }
                .map { SignalDto(it, laundry.id, WEDNESDAY) }
        val plan = slidingLaundry(DAILY).copy(signals = others)

        assertEquals(emptyList(), dueOn(plan))
    }

    @Test
    fun `AC-18 a Keep answer means the question never comes back`() {
        val kept = CheckInDto(CheckInKind.KEEPS_SLIDING, laundry.id, WEDNESDAY, CheckInAnswer.KEEP)

        assertEquals(emptyList(), dueOn(slidingLaundry(LIGHT).copy(checkIns = listOf(kept))))
    }

    @Test
    fun `AC-20 a dismissed keeps-sliding question never comes back`() {
        val dismissed = CheckInDto(CheckInKind.KEEPS_SLIDING, laundry.id, WEDNESDAY, null)
        val plan = slidingLaundry(LIGHT).copy(checkIns = listOf(dismissed))

        assertEquals(emptyList(), dueOn(plan, TUESDAY))
        assertEquals(emptyList(), dueOn(plan, THURSDAY))
    }

    @Test
    fun `AC-18 two tasks that keep sliding get one question each`() {
        val dishes = openTask("dishes", MONDAY)
        val plan =
            slidingLaundry(LIGHT).copy(
                tasks = listOf(laundry, dishes),
                signals = listOf(sliding, SignalDto(SignalKindDto.KEEPS_SLIDING, dishes.id, THURSDAY)),
            )

        assertEquals(setOf(laundry.id, dishes.id), dueOn(plan).map { it.taskId }.toSet())
    }
}
