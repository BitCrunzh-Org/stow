package app.stow.planner

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

private const val WEEK_DAYS = 7
private const val MONTH_DAYS = 30

/** The period statistics are shown for (spec 005 AC-26). */
sealed interface StatsPeriod {
    /** Its first and last day, both included, when it is [today]. */
    fun days(today: LocalDate): ClosedRange<LocalDate>

    /** Today and the 6 days before it. */
    data object Last7Days : StatsPeriod {
        override fun days(today: LocalDate) = lastDays(WEEK_DAYS, today)
    }

    /** Today and the 29 days before it. */
    data object Last30Days : StatsPeriod {
        override fun days(today: LocalDate) = lastDays(MONTH_DAYS, today)
    }

    /** Has no days when [to] is before [from]. */
    data class Chosen(
        val from: LocalDate,
        val to: LocalDate,
    ) : StatsPeriod {
        override fun days(today: LocalDate): ClosedRange<LocalDate> = from..to
    }
}

private fun lastDays(
    count: Int,
    today: LocalDate,
): ClosedRange<LocalDate> = today.minus(count - 1, DateTimeUnit.DAY)..today
