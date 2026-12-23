package app.stow.client.reminders

import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.ReminderSettingsDto
import app.stow.client.checkins.CheckInFixtures
import app.stow.client.checkins.CheckInFixtures.THURSDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.WEDNESDAY
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.hoursOn
import app.stow.client.checkins.CheckInFixtures.move
import app.stow.client.checkins.CheckInFixtures.occurrenceOf
import app.stow.client.checkins.CheckInFixtures.openTask
import app.stow.client.checkins.CheckInFixtures.plan
import app.stow.client.checkins.CheckInFixtures.zone
import app.stow.client.checkins.morningNote
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.timesOf
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-13a the morning note as a planned notification (spec 004 AC-16, AC-5, AC-8,
 * AC-15; OQ-5 answer and proposed defaults, issue 180): the morning note is an
 * ordinary planned notification of `planReminders`, one per morning, at the
 * start of waking hours, following the follow-up level (Light only when
 * something moved or entered the waiting list, Daily every morning, None never),
 * with Open only.
 *
 * Expected API (names chosen by these tests), package `app.stow.client.reminders`:
 * - `NotificationKind.MORNING_NOTE`
 * - `NotificationTextKey.MORNING_NOTE` (the counts are not titles, so the text
 *   key stays the same with titles hidden, like the daily bundle)
 * - `PlannedNotification` gains `val note: MorningNote? = null`
 *   (`app.stow.client.checkins.MorningNote` from T-9): the note's counts, set
 *   for the morning note only, so the shells can write "2 opgaver er flyttet.
 *   1 venter på plads. 5 i dag." without any task text in the notification.
 *   `occurrenceId` is null for the note.
 *
 * Readings chosen where the spec is open:
 * - The planned note is exactly what T-9's `morningNote(plan, date, zone)`
 *   gives for each morning in the 48-hour window (same time and counts), so
 *   the morning note on the phone and its notification never disagree.
 * - The follow-up level is the shown plan's (`plan.reminders.followUp`); the
 *   tests pass `plan.reminders` as the settings, as `ReminderSync` does.
 * - A morning whose waking start has passed gets no note (as every other
 *   notification, only those after now are planned).
 * - The 50 cap of AC-4 is for task reminders: "the rest is room for the
 *   morning note and questions", so a note is planned even when 50 task
 *   reminders come before it.
 *
 * Scenario: the week of Monday 14 December 2026, Copenhagen (UTC+01:00),
 * waking hours 08:00 to 22:00. It is Tuesday 23:30, just after the server's
 * re-planning at 23:00 moved laundry to Thursday; the 48 hours run to
 * Thursday 23:30, so Wednesday's and Thursday's mornings are in the window.
 */
class ReminderPlanMorningNoteTest {
    private val laundry = openTask("laundry", TUESDAY)
    private val tuesdayNight = at(TUESDAY, 23)
    private val lateTuesday = at(TUESDAY, 23, 30)

    private fun planned(
        plan: ShownPlan,
        now: Instant = lateTuesday,
    ): List<PlannedNotification> = planReminders(plan, plan.reminders, zone, now)

    private fun notes(
        plan: ShownPlan,
        now: Instant = lateTuesday,
    ): List<PlannedNotification> = planned(plan, now).ofKind(NotificationKind.MORNING_NOTE)

    /** Laundry moved by the planner to Thursday on Tuesday night. */
    private fun laundryMoved(level: FollowUpLevel): ShownPlan {
        val plan =
            plan(
                level,
                tasks = listOf(laundry),
                occurrences = listOf(occurrenceOf(laundry, THURSDAY)),
                moves = listOf(move(1, laundry.id, tuesdayNight)),
            )
        return plan
    }

    /** Laundry put on the waiting list by the planner on Tuesday night. */
    private fun laundryWaiting(level: FollowUpLevel): ShownPlan {
        val plan =
            plan(
                level,
                tasks = listOf(laundry),
                occurrences = listOf(occurrenceOf(laundry, TUESDAY, OccurrenceStatus.WAITING)),
                moves = listOf(move(1, laundry.id, tuesdayNight, to = MoveTargetDto.Waiting)),
            )
        return plan
    }

    // Follow-up levels

