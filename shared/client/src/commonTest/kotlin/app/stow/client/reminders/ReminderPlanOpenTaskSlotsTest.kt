package app.stow.client.reminders

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PauseDto
import app.stow.client.reminders.OpenTaskFixtures.ON
import app.stow.client.reminders.OpenTaskFixtures.open
import app.stow.client.reminders.OpenTaskFixtures.openTaskReminders
import app.stow.client.reminders.OpenTaskFixtures.remindOn
import app.stow.client.reminders.OpenTaskFixtures.slotOf
import app.stow.client.reminders.OpenTaskFixtures.slotsOf
import app.stow.client.reminders.OpenTaskFixtures.wakingOn
import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.earlyTuesday
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.store.StoreFixtures
import app.stow.domain.Priority
import app.stow.domain.ReminderSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-6a reminders for tasks without a time: which free 30-minute slot each
 * one gets (spec 004 AC-4a, AC-5). Expected API: a new
 * `NotificationKind.OPEN_TASK`; with `ReminderSettings.openTaskReminders`
 * on, `planReminders` adds one such notification per task open for the day,
 * still Planned that day, with no own reminder, with Done and Postpone and
 * the occurrence id, at the start of its slot.
 *
 * Readings chosen where the spec is open:
 * - Slots are 30 minutes on the planner's grid (:00 and :30,
 *   `SLOT_GRID_MINUTES`). A bundle time off the grid starts the slots at the
 *   first grid time after it; the slot at the bundle time itself can be used
 *   (the bundle does not take a slot).
 * - A slot is taken, as in the planner's `blockedSpans`, by a Planned
 *   fixed-time occurrence of that day from its time (the moved time when the
 *   occurrence has one) for its duration (the duration changed for only this
 *   time when there is one) plus the task's rest after, and by busy time on
 *   that day (not on a paused day) from its start to its end plus its rest
 *   after. Edges may touch.
 * - The whole slot lies inside that weekday's waking hours, as the planner
 *   asks of a task's whole duration; a slot that would run past their end is
 *   not used.
 * - "Later than now" means the slot starts strictly after now, as the
 *   planner's slot search.
 *
 * Scenario: see [OpenTaskFixtures]. Unless a test says otherwise, the tasks
 * are on Thursday 17 December, which has no busy time, it is Thursday at
 * 07:30 and the bundle comes at 10:00.
 */
class ReminderPlanOpenTaskSlotsTest {
    private val laundry = open("laundry")
    private val dishes = open("dishes")
    private val post = open("post")

    @Test
    fun `AC-4a gives an open task without an own reminder a notification of its own with Done and Postpone`() {
        val reminder = remindOn(planOf(laundry)).openTaskReminders().single()

        assertEquals(at(THURSDAY, 10), reminder.at)
        assertEquals(listOf(NotificationAction.DONE, NotificationAction.POSTPONE), reminder.actions)
        assertEquals(occurrenceId(laundry), reminder.occurrenceId)
    }

    @Test
    fun `AC-4a sends nothing new while the setting is off as it is by default`() {
        val plan = planOf(laundry, dishes)

        val off = remindOn(plan, settings = ReminderSettings())

        assertTrue(off.openTaskReminders().isEmpty())
        assertEquals(off, remindOn(plan, settings = ON).filter { it.kind != NotificationKind.OPEN_TASK })
    }

    @Test
    fun `AC-4a keeps the daily bundle when the setting is on`() {
        val bundle = remindOn(planOf(laundry, dishes)).ofKind(NotificationKind.DAILY_BUNDLE).single()

        assertEquals(at(THURSDAY, 10), bundle.at)
        assertEquals(2, bundle.count)
    }

