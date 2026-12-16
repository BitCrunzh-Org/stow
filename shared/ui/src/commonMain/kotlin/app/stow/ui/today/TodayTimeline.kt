package app.stow.ui.today

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stow.client.views.BusyItem
import app.stow.client.views.TodayCalendar
import app.stow.client.views.TodayRow
import kotlinx.datetime.LocalTime

// Where things sit on the Today calendar's timeline (AC-26): minutes of the day as heights, and the empty slots.

/** The height of one hour on the timeline. */
private val HOUR_HEIGHT = 64.dp

internal const val MINUTES_PER_HOUR = 60
private const val SECONDS_PER_MINUTE = 60

/** The minute of the day of [time]. */
internal fun minuteOf(time: LocalTime): Int = time.toSecondOfDay() / SECONDS_PER_MINUTE

internal fun timeOf(minute: Int): LocalTime = LocalTime.fromSecondOfDay(minute * SECONDS_PER_MINUTE)

/** The minutes from [from] (inclusive) to [to] (exclusive) as a range; empty when [to] is not after [from]. */
internal class Span(
    val from: Int,
    val to: Int,
) {
    fun overlaps(other: Span): Boolean = from < other.to && other.from < to
}

/** Where things sit on the timeline of [calendar]: minutes from the first waking minute, as heights. */
internal class TimelineScale(
    calendar: TodayCalendar,
) {
    val start = minuteOf(calendar.wakingStart)
    val end = maxOf(start, minuteOf(calendar.wakingEnd))
    val height: Dp = heightOf(end - start)

    /** [span] cut to the waking hours, or null when none of it is awake. */
    fun visible(span: Span): Span? {
        val from = maxOf(span.from, start)
        val to = minOf(span.to, end)
        return if (from < to) Span(from, to) else null
    }

    fun topOf(minute: Int): Dp = heightOf(minute.coerceIn(start, end) - start)

    fun heightOf(minutes: Int): Dp = HOUR_HEIGHT * minutes / MINUTES_PER_HOUR
}

internal fun TodayRow.span(): Span? = time?.let { Span(minuteOf(it), minuteOf(it) + maxOf(durationMinutes, 1)) }

internal fun BusyItem.span(): Span = Span(minuteOf(start), minuteOf(end))

internal fun BusyItem.restSpan(): Span = Span(minuteOf(end), minuteOf(restUntil))

/**
 * The empty slots of [calendar]: whole hours from the first waking minute, each up to the next or the end of
 * the waking hours, that no fixed-time task and no busy block overlaps. Rest after busy time is shaded but
 * still offers slots, since a task may be put there by hand.
 */
internal fun emptySlots(
    calendar: TodayCalendar,
    scale: TimelineScale,
): List<Span> {
    val taken = calendar.fixed.mapNotNull { it.span() } + calendar.busy.map { it.span() }
    return (scale.start until scale.end step MINUTES_PER_HOUR)
        .map { Span(it, minOf(it + MINUTES_PER_HOUR, scale.end)) }
        .filter { slot -> taken.none { it.overlaps(slot) } }
}
