package app.stow.client.reminders

import app.stow.api.OccurrenceOverridesDto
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
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.store.StoreFixtures
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-6a reminders for tasks without a time: which tasks get one, in which
 * order they get the slots, stable ids and the 48-hour window and cap
 * (spec 004 AC-4a, AC-4, AC-8). Expected API: see
 * [ReminderPlanOpenTaskSlotsTest].
 *
 * Readings chosen where the spec is open:
 * - "The planner's order" is the planner's placement order (`placementOrder`
 *   in `shared/planner`, slice 001 AC-15) as far as the phone's copy holds
 *   it: priority High, Normal, Low; then the nearest Done by date, one
 *   without last; then the most times moved; then the lower energy (changed
 *   for only this time when it is). The planner's last step, the planned
 *   date and time, is the same for all tasks open on one day, so ties end in
 *   the occurrence id, which makes the order independent of row order (AC-8).
 * - Only tasks open for the day without any own reminder (the task's or one
 *   set for only this time) get one; a task that is not Planned neither gets
 *   one nor takes a slot.
 * - The id names the occurrence and the kind only, so it stays when the slot
 *   changes because another task took it or because time passed.
 *
 * Scenario: see [OpenTaskFixtures]. Unless a test says otherwise, the tasks
 * are on Thursday 17 December, it is Thursday at 07:30, the bundle comes at
 * 10:00 and the setting is on.
 */
class ReminderPlanOpenTaskOrderTest {
    private val ten = at(THURSDAY, 10)
    private val halfPastTen = at(THURSDAY, 10, 30)
    private val eleven = at(THURSDAY, 11)

    @Test
    fun `AC-4a gives the earlier slots to tasks with a higher priority`() {
        val low = open("low", priority = Priority.LOW)
        val normal = open("normal", priority = Priority.NORMAL)
        val high = open("high", priority = Priority.HIGH)

        val reminders = remindOn(planOf(low, normal, high))

        assertEquals(listOf(ten, halfPastTen, eleven), reminders.slotsOf(high, normal, low))
    }

    @Test
    fun `AC-4a puts the nearest Done by date first among tasks of the same priority`() {
        val noDate = open("a-none")
        val later = open("b-later").copy(doneBy = LocalDate(2026, 12, 24))
        val sooner = open("c-sooner").copy(doneBy = LocalDate(2026, 12, 19))

        val reminders = remindOn(planOf(noDate, later, sooner))

        assertEquals(listOf(ten, halfPastTen, eleven), reminders.slotsOf(sooner, later, noDate))
    }

    @Test
    fun `AC-4a puts the task moved most times first among tasks otherwise equal`() {
        val tasks = listOf(open("a-never"), open("b-twice"), open("c-once"))
        val moves = mapOf("task-a-never" to 0, "task-b-twice" to 2, "task-c-once" to 1)
        val occurrences = tasks.map { occurrenceOf(it).copy(moveCount = moves.getValue(it.id)) }

        val reminders = remindOn(plan(tasks, occurrences))

        assertEquals(listOf(ten, halfPastTen, eleven), reminders.slotsOf(tasks[1], tasks[2], tasks[0]))
    }

    @Test
    fun `AC-4a puts the lower energy first among tasks otherwise equal`() {
        val heavy = open("a-heavy").copy(energy = 3)
        val light = open("b-light").copy(energy = 1)
        val middle = open("c-middle").copy(energy = 2)

        val reminders = remindOn(planOf(heavy, light, middle))

        assertEquals(listOf(ten, halfPastTen, eleven), reminders.slotsOf(light, middle, heavy))
    }

    @Test
    fun `AC-4a uses the energy changed for only this time in the order`() {
        val heavy = open("b-heavy").copy(energy = 3)
        val lightened = occurrenceOf(heavy, overrides = OccurrenceOverridesDto(energy = 1))
        val middle = open("a-middle").copy(energy = 2)

        val reminders = remindOn(plan(listOf(heavy, middle), listOf(lightened, occurrenceOf(middle))))

        assertEquals(listOf(ten, halfPastTen), reminders.slotsOf(heavy, middle))
    }

    @Test
    fun `AC-4a breaks a full tie by occurrence id whatever the row order`() {
        val tasks = listOf(open("c"), open("a"), open("b"))

        val reminders = remindOn(planOf(*tasks.toTypedArray()))

        assertEquals(listOf(ten, halfPastTen, eleven), reminders.slotsOf(tasks[1], tasks[2], tasks[0]))
    }

    @Test
    fun `AC-4a orders each day on its own`() {
        val tuesdayLow = open("low", TUESDAY, Priority.LOW)
        val wednesdayHigh = open("high", WEDNESDAY, Priority.HIGH)

        val reminders = remindOn(planOf(tuesdayLow, wednesdayHigh), now = earlyTuesday)

        assertEquals(listOf(at(TUESDAY, 15), at(WEDNESDAY, 15)), reminders.slotsOf(tuesdayLow, wednesdayHigh))
    }