    @Test
    fun `AC-16 Daily plans a morning note every morning at the start of waking hours`() {
        val times = planned(plan(DAILY)).timesOf(NotificationKind.MORNING_NOTE)

        assertEquals(listOf(at(WEDNESDAY, 8), at(THURSDAY, 8)), times)
    }

    @Test
    fun `AC-16 Light plans no morning note when nothing moved or entered the waiting list`() {
        val plan = plan(LIGHT, tasks = listOf(openTask("post", WEDNESDAY)))

        assertEquals(emptyList(), notes(plan))
    }

    @Test
    fun `AC-16 Light plans the morning note after the planner moved a task`() {
        assertEquals(listOf(at(WEDNESDAY, 8)), planned(laundryMoved(LIGHT)).timesOf(NotificationKind.MORNING_NOTE))
    }

    @Test
    fun `AC-16 Light plans the morning note after a task entered the waiting list`() {
        assertEquals(listOf(at(WEDNESDAY, 8)), planned(laundryWaiting(LIGHT)).timesOf(NotificationKind.MORNING_NOTE))
    }

    @Test
    fun `AC-16 Light plans no morning note when only the user moved a task`() {
        val byHand = move(1, laundry.id, tuesdayNight, reason = MoveReasonDto.ByHand, actor = ActorDto.USER)
        val plan = laundryMoved(LIGHT).copy(moves = listOf(byHand))

        assertEquals(emptyList(), notes(plan))
    }

    @Test
    fun `AC-16 None never plans a morning note even when tasks moved`() {
        assertEquals(emptyList(), notes(laundryMoved(NONE)))
        assertEquals(emptyList(), notes(laundryWaiting(NONE)))
    }

    @Test
    fun `AC-16 with no reminder settings synced yet the note follows the default level Light`() {
        val noSettings = laundryMoved(DAILY).copy(reminderSettings = null)

        assertEquals(listOf(at(WEDNESDAY, 8)), planned(noSettings).timesOf(NotificationKind.MORNING_NOTE))
    }

    // One notification holding the note

    @Test
    fun `AC-16 there is one morning notification per morning`() {
        val post = openTask("post", WEDNESDAY)
        val shop = openTask("shop", WEDNESDAY)
        val plan = laundryMoved(DAILY).let { it.copy(tasks = it.tasks + post + shop) }
        val shown = plan.copy(occurrences = plan.occurrences + occurrenceOf(post) + occurrenceOf(shop))

        val wednesday = notes(shown).filter { it.at == at(WEDNESDAY, 8) }

        assertEquals(1, wednesday.size)
    }

    @Test
    fun `AC-16 the morning notification holds the note's counts of moved waiting and today`() {
        val post = openTask("post", WEDNESDAY)
        val bins = openTask("bins", TUESDAY)
        val plan =
            plan(
                DAILY,
                tasks = listOf(laundry, bins, post),
                occurrences =
                    listOf(
                        occurrenceOf(laundry, THURSDAY),
                        occurrenceOf(bins, TUESDAY, OccurrenceStatus.WAITING),
                        occurrenceOf(post),
                    ),
                moves =
                    listOf(
                        move(1, laundry.id, tuesdayNight),
                        move(2, bins.id, tuesdayNight, to = MoveTargetDto.Waiting),
                    ),
            )

        val note = notes(plan).first { it.at == at(WEDNESDAY, 8) }.note

        assertNotNull(note)
        assertEquals(1, note.moved)
        assertEquals(1, note.waiting)
        assertEquals(1, note.today)
    }

    @Test
    fun `AC-16 the planned note is the same as the morning note T-9 works out for that day`() {
        val plan = laundryMoved(DAILY)

        val planned = notes(plan).associate { it.at to it.note }

        assertEquals(morningNote(plan, WEDNESDAY, zone), planned[at(WEDNESDAY, 8)])
        assertEquals(morningNote(plan, THURSDAY, zone), planned[at(THURSDAY, 8)])
    }

    @Test
    fun `AC-16 the morning note is about no task and only the note carries counts`() {
        val all = planned(laundryMoved(DAILY))

        all.ofKind(NotificationKind.MORNING_NOTE).forEach { assertNull(it.occurrenceId, "the note is about no task") }
        assertTrue(all.filter { it.kind != NotificationKind.MORNING_NOTE }.all { it.note == null })
    }

