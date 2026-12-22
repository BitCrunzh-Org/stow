package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-1 reminder fields on tasks (spec 004 AC-1, AC-2; plan 004
 * "Domain and API"; *Views* "Reminders" table; *Tasks* "Task fields").
 *
 * Expected API (plan 004):
 *
 *     enum class RemindBefore { AT_TIME, MIN_5, MIN_15, MIN_30, MIN_60 }
 *     Task(..., val remindBefore: RemindBefore = RemindBefore.AT_TIME,
 *              val ownReminder: LocalTime? = null)
 *     Task.create(..., remindBefore: RemindBefore = AT_TIME, ownReminder: LocalTime? = null, ...)
 *     OccurrenceOverrides(..., val ownReminder: LocalTime? = null)
 *
 * An own reminder is only allowed on a task open for the day: a fixed-time
 * task with one is refused with [IllegalArgumentException] (plan: "open for
 * the day only; validated").
 *
 * Scenario: the user adds tasks on Thursday 10 December 2026.
 */
class TaskReminderFieldsTest {
    private val id = TaskId("task-1")
    private val thursday = LocalDate(2026, 12, 10)
    private val friday = LocalDate(2026, 12, 11)
    private val quarterToEight = LocalTime(7, 45)

    private fun dentistAtNine(remindBefore: RemindBefore = RemindBefore.AT_TIME): Task =
        Task.create(
            id = id,
            title = "Dentist",
            date = thursday,
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(9, 0),
            remindBefore = remindBefore,
        )

    private fun laundry(ownReminder: LocalTime? = null): Task =
        Task.create(
            id = id,
            title = "Laundry",
            date = thursday,
            type = TaskType.HOUSEHOLD,
            ownReminder = ownReminder,
        )

    // ---------------------------------------------------------------- Remind before

    @Test
    fun `AC-1 Remind offers at the time and 5 15 30 or 60 minutes before in that order`() {
        assertEquals(
            listOf(
                RemindBefore.AT_TIME,
                RemindBefore.MIN_5,
                RemindBefore.MIN_15,
                RemindBefore.MIN_30,
                RemindBefore.MIN_60,
            ),
            RemindBefore.entries,
        )
    }

    @Test
    fun `AC-1 a fixed-time task reminds at the time by default`() {
        assertEquals(RemindBefore.AT_TIME, dentistAtNine().remindBefore)
    }

    @Test
    fun `AC-1 a fixed-time task keeps each Remind choice it is created with`() {
        RemindBefore.entries.forEach { choice ->
            assertEquals(choice, dentistAtNine(choice).remindBefore, "Remind $choice")
        }
    }

    @Test
    fun `AC-1 a task of every type reminds at the time and has no own reminder by default`() {
        TaskType.entries.forEach { type ->
            val task = Task.create(id = id, title = "Task", date = thursday, type = type)

            assertEquals(RemindBefore.AT_TIME, task.remindBefore, "$type remind before")
            assertNull(task.ownReminder, "$type own reminder")
        }
    }

    // ---------------------------------------------------------------- own reminder

    @Test
    fun `AC-1 a task open for the day has no own reminder by default`() {
        assertNull(laundry().ownReminder)
    }

    @Test
    fun `AC-1 a task open for the day keeps the own reminder time it is created with`() {
        assertEquals(quarterToEight, laundry(ownReminder = quarterToEight).ownReminder)
    }

    @Test
    fun `AC-1 a fixed-time task with an own reminder is refused`() {
        val dentist = dentistAtNine()

        assertFailsWith<IllegalArgumentException> { dentist.copy(ownReminder = quarterToEight) }
    }

    @Test
    fun `AC-1 a task with an own reminder cannot be turned into a fixed-time task while it keeps the reminder`() {
        val task = laundry(ownReminder = quarterToEight)

        assertFailsWith<IllegalArgumentException> {
            task.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(9, 0))
        }
    }

    @Test
    fun `AC-1 a task open for the day may drop its own reminder again`() {
        val task = laundry(ownReminder = quarterToEight)

        assertNull(task.copy(ownReminder = null).ownReminder)
    }

    // ---------------------------------------------------------------- only this time

    @Test
    fun `AC-2 changed values for one time have no own reminder by default`() {
        assertNull(OccurrenceOverrides().ownReminder)
        assertNull(OccurrenceOverrides(title = "Kun i dag").ownReminder)
    }

    @Test
    fun `AC-2 an own reminder changed for one time is kept`() {
        val overrides = OccurrenceOverrides(ownReminder = quarterToEight)

        assertEquals(quarterToEight, overrides.ownReminder)
    }

    @Test
    fun `AC-2 changed values with only an own reminder are not empty`() {
        assertFalse(OccurrenceOverrides(ownReminder = quarterToEight).isEmpty)
        assertTrue(OccurrenceOverrides(ownReminder = null).isEmpty)
    }

    // ---------------------------------------------------------------- kept when moved

    @Test
    fun `AC-1 an occurrence moved to the next day keeps the clock time of its own reminder for that time`() {
        val occurrence =
            Occurrence(id, thursday, null, overrides = OccurrenceOverrides(ownReminder = quarterToEight))

        val moved = occurrence.movedTo(friday, null)

        assertEquals(friday, moved.date)
        assertEquals(quarterToEight, moved.overrides?.ownReminder)
    }
}
