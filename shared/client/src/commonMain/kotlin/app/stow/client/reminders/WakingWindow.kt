package app.stow.client.reminders

import app.stow.domain.WakingHours
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * Keeps notifications inside waking hours (spec 004 AC-5; *Views* "Waking
 * hours"): pure, time passed in. The waking hours are those of the weekday of
 * the date the notification belongs to, start included and end excluded.
 */
internal class WakingWindow(
    private val hours: WakingHours,
    private val zone: TimeZone,
) {
    /** True if [time] on [date] is outside that day's waking hours, so the user placed it there. */
    fun isOutside(
        date: LocalDate,
        time: LocalTime,
    ): Boolean = time !in hours.on(date.dayOfWeek)

    /**
     * [notification] for [date] moved to the start of waking hours if it is
     * before them, null if it is at or after their end (no waking hours are
     * left that day), else unchanged. The id, kind and actions stay the same.
     */
    fun fit(
        notification: PlannedNotification,
        date: LocalDate,
    ): PlannedNotification? {
        val range = hours.on(date.dayOfWeek)
        val start = LocalDateTime(date, range.start).toInstant(zone)
        val end = LocalDateTime(date, range.end).toInstant(zone)
        return when {
            notification.at >= end -> null
            notification.at < start -> notification.copy(at = start)
            else -> notification
        }
    }
}
