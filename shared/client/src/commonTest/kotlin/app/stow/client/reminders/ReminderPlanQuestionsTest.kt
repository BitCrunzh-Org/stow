package app.stow.client.reminders

import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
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
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-13a the check-in questions as planned notifications (spec 004 AC-17 …
 * AC-20, AC-5, AC-7, AC-8, AC-15; OQ-5 answer and proposed defaults, issue
 * 180). "Did you go to the appointment?" comes at the start of waking hours
 * the morning after, at Light and Daily; the end-of-day question an hour
 * before waking hours end, at Daily only; "This one keeps sliding" stays a
 * card in Today and is never a notification. Each question is its own
 * notification with Open only; a question answered or dismissed (on any
 * phone, AC-20) gets none.
 *
 * Expected API (names chosen by these tests), package `app.stow.client.reminders`:
 * - `NotificationKind.APPOINTMENT_QUESTION` and `NotificationKind.DAY_FEELING_QUESTION`
 * - `NotificationTextKey.APPOINTMENT_QUESTION` ("Var du til <titel>?", the
 *   title looked up by `occurrenceId` as for a reminder),
 *   `NotificationTextKey.DAY_FEELING_QUESTION` ("Hvordan føltes i dag i forhold
 *   til planen?") and `NotificationTextKey.QUESTION_HIDDEN` ("Stow: et spørgsmål");
 *   a private task's question uses the existing `PRIVATE_TASK` ("En privat opgave").
 * - The appointment question's `occurrenceId` is the Missed occurrence it asks
 *   about; the end-of-day question's is null.
 *
 * Readings chosen where the spec is open:
 * - Which questions come as notifications, and when, is what T-9's
 *   `CheckIns.due` gives with a `notifyAt` (so the card in Today and the
 *   notification agree).
 * - With titles hidden every question reads "Stow: et spørgsmål", the
 *   end-of-day question too (as AC-7 makes every reminder neutral with titles
 *   hidden); with titles hidden a private task's question also reads the
 *   neutral text, as its reminders do.
 * - Like the morning note, the questions are outside the 50 cap of AC-4.
 *
 * Scenario: the week of Monday 14 December 2026, Copenhagen (UTC+01:00),
 * waking hours 08:00 to 22:00, late marking within 3 days. The dentist
 * appointment was on Monday at 10:00 and ended Missed; it is Monday 23:00,
 * so the 48 hours run to Wednesday 23:00.
 */
class ReminderPlanQuestionsTest {
    private val dentist = appointment("dentist", MONDAY)
    private val mondayNight = at(MONDAY, 23)

    private fun planned(
        plan: ShownPlan,
        now: Instant = mondayNight,
    ): List<PlannedNotification> = planReminders(plan, plan.reminders, zone, now)

    private fun questions(
        plan: ShownPlan,
        now: Instant = mondayNight,
    ): List<PlannedNotification> = planned(plan, now).ofKind(NotificationKind.APPOINTMENT_QUESTION)

    private fun dayQuestions(
        plan: ShownPlan,
        now: Instant = mondayNight,
    ): List<PlannedNotification> = planned(plan, now).ofKind(NotificationKind.DAY_FEELING_QUESTION)

    /** The dentist appointment on Monday that ended Missed, at [level]. */
    private fun missedDentist(level: FollowUpLevel): ShownPlan {
        val plan =
            plan(
                level,
                tasks = listOf(dentist),
                occurrences = listOf(occurrenceOf(dentist, status = OccurrenceStatus.MISSED)),
            )
        return plan
    }

    private fun ShownPlan.withTitlesHidden(): ShownPlan =
        copy(reminderSettings = ReminderSettingsDto(followUp = reminders.followUp, showTitles = false))

    // The appointment question

    @Test
    fun `AC-17 at Light the appointment question comes the morning after at the start of waking hours`() {
        val times = planned(missedDentist(LIGHT)).timesOf(NotificationKind.APPOINTMENT_QUESTION)

        assertEquals(listOf(at(TUESDAY, 8)), times)
    }

    @Test
    fun `AC-17 at Daily the appointment question comes the morning after at the start of waking hours`() {
        val times = planned(missedDentist(DAILY)).timesOf(NotificationKind.APPOINTMENT_QUESTION)

        assertEquals(listOf(at(TUESDAY, 8)), times)
    }

    @Test
    fun `AC-17 at None the appointment question is no notification`() {
        assertEquals(emptyList(), questions(missedDentist(NONE)))
    }

    @Test
    fun `AC-17 the appointment question is about the Missed occurrence`() {
        assertEquals(listOf(occurrenceId(dentist)), questions(missedDentist(LIGHT)).map { it.occurrenceId })
    }

    @Test
    fun `AC-17 an appointment that is still Planned or was Done gets no question`() {
        listOf(OccurrenceStatus.PLANNED, OccurrenceStatus.DONE).forEach { status ->
            val plan = missedDentist(DAILY).copy(occurrences = listOf(occurrenceOf(dentist, status = status)))
            assertEquals(emptyList(), questions(plan), "status $status")
        }
    }

    @Test
    fun `AC-17 a movable appointment or Missed daily care gets no question`() {
        val movable = appointment("hairdresser", MONDAY, anchored = false)
        val pills = medicine("pills", MONDAY)
        val plan =
            plan(
                DAILY,
                tasks = listOf(movable, pills),
                occurrences =
                    listOf(
                        occurrenceOf(movable, status = OccurrenceStatus.MISSED),
                        occurrenceOf(pills, status = OccurrenceStatus.MISSED),
                    ),
            )

        assertEquals(emptyList(), questions(plan))
    }

    @Test
    fun `AC-17 the question is a notification only the morning after and not on later mornings`() {
        val tuesdayNoon = at(TUESDAY, 12)

        assertEquals(emptyList(), questions(missedDentist(DAILY), now = tuesdayNoon))
    }

    @Test
    fun `AC-17 each missed appointment's question is its own notification`() {
        val doctor = appointment("doctor", MONDAY, hour = 14)
        val plan =
            plan(
                LIGHT,
                tasks = listOf(dentist, doctor),
                occurrences =
                    listOf(
                        occurrenceOf(dentist, status = OccurrenceStatus.MISSED),
                        occurrenceOf(doctor, status = OccurrenceStatus.MISSED),
                    ),
            )

        val asked = questions(plan)

        assertEquals(setOf(occurrenceId(dentist), occurrenceId(doctor)), asked.map { it.occurrenceId }.toSet())
        assertEquals(2, asked.map { it.id }.toSet().size)
    }

    @Test
    fun `AC-17 the appointment question is not part of the morning note`() {
        val all = planned(missedDentist(DAILY))

        assertEquals(1, all.ofKind(NotificationKind.APPOINTMENT_QUESTION).size)
        assertEquals(1, all.ofKind(NotificationKind.MORNING_NOTE).count { it.at == at(TUESDAY, 8) })
    }

    @Test
    fun `AC-17 the appointment question follows that weekday's waking hours`() {
        val lateTuesday = hoursOn(DayOfWeek.TUESDAY, LocalTime(9, 30), LocalTime(21, 0))
        val plan = missedDentist(LIGHT).copy(settings = lateTuesday)

        assertEquals(listOf(at(TUESDAY, 9, 30)), planned(plan).timesOf(NotificationKind.APPOINTMENT_QUESTION))
    }

    // The end-of-day question

    @Test
    fun `AC-19 at Daily the end-of-day question comes an hour before waking hours end`() {
        val times = planned(plan(DAILY)).timesOf(NotificationKind.DAY_FEELING_QUESTION)

        assertEquals(listOf(at(TUESDAY, 21), at(WEDNESDAY, 21)), times)
    }

    @Test
    fun `AC-19 at Light and None there is no end-of-day question`() {
        assertEquals(emptyList(), dayQuestions(plan(LIGHT)))
        assertEquals(emptyList(), dayQuestions(plan(NONE)))
    }

    @Test
    fun `AC-19 the end-of-day question follows that weekday's waking hours`() {
        val shortWednesday = hoursOn(DayOfWeek.WEDNESDAY, LocalTime(8, 0), LocalTime(20, 0))
        val plan = plan(DAILY, settings = shortWednesday)

        val times = planned(plan).timesOf(NotificationKind.DAY_FEELING_QUESTION)

        assertEquals(listOf(at(TUESDAY, 21), at(WEDNESDAY, 19)), times)
    }

    @Test
    fun `AC-19 the end-of-day question is about no task`() {
        assertTrue(dayQuestions(plan(DAILY)).all { it.occurrenceId == null })
    }

    @Test
    fun `AC-19 today's end-of-day question is not planned once its time has passed`() {
        val tuesdayLate = at(TUESDAY, 22, 30)

        val times = planned(plan(DAILY), now = tuesdayLate).timesOf(NotificationKind.DAY_FEELING_QUESTION)

        assertEquals(listOf(at(WEDNESDAY, 21), at(THURSDAY, 21)), times)
    }

    // Keeps sliding

    @Test
    fun `AC-18 keeps sliding is never a notification`() {
        val laundry = openTask("laundry", TUESDAY)
        val sliding = SignalDto(SignalKindDto.KEEPS_SLIDING, laundry.id, TUESDAY)
        val plan =
            plan(
                LIGHT,
                tasks = listOf(laundry),
                occurrences = listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE)),
                signals = listOf(sliding),
            )

        assertEquals(emptyList(), planned(plan))
    }

    @Test
    fun `AC-18 keeps sliding adds no notification at Daily either`() {
        val laundry = openTask("laundry", TUESDAY)
        val sliding = SignalDto(SignalKindDto.KEEPS_SLIDING, laundry.id, TUESDAY)
        val without = plan(DAILY, tasks = listOf(laundry))

        assertEquals(planned(without), planned(without.copy(signals = listOf(sliding))))
    }

    // Asked once only

    @Test
    fun `AC-20 an appointment question answered in the app gets no notification`() {
        val answered = CheckInDto(CheckInKind.APPOINTMENT, dentist.id, MONDAY, CheckInAnswer.YES)
        val plan = missedDentist(LIGHT).copy(checkIns = listOf(answered))

        assertEquals(emptyList(), questions(plan))
    }

    @Test
    fun `AC-20 a dismissed appointment question gets no notification`() {
        val dismissed = CheckInDto(CheckInKind.APPOINTMENT, dentist.id, MONDAY, answer = null)
        val plan = missedDentist(LIGHT).copy(checkIns = listOf(dismissed))

        assertEquals(emptyList(), questions(plan))
    }

    @Test
    fun `AC-20 an answered end-of-day question gets no notification and the next day's still comes`() {
        val answered = CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.AS_PLANNED)
        val plan = plan(DAILY, checkIns = listOf(answered))

        assertEquals(listOf(at(WEDNESDAY, 21)), planned(plan).timesOf(NotificationKind.DAY_FEELING_QUESTION))
    }

    @Test
    fun `AC-20 a dismissed end-of-day question gets no notification`() {
        val dismissed = CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, answer = null)
        val plan = plan(DAILY, checkIns = listOf(dismissed))

        assertEquals(listOf(at(WEDNESDAY, 21)), planned(plan).timesOf(NotificationKind.DAY_FEELING_QUESTION))
    }

    // Open only and text

    @Test
    fun `AC-15 every question notification has Open only`() {
        val all = planned(missedDentist(DAILY))
        val asked =
            all.ofKind(NotificationKind.APPOINTMENT_QUESTION) + all.ofKind(NotificationKind.DAY_FEELING_QUESTION)

        assertTrue(asked.isNotEmpty())
        asked.forEach { assertEquals(listOf(NotificationAction.OPEN), it.actions, it.kind.name) }
    }

    @Test
    fun `AC-7 the appointment question has the question text key`() {
        val keys = questions(missedDentist(LIGHT)).map { it.textKey }

        assertEquals(listOf(NotificationTextKey.APPOINTMENT_QUESTION), keys)
    }

    @Test
    fun `AC-7 a private appointment's question reads as a private task`() {
        val secret = dentist.copy(private = true)
        val plan = missedDentist(LIGHT).copy(tasks = listOf(secret))

        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), questions(plan).map { it.textKey })
    }

    @Test
    fun `AC-7 with titles hidden the appointment question reads the neutral question text`() {
        val plan = missedDentist(LIGHT).withTitlesHidden()

        assertEquals(listOf(NotificationTextKey.QUESTION_HIDDEN), questions(plan).map { it.textKey })
    }

    @Test
    fun `AC-7 with titles hidden a private appointment's question also reads the neutral question text`() {
        val plan = missedDentist(LIGHT).copy(tasks = listOf(dentist.copy(private = true))).withTitlesHidden()

        assertEquals(listOf(NotificationTextKey.QUESTION_HIDDEN), questions(plan).map { it.textKey })
    }

    @Test
    fun `AC-7 the end-of-day question has its own text key`() {
        assertTrue(dayQuestions(plan(DAILY)).all { it.textKey == NotificationTextKey.DAY_FEELING_QUESTION })
    }

    @Test
    fun `AC-7 with titles hidden the end-of-day question reads the neutral question text`() {
        val hidden = dayQuestions(plan(DAILY).withTitlesHidden())

        assertTrue(hidden.isNotEmpty())
        assertTrue(hidden.all { it.textKey == NotificationTextKey.QUESTION_HIDDEN })
    }

    // Stable ids

    @Test
    fun `AC-8 the same plan and now give the same questions with the same ids`() {
        assertEquals(planned(missedDentist(DAILY)), planned(missedDentist(DAILY)))
    }

    @Test
    fun `AC-8 a question's id stays the same when now moves on`() {
        val before = questions(missedDentist(LIGHT)).single().id
        val after = questions(missedDentist(LIGHT), now = at(TUESDAY, 7, 30)).single().id

        assertEquals(before, after)
    }

    @Test
    fun `AC-8 each day's end-of-day question has its own id and no id is shared`() {
        val all = planned(missedDentist(DAILY))

        assertEquals(
            2,
            all
                .ofKind(NotificationKind.DAY_FEELING_QUESTION)
                .map { it.id }
                .toSet()
                .size,
        )
        assertEquals(all.size, all.map { it.id }.toSet().size)
    }
}
