package app.stow.domain

import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-4 capacity limits (AC-8, "Limits can differ per weekday"). Expected values
 * come from the *Tasks* spec "Daily capacity and day load": two limits, energy
 * points and number of tasks, for example 8 energy points and 6 tasks, and each
 * weekday can have its own limits, such as lower on work days.
 */
class CapacityTest {
    @Test
    fun `AC-8 a day limit holds an energy limit and a task count limit`() {
        val limit = DayLimit(energy = 8, tasks = 6)

        assertEquals(8, limit.energy)
        assertEquals(6, limit.tasks)
    }

    @Test
    fun `AC-8 the same limits can be set for every weekday`() {
        val limits = DayLimits.everyDay(DayLimit(energy = 8, tasks = 6))

        for (day in DayOfWeek.entries) {
            assertEquals(DayLimit(energy = 8, tasks = 6), limits.on(day), "limits on $day")
        }
    }

    @Test
    fun `AC-8 limits can be lower on work days than on other weekdays`() {
        val workDay = DayLimit(energy = 4, tasks = 3)
        val freeDay = DayLimit(energy = 8, tasks = 6)
        val workDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val limits = DayLimits(DayOfWeek.entries.associateWith { if (it in workDays) workDay else freeDay })

        assertEquals(workDay, limits.on(DayOfWeek.MONDAY))
        assertEquals(freeDay, limits.on(DayOfWeek.TUESDAY))
        assertEquals(workDay, limits.on(DayOfWeek.FRIDAY))
        assertEquals(freeDay, limits.on(DayOfWeek.SUNDAY))
    }
}
