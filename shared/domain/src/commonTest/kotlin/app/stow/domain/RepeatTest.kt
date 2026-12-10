package app.stow.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-3 repeat rules (AC-4). Expected dates come from spec 001 AC-4, the *Tasks*
 * "Task fields" table ("Date: for repeating tasks, the first day") and the
 * owner's answer to issue #3 (day 29-31 falls on the last day of shorter
 * months; "last day of the month" is its own option).
 *
 * Calendar used: Thursday 10 December 2026. 2027 is not a leap year, 2028 is.
 *
 * Range ends ([to]) are chosen so they never fall on an occurrence, except in
 * the test that checks that both [from] and [to] are included.
 */
class RepeatTest {
    private val thursday10Dec2026 = LocalDate(2026, 12, 10)

    private fun task(
        date: LocalDate,
        repeat: RepeatRule,
    ) = Task.create(id = TaskId("t"), title = "Repeating task", date = date, repeat = repeat)

    private fun datesBetween(
        task: Task,
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate> = occurrencesBetween(task, from, to).map { it.date }

    // ---------------------------------------------------------------- none

    @Test
    fun `AC-4 a task that does not repeat has one occurrence on its date`() {
        val once = task(thursday10Dec2026, RepeatRule.None)

        assertEquals(
            listOf(thursday10Dec2026),
            datesBetween(once, LocalDate(2026, 12, 1), LocalDate(2027, 3, 1)),
        )
    }

    @Test
    fun `AC-4 a task that does not repeat has no occurrence in a range that leaves out its date`() {
        val once = task(thursday10Dec2026, RepeatRule.None)

        assertEquals(emptyList(), datesBetween(once, LocalDate(2026, 12, 11), LocalDate(2027, 3, 1)))
    }

    @Test
    fun `AC-4 a task that does not repeat has no next occurrence after its date`() {
        val once = task(thursday10Dec2026, RepeatRule.None)

        assertNull(nextOccurrenceAfter(once, thursday10Dec2026))
    }

    // ---------------------------------------------------------------- daily

    @Test
    fun `AC-4 a daily task falls on every day from its first day`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        assertEquals(
            (10..14).map { LocalDate(2026, 12, it) },
            datesBetween(daily, thursday10Dec2026, LocalDate(2026, 12, 15)).take(5),
        )
    }

    @Test
    fun `AC-4 a repeating task has no occurrence before its first day`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        val dates = datesBetween(daily, LocalDate(2026, 12, 1), LocalDate(2026, 12, 12))