    @Test
    fun `AC-4a hands out the 30-minute slots one after another from the bundle time`() {
        val reminders = remindOn(planOf(laundry, dishes, post))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 10, 30), at(THURSDAY, 11)), times)
    }

    @Test
    fun `AC-4a starts at the bundle time the user picked`() {
        val reminders = remindOn(planOf(laundry), settings = ON.copy(bundleTime = LocalTime(13, 0)))

        assertEquals(at(THURSDAY, 13), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a starts at the first half hour after a bundle time off the grid`() {
        val reminders = remindOn(planOf(laundry, dishes), settings = ON.copy(bundleTime = LocalTime(10, 15)))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10, 30), at(THURSDAY, 11)), times)
    }

    @Test
    fun `AC-4a skips the time of a fixed-time task and its rest after`() {
        val dentist = fixedTask("dentist", THURSDAY, 10, 30).copy(durationMinutes = 60, restAfterMinutes = 30)

        val reminders = remindOn(planOf(dentist, laundry, dishes, post))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 12), at(THURSDAY, 12, 30)), times)
    }

    @Test
    fun `AC-4a skips every slot that a fixed-time task off the half hour overlaps`() {
        val call = fixedTask("call", THURSDAY, 10, 45).copy(durationMinutes = 30)

        val reminders = remindOn(planOf(call, laundry, dishes))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 11, 30)), times)
    }

    @Test
    fun `AC-4a lets a slot start right where a fixed-time task ends`() {
        val call = fixedTask("call", THURSDAY, 10).copy(durationMinutes = 30, restAfterMinutes = 0)

        val reminders = remindOn(planOf(call, laundry))

        assertEquals(at(THURSDAY, 10, 30), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a uses the duration of a fixed-time task changed for only this time`() {
        val call = fixedTask("call", THURSDAY, 10).copy(durationMinutes = 30)
        val longer = occurrenceOf(call, overrides = OccurrenceOverridesDto(durationMinutes = 90))

        val reminders = remindOn(plan(listOf(call, laundry), listOf(longer, occurrenceOf(laundry))))

        assertEquals(at(THURSDAY, 11, 30), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a uses the time a fixed-time occurrence was moved to`() {
        val call = fixedTask("call", THURSDAY, 15).copy(durationMinutes = 30)
        val moved = occurrenceOf(call, time = LocalTime(10, 0))

        val reminders = remindOn(plan(listOf(call, laundry), listOf(moved, occurrenceOf(laundry))))

        assertEquals(at(THURSDAY, 10, 30), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a ignores a fixed-time task on another day`() {
        val call = fixedTask("call", WEDNESDAY, 10).copy(durationMinutes = 120)

        val reminders = remindOn(planOf(call, laundry), now = at(WEDNESDAY, 9))

        assertEquals(at(THURSDAY, 10), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a skips busy time and the rest after it`() {
        val tuesdayLaundry = open("laundry", TUESDAY)

        val reminders = remindOn(planOf(tuesdayLaundry), now = earlyTuesday)

        assertEquals(at(TUESDAY, 15), reminders.slotOf(tuesdayLaundry))
    }

    @Test
    fun `AC-4a skips busy time that starts after the bundle time`() {
        val base = StoreFixtures.settings()
        val gym = base.busy.single().copy(days = listOf(DayOfWeek.THURSDAY), start = LocalTime(9, 0))
        val settings = base.copy(busy = listOf(gym.copy(end = LocalTime(10, 30), restAfterMinutes = 30)))

        val reminders = remindOn(plan(listOf(laundry), listOf(occurrenceOf(laundry)), settings))

        assertEquals(at(THURSDAY, 11), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a ignores busy time on a day it is paused`() {
        val base = StoreFixtures.settings()
        val paused = base.busy.single().copy(pauses = listOf(PauseDto(TUESDAY, TUESDAY)))
        val tuesdayLaundry = open("laundry", TUESDAY)
        val shown = plan(listOf(tuesdayLaundry), listOf(occurrenceOf(tuesdayLaundry)), base.copy(busy = listOf(paused)))

        val reminders = remindOn(shown, now = earlyTuesday)

        assertEquals(at(TUESDAY, 10), reminders.slotOf(tuesdayLaundry))
    }

    @Test
    fun `AC-4a gives out only the slots still ahead of now`() {
        val reminders = remindOn(planOf(laundry, dishes), now = at(THURSDAY, 13, 10))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 13, 30), at(THURSDAY, 14)), times)
    }

    @Test
    fun `AC-4a does not use a slot that starts exactly now`() {
        val reminders = remindOn(planOf(laundry), now = at(THURSDAY, 13))

        assertEquals(at(THURSDAY, 13, 30), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a gives no notification of its own once the free slots of the day have passed`() {
        val reminders = remindOn(planOf(laundry), now = at(THURSDAY, 21, 40))

        assertNull(reminders.slotOf(laundry))
    }

    @Test
    fun `AC-4a gives no notification of its own when no free slot is left but the bundle still counts it`() {
        val settings = wakingOn(DayOfWeek.THURSDAY, LocalTime(8, 0), LocalTime(11, 0))
        val high = open("high", priority = Priority.HIGH)
        val normal = open("normal", priority = Priority.NORMAL)
        val low = open("low", priority = Priority.LOW)
        val tasks = listOf(low, normal, high)

        val reminders = remindOn(plan(tasks, tasks.map { occurrenceOf(it) }, settings))

        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 10, 30), null), reminders.slotsOf(high, normal, low))
        assertEquals(3, reminders.ofKind(NotificationKind.DAILY_BUNDLE).single().count)
    }

    @Test
    fun `AC-4a takes the slots on the day each task is planned`() {
        val tuesdayLaundry = open("laundry", TUESDAY)
        val wednesdayDishes = open("dishes", WEDNESDAY)

        val reminders = remindOn(planOf(tuesdayLaundry, wednesdayDishes), now = earlyTuesday)

        assertEquals(listOf(at(TUESDAY, 15), at(WEDNESDAY, 15)), reminders.slotsOf(tuesdayLaundry, wednesdayDishes))
    }

    @Test
    fun `AC-4a takes the slot on the day an open task was moved to`() {
        val moved = occurrenceOf(open("laundry", TUESDAY)).copy(date = THURSDAY, moveCount = 1)

        val reminders = remindOn(plan(listOf(open("laundry", TUESDAY)), listOf(moved)), now = at(WEDNESDAY, 12))

        assertEquals(listOf(at(THURSDAY, 10)), reminders.openTaskReminders().map { it.at })
    }

    @Test
    fun `AC-5 starts the slots at the start of waking hours when the bundle comes before them`() {
        val reminders = remindOn(planOf(laundry), settings = ON.copy(bundleTime = LocalTime(7, 0)))

        assertEquals(at(THURSDAY, 8), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-5 follows the waking hours of that weekday for the first slot`() {
        val settings = wakingOn(DayOfWeek.THURSDAY, LocalTime(9, 30), LocalTime(22, 0))

        val reminders =
            remindOn(
                plan(listOf(laundry), listOf(occurrenceOf(laundry)), settings),
                settings = ON.copy(bundleTime = LocalTime(7, 0)),
            )

        assertEquals(at(THURSDAY, 9, 30), reminders.slotOf(laundry))
    }

    @Test
    fun `AC-5 gives out no slot at or after the end of waking hours`() {
        val settings = wakingOn(DayOfWeek.THURSDAY, LocalTime(8, 0), LocalTime(11, 30))
        val tasks = listOf(laundry, dishes, post, open("bins"))

        val reminders = remindOn(plan(tasks, tasks.map { occurrenceOf(it) }, settings))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 10, 30), at(THURSDAY, 11)), times)
    }

    @Test
    fun `AC-5 gives out no slot that would run past the end of waking hours`() {
        val settings = wakingOn(DayOfWeek.THURSDAY, LocalTime(8, 0), LocalTime(11, 15))
        val tasks = listOf(laundry, dishes, post)

        val reminders = remindOn(plan(tasks, tasks.map { occurrenceOf(it) }, settings))

        val times = reminders.openTaskReminders().map { it.at }.sorted()
        assertEquals(listOf(at(THURSDAY, 10), at(THURSDAY, 10, 30)), times)
    }
}
