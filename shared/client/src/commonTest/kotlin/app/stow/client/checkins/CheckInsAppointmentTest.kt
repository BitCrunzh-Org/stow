package app.stow.client.checkins

import app.stow.api.CheckInDto
import app.stow.api.RepeatRuleDto
import app.stow.client.checkins.CheckInFixtures.FRIDAY
import app.stow.client.checkins.CheckInFixtures.MONDAY
import app.stow.client.checkins.CheckInFixtures.THURSDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.WEDNESDAY
import app.stow.client.checkins.CheckInFixtures.appointment
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.hoursOn
import app.stow.client.checkins.CheckInFixtures.medicine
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
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-9 "Did you go to the appointment?" (spec 004 AC-17, AC-20; *Views*
 * "Follow-up levels and check-ins"; plan 004 "checkins/CheckIns.kt").
 *
 * Required API (package `app.stow.client.checkins`, pure, no I/O, time passed in):
 * - `data class CheckInQuestion(val kind: CheckInKind, val taskId: String?, val date: LocalDate,
 *   val occurrenceId: String?, val notifyAt: Instant?)`: one question to ask. [kind], [taskId]
 *   and [date] are the key the answer is sent and stored under (`AnswerCheckIn`); [occurrenceId]
 *   is the occurrence the question is about (null for the day question); [notifyAt] is when it
 *   also comes as a notification, null when it only shows quietly in Today.
 * - `object CheckIns` with
 *   `fun due(plan: ShownPlan, date: LocalDate, zone: TimeZone): List<CheckInQuestion>`, the
 *   questions to ask on [date] at the plan's follow-up level (`plan.reminders.followUp`), and
 *   `fun shown(plan: ShownPlan, zone: TimeZone, now: Instant): List<CheckInQuestion>`, the ones
 *   Today shows at [now]: those due on now's date whose [notifyAt] is null or not after [now].
 *   The order of the list is not part of the contract.
 *
 * Readings chosen where the spec is open:
 * - "An Anchored appointment" is a task of type Appointment that is Anchored;
 *   other Missed tasks (Anchored daily care, a movable appointment) get no question.
 * - The question's date is the appointment's day (the Missed occurrence's
 *   date), as the server keys it.
 * - It is due from the morning after and stays in Today until answered or
 *   dismissed, as long as Yes can still mark it done late: up to the plan's
 *   late-marking days after the appointment (3 here). It is not due on the
 *   appointment's own day.
 * - At Light and Daily it is a notification only on the morning after, at
 *   the start of that day's waking hours ("asks once"); on later days and at
 *   None it shows quietly in Today only.
 *
 * Scenario: an Anchored doctor's appointment on Monday 14 December 2026 at
 * 10:00 ended Missed; waking hours 08:00 to 22:00; late marking within 3 days.
 */
class CheckInsAppointmentTest {
    private val doctor = appointment("doctor", MONDAY)
    private val missed = occurrenceOf(doctor, status = OccurrenceStatus.MISSED)

    private fun missedDoctor(level: FollowUpLevel): ShownPlan {
        val plan = plan(level, tasks = listOf(doctor), occurrences = listOf(missed))
        return plan
    }

    /** The doctor's appointment question of [date] answered with [answer] (null: dismissed). */
    private fun doctorCheckIn(
        date: LocalDate,
        answer: CheckInAnswer?,
    ): CheckInDto {
        val checkIn = CheckInDto(CheckInKind.APPOINTMENT, doctor.id, date, answer)
        return checkIn
    }

    private fun question(notifyAt: Instant?): CheckInQuestion {
        val question =
            CheckInQuestion(
                kind = CheckInKind.APPOINTMENT,
                taskId = doctor.id,
                date = MONDAY,
                occurrenceId = occurrenceId(doctor),
                notifyAt = notifyAt,
            )
        return question
    }

    /** The questions of this test's kind due on [date]; at Daily the end-of-day question is due too. */
    private fun dueOn(
        plan: ShownPlan,
        date: LocalDate,
    ): List<CheckInQuestion> {
        val due = CheckIns.due(plan = plan, date = date, zone = zone)
        return due.filter { it.kind == CheckInKind.APPOINTMENT }
    }

    // Follow-up levels

    @Test
    fun `AC-17 at Light the morning after a Missed Anchored appointment asks with a notification`() {
        assertEquals(listOf(question(notifyAt = at(TUESDAY, 8))), dueOn(missedDoctor(LIGHT), TUESDAY))
    }

    @Test
    fun `AC-17 at Daily the morning after a Missed Anchored appointment asks with a notification`() {
        assertEquals(listOf(question(notifyAt = at(TUESDAY, 8))), dueOn(missedDoctor(DAILY), TUESDAY))
    }

    @Test
    fun `AC-17 at None the question shows quietly in Today without a notification`() {
        assertEquals(listOf(question(notifyAt = null)), dueOn(missedDoctor(NONE), TUESDAY))
    }

