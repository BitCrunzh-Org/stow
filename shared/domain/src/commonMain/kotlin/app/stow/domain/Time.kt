package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** The current local date and time. Always passed in; the domain never reads the clock. */
data class Now(
    val date: LocalDate,
    val time: LocalTime,
)

/** A span of wall-clock time within one day: [start] included, [end] excluded. */
data class TimeRange(
    val start: LocalTime,
    val end: LocalTime,
) {
    operator fun contains(time: LocalTime): Boolean = time >= start && time < end

    /** Minutes from [time] to this span: 0 inside it, else to its start or its end, whichever is nearer. */
    fun minutesTo(time: LocalTime): Int {
        val at = time.toSecondOfDay() / SECONDS_PER_MINUTE
        val from = start.toSecondOfDay() / SECONDS_PER_MINUTE
        val until = end.toSecondOfDay() / SECONDS_PER_MINUTE
        return when {
            at < from -> from - at
            at >= until -> at - until
            else -> 0
        }
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
    }
}
