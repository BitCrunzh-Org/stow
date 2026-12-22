package app.stow.client.checkins

import app.stow.api.CheckInDto
import app.stow.client.checkins.CheckInFixtures.MONDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.WEDNESDAY
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.hoursOn
import app.stow.client.checkins.CheckInFixtures.plan
import app.stow.client.checkins.CheckInFixtures.zone
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-9 end-of-day question (spec 004 AC-19, AC-20; *Views* "End-of-day
 * question"; decided question 8).
 *
 * API: `CheckIns.due` and `CheckIns.shown`, see [CheckInsAppointmentTest].
 *
 * Readings chosen where the spec is open:
 * - At Daily the question is due every day, about that day: no task, the
 *   day's date as its key, a notification an hour before that weekday's
 *   waking hours end. Today shows it from then (it "comes" then).
 * - It is due on its own day only; an ignored day is not asked again later.
 * - Waking hours come from the plan settings, 08:00 to 22:00 here, so the
 *   question comes at 21:00.
 *
 * Scenario: Tuesday 15 December 2026.
 */
class CheckInsDayFeelingTest {
    private val tuesdayQuestion =
        CheckInQuestion(
            kind = CheckInKind.DAY_FEELING,
            taskId = null,
            date = TUESDAY,
            occurrenceId = null,
            notifyAt = at(TUESDAY, 21),
        )

    /** The end-of-day question of [date] answered with [answer] (null: dismissed). */
    private fun dayCheckIn(
        date: LocalDate,
        answer: CheckInAnswer?,
    ): CheckInDto {
        val checkIn = CheckInDto(CheckInKind.DAY_FEELING, null, date, answer)
        return checkIn
    }

    private fun dueOn(
        plan: ShownPlan,
        date: LocalDate = TUESDAY,
    ): List<CheckInQuestion> {
        val due = CheckIns.due(plan = plan, date = date, zone = zone)
        return due
    }

    @Test
    fun `AC-19 at Daily the end-of-day question comes an hour before waking hours end`() {
        assertEquals(listOf(tuesdayQuestion), dueOn(plan(DAILY)))
    }

    @Test
    fun `AC-19 at Light there is no end-of-day question`() {
        assertEquals(emptyList(), dueOn(plan(LIGHT)))
    }

    @Test
    fun `AC-19 at None there is no end-of-day question`() {
        assertEquals(emptyList(), dueOn(plan(NONE)))
    }

    @Test
    fun `AC-19 the hour before follows that weekday's own end of waking hours`() {
        val shortWednesday = hoursOn(DayOfWeek.WEDNESDAY, LocalTime(8, 0), LocalTime(20, 30))
        val plan = plan(DAILY, settings = shortWednesday)

        assertEquals(listOf(at(WEDNESDAY, 19, 30)), dueOn(plan, WEDNESDAY).map { it.notifyAt })
        assertEquals(listOf(at(TUESDAY, 21)), dueOn(plan, TUESDAY).map { it.notifyAt })
    }

    @Test
    fun `AC-19 Today shows the question only from an hour before waking hours end`() {
        val plan = plan(DAILY)

        assertEquals(emptyList(), CheckIns.shown(plan, zone, at(TUESDAY, 20, 59)))
        assertEquals(listOf(tuesdayQuestion), CheckIns.shown(plan, zone, at(TUESDAY, 21)))
    }

    @Test
    fun `AC-19 an ignored day is not asked about the next day`() {
        val plan = plan(DAILY)

        assertEquals(listOf(WEDNESDAY), dueOn(plan, WEDNESDAY).map { it.date })
    }

    @Test
    fun `AC-19 one answer for the day means the question never comes back that day`() {
        val answered = plan(DAILY, checkIns = listOf(dayCheckIn(TUESDAY, CheckInAnswer.HEAVIER)))

        assertEquals(emptyList(), dueOn(answered))
        assertEquals(emptyList(), CheckIns.shown(answered, zone, at(TUESDAY, 21, 30)))
    }

    @Test
    fun `AC-20 a dismissed end-of-day question never comes back that day`() {
        val dismissed = plan(DAILY, checkIns = listOf(dayCheckIn(TUESDAY, answer = null)))

        assertEquals(emptyList(), dueOn(dismissed))
    }

    @Test
    fun `AC-20 the answer of another day does not stop today's question`() {
        val monday = plan(DAILY, checkIns = listOf(dayCheckIn(MONDAY, CheckInAnswer.LIGHTER)))

        assertEquals(listOf(tuesdayQuestion), dueOn(monday))
    }
}