    @Test
    fun `AC-17 the notification comes at the start of that morning's own waking hours`() {
        val lateTuesday = hoursOn(DayOfWeek.TUESDAY, LocalTime(9, 30), LocalTime(22, 0))
        val plan = missedDoctor(LIGHT).copy(settings = lateTuesday)

        assertEquals(listOf(question(notifyAt = at(TUESDAY, 9, 30))), dueOn(plan, TUESDAY))
    }

    // Which tasks

    @Test
    fun `AC-17 no question on the appointment's own day`() {
        assertEquals(emptyList(), dueOn(missedDoctor(LIGHT), MONDAY))
    }

    @Test
    fun `AC-17 no question for an appointment that was done or is still Planned`() {
        val doneOccurrence = occurrenceOf(doctor, status = OccurrenceStatus.DONE)
        val done = plan(LIGHT, tasks = listOf(doctor), occurrences = listOf(doneOccurrence))
        val planned = plan(LIGHT, tasks = listOf(doctor))

        assertEquals(emptyList(), dueOn(done, TUESDAY))
        assertEquals(emptyList(), dueOn(planned, TUESDAY))
    }

    @Test
    fun `AC-17 no question for a Missed task that is not an Anchored appointment`() {
        val pills = medicine("pills", MONDAY)
        val movable = appointment("hairdresser", MONDAY, hour = 14, anchored = false)
        val laundry = openTask("laundry", MONDAY)
        val tasks = listOf(pills, movable, laundry)
        val missedAll = tasks.map { occurrenceOf(it, status = OccurrenceStatus.MISSED) }
        val plan = plan(LIGHT, tasks = tasks, occurrences = missedAll)

        assertEquals(emptyList(), dueOn(plan, TUESDAY))
    }

    @Test
    fun `AC-17 each Missed occurrence of a repeating appointment gets its own question`() {
        val weekly = doctor.copy(repeat = RepeatRuleDto.Daily)
        val plan =
            plan(
                LIGHT,
                tasks = listOf(weekly),
                occurrences =
                    listOf(
                        occurrenceOf(weekly, MONDAY, OccurrenceStatus.MISSED),
                        occurrenceOf(weekly, TUESDAY, OccurrenceStatus.MISSED),
                    ),
                checkIns = listOf(CheckInDto(CheckInKind.APPOINTMENT, weekly.id, MONDAY, CheckInAnswer.NO)),
            )

        val due = dueOn(plan, WEDNESDAY)

        assertEquals(listOf(TUESDAY), due.map { it.date })
        assertEquals(listOf(occurrenceId(weekly, TUESDAY)), due.map { it.occurrenceId })
    }

    // Later days

    @Test
    fun `AC-17 an unanswered question stays in Today on later days without a new notification`() {
        assertEquals(listOf(question(notifyAt = null)), dueOn(missedDoctor(LIGHT), WEDNESDAY))
        assertEquals(listOf(question(notifyAt = null)), dueOn(missedDoctor(DAILY), THURSDAY))
    }

    @Test
    fun `AC-17 the question goes away once the late-marking days have passed`() {
        assertEquals(emptyList(), dueOn(missedDoctor(LIGHT), FRIDAY))
    }

    // Asked once

    @Test
    fun `AC-17 a Yes answer means the question never comes back`() {
        val answered = missedDoctor(LIGHT).copy(checkIns = listOf(doctorCheckIn(MONDAY, CheckInAnswer.YES)))

        assertEquals(emptyList(), dueOn(answered, TUESDAY))
        assertEquals(emptyList(), dueOn(answered, WEDNESDAY))
    }

    @Test
    fun `AC-20 a dismissed appointment question never comes back`() {
        val dismissed = missedDoctor(NONE).copy(checkIns = listOf(doctorCheckIn(MONDAY, answer = null)))

        assertEquals(emptyList(), dueOn(dismissed, TUESDAY))
    }

    @Test
    fun `AC-20 an answer about another day of the task does not stop this question`() {
        val otherDay = missedDoctor(LIGHT).copy(checkIns = listOf(doctorCheckIn(TUESDAY, answer = null)))

        assertEquals(listOf(question(notifyAt = at(TUESDAY, 8))), dueOn(otherDay, TUESDAY))
    }

    // Shown in Today

    @Test
    fun `AC-17 Today shows the question from the start of waking hours the morning after`() {
        val plan = missedDoctor(LIGHT)

        assertEquals(emptyList(), CheckIns.shown(plan, zone, at(TUESDAY, 7, 59)))
        assertEquals(listOf(question(notifyAt = at(TUESDAY, 8))), CheckIns.shown(plan, zone, at(TUESDAY, 8)))
    }

    @Test
    fun `AC-17 at None Today shows the question all through the morning after`() {
        assertTrue(CheckIns.shown(missedDoctor(NONE), zone, at(TUESDAY, 6)).isNotEmpty())
    }
}
