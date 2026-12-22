package app.stow.client.reminders

import app.stow.client.reminders.OpenTaskFixtures.ON
import app.stow.client.reminders.OpenTaskFixtures.earlyThursday
import app.stow.client.reminders.OpenTaskFixtures.open
import app.stow.client.reminders.OpenTaskFixtures.openTaskReminders
import app.stow.client.reminders.OpenTaskFixtures.remindOn
import app.stow.client.reminders.OpenTaskFixtures.slotOf
import app.stow.client.reminders.OpenTaskFixtures.slotsOf
import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.WEDNESDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.earlyTuesday
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.ReminderSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-6b: each reminder for a task without a time keeps its slot through the
 * day (spec 004 AC-4a, AC-8). Slots are handed out from the bundle time
 * onward within waking hours whatever the time is now; a slot that has
 * already passed (it starts at or before now) is dropped, and the task gets
 * no later slot instead. The phone keeps no record of slots: each time the
 * reminders are worked out, they are worked out the same way from the
 * bundle time, so a task's slot changes only when a change ahead of it in
 * the order pushes it.
 *
 * Scenario: see [OpenTaskFixtures]. Unless a test says otherwise, the tasks
 * are household tasks open for the day on Thursday 17 December, which has
 * no busy time, all of Normal priority, so they take the slots in the order
 * of their names (a, b, c, d); waking hours are 08:00 to 22:00, the bundle
 * comes at 10:00 and "remind me of tasks without a time" is on. Worked out
 * at 07:30, a gets 10:00, b 10:30, c 11:00 and d 11:30.
 */
class ReminderPlanOpenTaskKeepsSlotTest {
    private val laundry = open("a-laundry")
    private val dishes = open("b-dishes")
    private val post = open("c-post")
    private val bins = open("d-bins")

    private val ten = at(THURSDAY, 10)
    private val halfPastTen = at(THURSDAY, 10, 30)
    private val eleven = at(THURSDAY, 11)
    private val halfPastEleven = at(THURSDAY, 11, 30)

    @Test
    fun `AC-4a keeps each task in its slot when the reminders are worked out again later in the day`() {
        val plan = planOf(laundry, dishes, post)
        val early = remindOn(plan, now = earlyThursday)
        assertEquals(listOf(ten, halfPastTen, eleven), early.slotsOf(laundry, dishes, post))

        val later = remindOn(plan, now = at(THURSDAY, 10, 10))

        assertEquals(listOf(null, halfPastTen, eleven), later.slotsOf(laundry, dishes, post))
    }

    @Test
    fun `AC-4a drops a slot that has passed instead of giving the task a later one`() {
        val reminders = remindOn(planOf(laundry), now = at(THURSDAY, 10, 5))

        assertNull(reminders.slotOf(laundry))
        assertTrue(reminders.openTaskReminders().isEmpty())
    }

    @Test
    fun `AC-4a drops a slot that starts exactly now`() {
        val reminders = remindOn(planOf(laundry, dishes), now = ten)

        assertEquals(listOf(null, halfPastTen), reminders.slotsOf(laundry, dishes))
    }

    @Test
    fun `AC-4a gives no task a notification of its own once all their slots have passed even with free slots left`() {
        val reminders = remindOn(planOf(laundry, dishes), now = at(THURSDAY, 13, 10))

        assertTrue(reminders.openTaskReminders().isEmpty())
    }

    @Test
    fun `AC-4a turned on mid-day gives notifications only to tasks whose slot is still ahead`() {
        val plan = planOf(laundry, dishes, post, bins)
        val now = at(THURSDAY, 10, 45)
        assertTrue(remindOn(plan, now = now, settings = ReminderSettings()).openTaskReminders().isEmpty())

        val turnedOn = remindOn(plan, now = now, settings = ON)

        assertEquals(listOf(null, null, eleven, halfPastEleven), turnedOn.slotsOf(laundry, dishes, post, bins))
    }

    @Test
    fun `AC-4a counts busy time and its rest after from the bundle time whatever the time is now`() {
        val tuesdayLaundry = open("a-laundry", TUESDAY)
        val tuesdayDishes = open("b-dishes", TUESDAY)
        val plan = planOf(tuesdayLaundry, tuesdayDishes)
        val early = remindOn(plan, now = earlyTuesday)
        assertEquals(listOf(at(TUESDAY, 15), at(TUESDAY, 15, 30)), early.slotsOf(tuesdayLaundry, tuesdayDishes))

        val later = remindOn(plan, now = at(TUESDAY, 15, 10))

        assertEquals(listOf(null, at(TUESDAY, 15, 30)), later.slotsOf(tuesdayLaundry, tuesdayDishes))
    }

    @Test
    fun `AC-4a keeps the slots of the next day whatever the time is now`() {
        val reminders = remindOn(planOf(laundry, dishes), now = at(WEDNESDAY, 21, 0))

        assertEquals(listOf(ten, halfPastTen), reminders.slotsOf(laundry, dishes))
    }

    @Test
    fun `AC-4a keeps a slot when a task that comes after it in the order is added during the day`() {
        val low = open("e-low", priority = Priority.LOW)

        val reminders = remindOn(planOf(laundry, dishes, low), now = at(THURSDAY, 10, 10))

        assertEquals(listOf(null, halfPastTen, eleven), reminders.slotsOf(laundry, dishes, low))
    }

    @Test
    fun `AC-4a pushes a task to a later slot when a new task with a higher priority comes ahead of it`() {
        val before = remindOn(planOf(laundry, dishes), now = earlyThursday)
        assertEquals(listOf(ten, halfPastTen), before.slotsOf(laundry, dishes))
        val urgent = open("z-urgent", priority = Priority.HIGH)

        val after = remindOn(planOf(urgent, laundry, dishes), now = at(THURSDAY, 10, 10))

        assertEquals(listOf(null, halfPastTen, eleven), after.slotsOf(urgent, laundry, dishes))
    }

    @Test
    fun `AC-4a works the slots out again from the bundle time when a task ahead is done`() {
        val tasks = listOf(laundry, dishes, post)
        val laundryDone = occurrenceOf(laundry, status = OccurrenceStatus.DONE)
        val shown = plan(tasks, listOf(laundryDone, occurrenceOf(dishes), occurrenceOf(post)))

        val reminders = remindOn(shown, now = at(THURSDAY, 10, 10))

        assertEquals(listOf(null, null, halfPastTen), reminders.slotsOf(laundry, dishes, post))
    }

    @Test
    fun `AC-8 gives a task the same slot at every time before that slot`() {
        val plan = planOf(laundry, dishes, post)
        val nows =
            listOf(
                at(WEDNESDAY, 12),
                earlyThursday,
                at(THURSDAY, 9, 59),
                at(THURSDAY, 10, 20),
                at(THURSDAY, 10, 59),
            )

        val slots = nows.map { now -> remindOn(plan, now = now).slotOf(post) }

        assertEquals(nows.map { eleven }, slots)
    }

    @Test
    fun `AC-8 keeps the whole notification of a task still ahead when an earlier slot has passed`() {
        val plan = planOf(laundry, dishes)
        val early = remindOn(plan, now = earlyThursday).openTaskReminders().single { it.at == halfPastTen }

        val later = remindOn(plan, now = at(THURSDAY, 10, 5)).openTaskReminders().single()

        assertEquals(early, later)
    }
}