    // Open only, text

    @Test
    fun `AC-15 the morning note has Open only`() {
        val note = notes(plan(DAILY)).first()

        assertEquals(listOf(NotificationAction.OPEN), note.actions)
    }

    @Test
    fun `AC-7 the morning note has its own text key`() {
        assertEquals(NotificationTextKey.MORNING_NOTE, notes(plan(DAILY)).first().textKey)
    }

    @Test
    fun `AC-7 with titles hidden the morning note keeps its counts text as it shows no title`() {
        val hidden = plan(DAILY).copy(reminderSettings = ReminderSettingsDto(followUp = DAILY, showTitles = false))

        assertEquals(NotificationTextKey.MORNING_NOTE, notes(hidden).first().textKey)
    }

    // Waking hours and the window

    @Test
    fun `AC-5 the morning note follows that weekday's own waking hours`() {
        val lateWednesday = hoursOn(DayOfWeek.WEDNESDAY, LocalTime(10, 0), LocalTime(20, 0))
        val plan = plan(DAILY, settings = lateWednesday)

        assertEquals(listOf(at(WEDNESDAY, 10), at(THURSDAY, 8)), planned(plan).timesOf(NotificationKind.MORNING_NOTE))
    }

    @Test
    fun `AC-4 a morning whose waking hours have started gets no note any more`() {
        val wednesdayNine = at(WEDNESDAY, 9)

        val times = planned(plan(DAILY), now = wednesdayNine).timesOf(NotificationKind.MORNING_NOTE)

        assertEquals(listOf(at(THURSDAY, 8), at(CheckInFixtures.FRIDAY, 8)), times)
    }

    @Test
    fun `AC-4 the morning note is planned even when 50 task reminders come before it`() {
        val many = (0 until 55).map { n -> ReminderFixtures.fixedTask("call$n", TUESDAY, 8 + n / 6, (n % 6) * 10) }
        val plan = plan(DAILY, tasks = many)
        val early = at(TUESDAY, 7, 30)

        val all = planReminders(plan, plan.reminders.copy(gentleRepeats = 0), zone, early)

        assertEquals(MAX_PLANNED_NOTIFICATIONS, all.ofKind(NotificationKind.FIXED_TIME).size)
        assertEquals(listOf(at(TUESDAY, 8), at(WEDNESDAY, 8)), all.timesOf(NotificationKind.MORNING_NOTE))
    }

    // Stable ids

    @Test
    fun `AC-8 the same plan and now give the same morning notes with the same ids`() {
        assertEquals(notes(laundryMoved(DAILY)), notes(laundryMoved(DAILY)))
    }

    @Test
    fun `AC-8 each morning's note has its own id`() {
        val ids = notes(plan(DAILY)).map { it.id }

        assertEquals(2, ids.toSet().size)
    }

    @Test
    fun `AC-8 the note's id stays the same when now moves on`() {
        val before = notes(plan(DAILY)).first { it.at == at(WEDNESDAY, 8) }.id
        val after = notes(plan(DAILY), now = at(WEDNESDAY, 7)).first { it.at == at(WEDNESDAY, 8) }.id

        assertEquals(before, after)
    }

    @Test
    fun `AC-8 the note's id stays the same when another move changes its counts`() {
        val dishes = openTask("dishes", TUESDAY)
        val one = laundryMoved(DAILY)
        val two =
            one.copy(
                tasks = one.tasks + dishes,
                occurrences = one.occurrences + occurrenceOf(dishes, THURSDAY),
                moves = one.moves + move(2, dishes.id, tuesdayNight),
            )

        val before = notes(one).first { it.at == at(WEDNESDAY, 8) }
        val after = notes(two).first { it.at == at(WEDNESDAY, 8) }

        assertEquals(before.id, after.id)
        assertEquals(2, after.note?.moved)
    }

    @Test
    fun `AC-8 the morning note's id is not the id of any other notification`() {
        val all = planned(laundryMoved(DAILY))

        assertEquals(all.size, all.map { it.id }.toSet().size)
    }
}