        assertEquals(thursday10Dec2026, dates.first())
        assertTrue(dates.none { it < thursday10Dec2026 })
    }

    @Test
    fun `AC-4 occurrencesBetween includes the from and to dates when they are occurrence dates`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        assertEquals(
            listOf(LocalDate(2026, 12, 10), LocalDate(2026, 12, 11), LocalDate(2026, 12, 12)),
            datesBetween(daily, thursday10Dec2026, LocalDate(2026, 12, 12)),
            "daily from 10 to 12 December includes 12 December",
        )
    }

    @Test
    fun `AC-4 a daily task's next occurrence after a day is the following day`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        assertEquals(LocalDate(2026, 12, 13), nextOccurrenceAfter(daily, LocalDate(2026, 12, 12))?.date)
    }

    @Test
    fun `AC-4 the next occurrence asked for before the first day is the first day`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        assertEquals(thursday10Dec2026, nextOccurrenceAfter(daily, LocalDate(2026, 12, 1))?.date)
    }

    // ---------------------------------------------------------------- chosen weekdays

    @Test
    fun `AC-4 a task on Mondays and Thursdays falls only on those weekdays`() {
        // Starts Thursday 10 December; Monday 14 and Thursday 17 follow.
        val mondaysAndThursdays =
            task(thursday10Dec2026, RepeatRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)))

        assertEquals(
            listOf(LocalDate(2026, 12, 10), LocalDate(2026, 12, 14), LocalDate(2026, 12, 17)),
            datesBetween(mondaysAndThursdays, thursday10Dec2026, LocalDate(2026, 12, 20)),
        )
    }

    @Test
    fun `AC-4 a task on Mondays and Thursdays has Monday as its next occurrence after a Thursday`() {
        val mondaysAndThursdays =
            task(thursday10Dec2026, RepeatRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)))

        assertEquals(LocalDate(2026, 12, 14), nextOccurrenceAfter(mondaysAndThursdays, thursday10Dec2026)?.date)
    }

    @Test
    fun `AC-4 a weekday repeat needs at least one weekday`() {
        assertFailsWith<IllegalArgumentException> { RepeatRule.Weekdays(emptySet()) }
    }

    // ---------------------------------------------------------------- every N days

    @Test
    fun `AC-4 a task every 3 days falls on every third day from its first day`() {
        val every3 = task(thursday10Dec2026, RepeatRule.EveryNDays(3))

        assertEquals(
            listOf(
                LocalDate(2026, 12, 10),
                LocalDate(2026, 12, 13),
                LocalDate(2026, 12, 16),
                LocalDate(2026, 12, 19),
            ),
            datesBetween(every3, thursday10Dec2026, LocalDate(2026, 12, 21)),
        )
    }

    @Test
    fun `AC-4 every N days counts from the first day and not from the start of the range`() {
        // Range starts Monday 14 December; the series is 10, 13, 16, 19 ...
        val every3 = task(thursday10Dec2026, RepeatRule.EveryNDays(3))

        assertEquals(
            listOf(LocalDate(2026, 12, 16), LocalDate(2026, 12, 19)),
            datesBetween(every3, LocalDate(2026, 12, 14), LocalDate(2026, 12, 21)),
        )
    }

    @Test
    fun `AC-4 every N days runs on across a month end`() {
        // 28 Dec + 5 = 2 Jan.
        val every5 = task(LocalDate(2026, 12, 28), RepeatRule.EveryNDays(5))

        assertEquals(LocalDate(2027, 1, 2), nextOccurrenceAfter(every5, LocalDate(2026, 12, 28))?.date)
    }

    @Test
    fun `AC-4 every N days needs N of at least 1`() {
        assertFailsWith<IllegalArgumentException> { RepeatRule.EveryNDays(0) }
    }

    // ---------------------------------------------------------------- monthly on a day number

    @Test
    fun `AC-4 a monthly task on day 15 falls on the 15th of every month`() {
        val on15 = task(LocalDate(2026, 12, 15), RepeatRule.MonthlyOnDay(15))

        assertEquals(
            listOf(LocalDate(2026, 12, 15), LocalDate(2027, 1, 15), LocalDate(2027, 2, 15)),
            datesBetween(on15, LocalDate(2026, 12, 1), LocalDate(2027, 3, 1)),
        )
    }

    @Test
    fun `AC-4 a monthly task on day 31 falls on the last day of shorter months and then back on the 31st`() {
        // Owner answer to #3: day 29-31 falls on the last day of any shorter month.
        val on31 = task(LocalDate(2027, 1, 31), RepeatRule.MonthlyOnDay(31))

        assertEquals(
            listOf(
                LocalDate(2027, 1, 31),
                LocalDate(2027, 2, 28),
                LocalDate(2027, 3, 31),
                LocalDate(2027, 4, 30),
                LocalDate(2027, 5, 31),
                LocalDate(2027, 6, 30),
            ),
            datesBetween(on31, LocalDate(2027, 1, 1), LocalDate(2027, 7, 15)),
        )
    }

    @Test
    fun `AC-4 a monthly task on day 30 falls on 29 February in a leap year`() {
        val on30 = task(LocalDate(2028, 1, 30), RepeatRule.MonthlyOnDay(30))

        assertEquals(
            listOf(LocalDate(2028, 1, 30), LocalDate(2028, 2, 29), LocalDate(2028, 3, 30)),
            datesBetween(on30, LocalDate(2028, 1, 1), LocalDate(2028, 4, 15)),
        )
    }

    @Test
    fun `AC-4 a monthly task on day 29 falls on 28 February in a year that is not a leap year`() {
        val on29 = task(LocalDate(2027, 1, 29), RepeatRule.MonthlyOnDay(29))

        assertEquals(LocalDate(2027, 2, 28), nextOccurrenceAfter(on29, LocalDate(2027, 1, 29))?.date)
    }

    @Test
    fun `AC-4 a monthly task on day 29 falls on 29 February in a leap year`() {
        val on29 = task(LocalDate(2028, 1, 29), RepeatRule.MonthlyOnDay(29))

        assertEquals(LocalDate(2028, 2, 29), nextOccurrenceAfter(on29, LocalDate(2028, 1, 29))?.date)
    }

    @Test
    fun `AC-4 a monthly task on day 31 is never skipped or moved into the next month`() {
        // A whole year: exactly one occurrence in every month, none on 1-3 of a month.
        val on31 = task(LocalDate(2027, 1, 31), RepeatRule.MonthlyOnDay(31))

        val dates = datesBetween(on31, LocalDate(2027, 1, 1), LocalDate(2028, 1, 15))

        assertEquals(12, dates.size)
        assertEquals((1..12).toList(), dates.map { it.month.ordinal + 1 })
        assertTrue(dates.all { it.year == 2027 })
        assertTrue(dates.none { it.day <= 3 })
    }

    @Test
    fun `AC-4 after the short-month date the next monthly occurrence is back on day 31`() {
        val on31 = task(LocalDate(2027, 1, 31), RepeatRule.MonthlyOnDay(31))

        assertEquals(LocalDate(2027, 2, 28), nextOccurrenceAfter(on31, LocalDate(2027, 1, 31))?.date)
        assertEquals(LocalDate(2027, 3, 31), nextOccurrenceAfter(on31, LocalDate(2027, 2, 28))?.date)
    }

    @Test
    fun `AC-4 a monthly day number must be a day of the month`() {
        assertFailsWith<IllegalArgumentException> { RepeatRule.MonthlyOnDay(0) }
        assertFailsWith<IllegalArgumentException> { RepeatRule.MonthlyOnDay(32) }
    }

    // ---------------------------------------------------------------- monthly on the last day

    @Test
    fun `AC-4 a task on the last day of the month falls on the last day of every month`() {
        val lastDay = task(LocalDate(2027, 1, 31), RepeatRule.MonthlyLastDay)

        assertEquals(
            listOf(
                LocalDate(2027, 1, 31),
                LocalDate(2027, 2, 28),
                LocalDate(2027, 3, 31),
                LocalDate(2027, 4, 30),
            ),
            datesBetween(lastDay, LocalDate(2027, 1, 1), LocalDate(2027, 5, 15)),
        )
    }

    @Test
    fun `AC-4 a task on the last day of the month falls on 29 February in a leap year`() {
        val lastDay = task(LocalDate(2028, 1, 31), RepeatRule.MonthlyLastDay)

        assertEquals(LocalDate(2028, 2, 29), nextOccurrenceAfter(lastDay, LocalDate(2028, 1, 31))?.date)
    }

    @Test
    fun `AC-4 last day of the month is not the same as day 30 - it falls on 31 March`() {
        // Starting on 30 November: day 30 gives 30 March, last day gives 31 March.
        val start = LocalDate(2026, 11, 30)
        val lastDay = task(start, RepeatRule.MonthlyLastDay)
        val on30 = task(start, RepeatRule.MonthlyOnDay(30))
        val from = LocalDate(2027, 3, 1)
        val to = LocalDate(2027, 4, 15)

        assertEquals(listOf(LocalDate(2027, 3, 31)), datesBetween(lastDay, from, to))
        assertEquals(listOf(LocalDate(2027, 3, 30)), datesBetween(on30, from, to))
    }

    @Test
    fun `AC-4 a task on the last day of the month starting 30 November continues on 31 December`() {
        val lastDay = task(LocalDate(2026, 11, 30), RepeatRule.MonthlyLastDay)

        assertEquals(LocalDate(2026, 12, 31), nextOccurrenceAfter(lastDay, LocalDate(2026, 11, 30))?.date)
    }

    // ---------------------------------------------------------------- yearly

    @Test
    fun `AC-4 a yearly task falls on the same day every year`() {
        val yearly = task(thursday10Dec2026, RepeatRule.Yearly)

        assertEquals(
            listOf(LocalDate(2026, 12, 10), LocalDate(2027, 12, 10), LocalDate(2028, 12, 10)),
            datesBetween(yearly, LocalDate(2026, 12, 1), LocalDate(2029, 1, 1)),
        )
    }

    @Test
    fun `AC-4 a yearly task on 29 February falls on 28 February in other years and 29 February in leap years`() {
        val leapBirthday = task(LocalDate(2028, 2, 29), RepeatRule.Yearly)

        assertEquals(
            listOf(
                LocalDate(2028, 2, 29),
                LocalDate(2029, 2, 28),
                LocalDate(2030, 2, 28),
                LocalDate(2031, 2, 28),
                LocalDate(2032, 2, 29),
            ),
            datesBetween(leapBirthday, LocalDate(2028, 1, 1), LocalDate(2032, 6, 1)),
        )
    }

    @Test
    fun `AC-4 a yearly task on 29 February is never moved into March`() {
        val leapBirthday = task(LocalDate(2028, 2, 29), RepeatRule.Yearly)

        assertEquals(LocalDate(2029, 2, 28), nextOccurrenceAfter(leapBirthday, LocalDate(2028, 2, 29))?.date)
    }

    // ---------------------------------------------------------------- occurrences produced

    @Test
    fun `AC-4 expanded occurrences belong to the task and start Planned and unmoved`() {
        val daily = task(thursday10Dec2026, RepeatRule.Daily)

        val occurrences = occurrencesBetween(daily, thursday10Dec2026, LocalDate(2026, 12, 12))

        assertTrue(occurrences.isNotEmpty())
        occurrences.forEach {
            assertEquals(daily.id, it.taskId)
            assertEquals(OccurrenceStatus.PLANNED, it.status)
            assertEquals(0, it.moveCount)
            assertEquals(false, it.moved)
        }
    }

    @Test
    fun `AC-4 occurrences of a fixed-time task keep the task's time`() {
        val pills =
            Task.create(
                id = TaskId("pills"),
                title = "Morning pills",
                date = thursday10Dec2026,
                type = TaskType.DAILY_CARE,
                time = LocalTime(8, 30),
            )

        val occurrences = occurrencesBetween(pills, thursday10Dec2026, LocalDate(2026, 12, 12))

        assertTrue(occurrences.isNotEmpty())
        assertTrue(occurrences.all { it.time == LocalTime(8, 30) })
    }

    @Test
    fun `AC-4 occurrences of an open-for-the-day task have no time`() {
        val laundry =
            Task.create(
                id = TaskId("laundry"),
                title = "Laundry",
                date = thursday10Dec2026,
                type = TaskType.HOUSEHOLD,
                repeat = RepeatRule.Daily,
            )

        val occurrences = occurrencesBetween(laundry, thursday10Dec2026, LocalDate(2026, 12, 12))

        assertTrue(occurrences.isNotEmpty())
        assertTrue(occurrences.all { it.time == null })
    }
}
