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
}
