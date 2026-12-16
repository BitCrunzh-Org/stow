// Named Repeat.kt as in plan.md: it holds the rule and its expansion.
@file:Suppress("MatchingDeclarationName")

package app.stow.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.monthsUntil
import kotlinx.datetime.plus

/**
 * How a task repeats (AC-4). A repeating task's date is its first day: no
 * occurrence falls before it.
 */
sealed interface RepeatRule {
    data object None : RepeatRule

    data object Daily : RepeatRule

    /** On each of the chosen [days] of the week. */
    data class Weekdays(
        val days: Set<DayOfWeek>,
    ) : RepeatRule {
        init {
            require(days.isNotEmpty()) { "A weekday repeat needs at least one weekday" }
        }
    }

    /** Every [n] days, counted from the task's date. */
    data class EveryNDays(
        val n: Int,
    ) : RepeatRule {
        init {
            require(n >= 1) { "Every N days needs N of at least 1" }
        }
    }

    /**
     * Every month on [day]. In a month shorter than [day] it falls on that
     * month's last day, never in the next month (owner answer to issue #3).
     */
    data class MonthlyOnDay(
        val day: Int,
    ) : RepeatRule {
        init {
            require(day in 1..MAX_DAY_OF_MONTH) { "A monthly day must be 1 to 31" }
        }
    }

    /** Every month on its last day. */
    data object MonthlyLastDay : RepeatRule

    /** Every year on the task's day and month; 29 February falls on 28 February in other years. */
    data object Yearly : RepeatRule
}

private const val MAX_DAY_OF_MONTH = 31

/**
 * True when the rule gives an occurrence on every calendar day: [RepeatRule.Daily],
 * every 1 day, or all seven weekdays. "Another day" on such a task skips that
 * one time instead (spec 003 AC-24, AC-47; OQ-15 (b) #96).
 */
val RepeatRule.coversEveryDay: Boolean
    get() =
        when (this) {
            RepeatRule.Daily -> true
            is RepeatRule.EveryNDays -> n == 1
            is RepeatRule.Weekdays -> days.size == DayOfWeek.entries.size
            else -> false
        }

/**
 * The task's occurrences dated from [from] to [to], both included, in date
 * order. Each starts Planned and unmoved, at the task's time (none when the
 * task is open for the day).
 */
fun occurrencesBetween(
    task: Task,
    from: LocalDate,
    to: LocalDate,
): List<Occurrence> =
    repeatDates(task, from)
        .dropWhile { it < from }
        .takeWhile { it <= to }
        .map { task.occurrenceOn(it) }
        .toList()

/** The task's first occurrence dated strictly after [date], or null if there is none. */
fun nextOccurrenceAfter(
    task: Task,
    date: LocalDate,
): Occurrence? =
    repeatDates(task, date.plus(1, DateTimeUnit.DAY))
        .firstOrNull { it > date }
        ?.let { task.occurrenceOn(it) }

private fun Task.occurrenceOn(date: LocalDate): Occurrence = Occurrence(taskId = id, date = date, time = time)

/**
 * The task's occurrence dates in order, from the first one on or after
 * [from] (or the task's date, if later). Infinite for repeating rules.
 */
private fun repeatDates(
    task: Task,
    from: LocalDate,
): Sequence<LocalDate> {
    val first = task.date
    val start = maxOf(first, from)
    return when (val rule = task.repeat) {
        RepeatRule.None -> {
            sequenceOf(first)
        }

        RepeatRule.Daily -> {
            generateSequence(start) { it.plus(1, DateTimeUnit.DAY) }
        }

        is RepeatRule.Weekdays -> {
            generateSequence(start) { it.plus(1, DateTimeUnit.DAY) }.filter { it.dayOfWeek in rule.days }
        }

        is RepeatRule.EveryNDays -> {
            val stepsToStart = (first.daysUntil(start) + rule.n - 1) / rule.n
            generateSequence(first.plus(stepsToStart * rule.n, DateTimeUnit.DAY)) {
                it.plus(rule.n, DateTimeUnit.DAY)
            }
        }

        is RepeatRule.MonthlyOnDay -> {
            monthStarts(first, start).map { it.withDayClamped(rule.day) }.filter { it >= first }
        }

        RepeatRule.MonthlyLastDay -> {
            monthStarts(first, start).map { it.lastDayOfMonth() }.filter { it >= first }
        }

        RepeatRule.Yearly -> {
            generateSequence(LocalDate(start.year, 1, 1)) { it.plus(1, DateTimeUnit.YEAR) }
                .map { LocalDate(it.year, first.month.ordinal + 1, 1).withDayClamped(first.day) }
                .filter { it >= first }
        }
    }
}

/** First days of each month, from the month of [start] (never before the month of [first]). */
private fun monthStarts(
    first: LocalDate,
    start: LocalDate,
): Sequence<LocalDate> {
    val firstMonth = LocalDate(first.year, first.month, 1)
    val skip = firstMonth.monthsUntil(LocalDate(start.year, start.month, 1)).coerceAtLeast(0)
    return generateSequence(firstMonth.plus(skip, DateTimeUnit.MONTH)) { it.plus(1, DateTimeUnit.MONTH) }
}

private fun LocalDate.lastDayOfMonth(): LocalDate {
    val firstOfNextMonth = LocalDate(year, month, 1).plus(1, DateTimeUnit.MONTH)
    return firstOfNextMonth.minus(1, DateTimeUnit.DAY)
}

/** This month on [day], or on its last day if the month is shorter. */
private fun LocalDate.withDayClamped(day: Int): LocalDate {
    val last = lastDayOfMonth()
    return if (day >= last.day) last else LocalDate(year, month, day)
}