    @Test
    fun `AC-4a gives no notification of this kind to a task with an own reminder`() {
        val call = openTask("call", THURSDAY, ownReminder = LocalTime(14, 0))

        val reminders = remindOn(planOf(call))

        assertNull(reminders.slotOf(call))
        assertEquals(listOf(at(THURSDAY, 14)), reminders.filter { it.occurrenceId != null }.map { it.at })
    }

    @Test
    fun `AC-4a gives no notification of this kind to a task with an own reminder set only this time`() {
        val call = open("call")
        val changed = occurrenceOf(call, overrides = OccurrenceOverridesDto(ownReminder = LocalTime(14, 0)))

        val reminders = remindOn(plan(listOf(call), listOf(changed)))

        assertTrue(reminders.openTaskReminders().isEmpty())
    }

    @Test
    fun `AC-4a gives a task that is no longer Planned no notification and no slot`() {
        val laundry = open("a-laundry", priority = Priority.HIGH)
        val dishes = open("b-dishes")
        val occurrences =
            listOf(occurrenceOf(laundry, status = OccurrenceStatus.DONE), occurrenceOf(dishes))

        val reminders = remindOn(plan(listOf(laundry, dishes), occurrences))

        assertEquals(listOf(null, ten), reminders.slotsOf(laundry, dishes))
    }

    @Test
    fun `AC-4a gives a fixed-time task no notification of this kind`() {
        val dentist = fixedTask("dentist", THURSDAY, 15)

        val reminders = remindOn(planOf(dentist))

        assertTrue(reminders.openTaskReminders().isEmpty())
    }

    @Test
    fun `AC-8 gives the same list for the same rows in another order`() {
        val tasks =
            listOf(
                open("laundry", priority = Priority.LOW),
                open("dishes"),
                open("post"),
                open("bins", priority = Priority.HIGH),
                fixedTask("dentist", THURSDAY, 11),
            )
        val occurrences = tasks.map { occurrenceOf(it) }

        val forward = remindOn(plan(tasks, occurrences))
        val backward = remindOn(plan(tasks.reversed(), occurrences.reversed()))

        assertEquals(forward, backward)
        assertEquals(forward, remindOn(plan(tasks, occurrences)))
    }

    @Test
    fun `AC-8 keeps the id when a task with a higher priority takes the slot`() {
        val laundry = open("laundry")
        val before = remindOn(planOf(laundry)).openTaskReminders().single()

        val after = remindOn(planOf(laundry, open("bins", priority = Priority.HIGH)))
        val moved = after.openTaskReminders().single { it.occurrenceId == before.occurrenceId }

        assertEquals(halfPastTen, moved.at)
        assertEquals(before.id, moved.id)
    }

    @Test
    fun `AC-8 keeps the id when the first slot has passed`() {
        val laundry = open("laundry")
        val early = remindOn(planOf(laundry), now = earlyThursday).openTaskReminders().single()

        val later = remindOn(planOf(laundry), now = at(THURSDAY, 10, 5)).openTaskReminders().single()

        assertEquals(halfPastTen, later.at)
        assertEquals(early.id, later.id)
    }

    @Test
    fun `AC-8 gives every notification its own id`() {
        val call = openTask("call", THURSDAY, ownReminder = LocalTime(14, 0))
        val plan = planOf(open("laundry"), open("dishes"), call, fixedTask("dentist", THURSDAY, 15))

        val reminders = remindOn(plan)

        assertEquals(reminders.size, reminders.map { it.id }.toSet().size)
        assertEquals(2, reminders.openTaskReminders().size)
    }

    @Test
    fun `AC-8 gives the reminder of a task without a time another id than its own reminder would have`() {
        val call = open("call")
        val withOwn = occurrenceOf(call, overrides = OccurrenceOverridesDto(ownReminder = LocalTime(14, 0)))

        val own = remindOn(plan(listOf(call), listOf(withOwn))).single { it.kind == NotificationKind.OWN_REMINDER }
        val slot = remindOn(planOf(call)).openTaskReminders().single()

        assertNotEquals(own.id, slot.id)
    }

    @Test
    fun `AC-4 leaves out a reminder for a task without a time more than 48 hours ahead`() {
        val laundry = open("laundry")

        assertNull(remindOn(planOf(laundry), now = earlyTuesday).slotOf(laundry))
        assertEquals(ten, remindOn(planOf(laundry), now = at(TUESDAY, 12)).slotOf(laundry))
    }

    @Test
    fun `AC-4 still plans at most the first 50 notifications`() {
        val noBusy = StoreFixtures.settings().copy(busy = emptyList())
        val tuesday = (10..39).map { open("t$it", TUESDAY) }
        val wednesday = (10..39).map { open("w$it", WEDNESDAY) }
        val medicine = fixedTask("medicine", TUESDAY, 9)
        val tasks = tuesday + wednesday + medicine

        val reminders =
            remindOn(plan(tasks, tasks.map { occurrenceOf(it) }, noBusy), earlyTuesday, ON.copy(gentleRepeats = 0))

        assertEquals(MAX_PLANNED_NOTIFICATIONS, reminders.size)
        assertEquals(at(TUESDAY, 9), reminders.first().at)
        assertEquals(at(WEDNESDAY, 21), reminders.last().at)
        assertEquals(47, reminders.openTaskReminders().size)
    }
}
