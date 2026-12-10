package app.stow.domain

import kotlinx.datetime.LocalTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** New start times for fixed-time tasks fall on this grid (:00 or :30). Owner answer to issue #2. */
const val SLOT_GRID_MINUTES = 30

/** The user's morning, afternoon and evening. Owner answer to issue #1. */
data class TimesOfDay(
    val morning: TimeRange,
    val afternoon: TimeRange,
    val evening: TimeRange,
) {
    /** The part of the day [time] falls in, or null if it is in none of them. */
    fun at(time: LocalTime): PreferredTime? =
        when (time) {
            in morning -> PreferredTime.MORNING
            in afternoon -> PreferredTime.AFTERNOON
            in evening -> PreferredTime.EVENING
            else -> null
        }

    /**
     * The part of the day [time] falls in or, for a time outside all of them, the
     * nearest one (owner answer to issue #12: 07:30 is morning, 22:30 is evening).
     * On a tie the earlier part of the day is taken.
     */
    fun nearest(time: LocalTime): PreferredTime {
        val inside = at(time)
        return inside ?: parts().minBy { (_, range) -> range.minutesTo(time) }.first
    }

    /** The span of [preferred], or null for [PreferredTime.ANY]. */
    fun rangeOf(preferred: PreferredTime): TimeRange? = parts().firstOrNull { it.first == preferred }?.second

    private fun parts(): List<Pair<PreferredTime, TimeRange>> =
        listOf(
            PreferredTime.MORNING to morning,
            PreferredTime.AFTERNOON to afternoon,
            PreferredTime.EVENING to evening,
        )

    companion object {
        val DEFAULT =
            TimesOfDay(
                morning = TimeRange(LocalTime(8, 0), LocalTime(12, 0)),
                afternoon = TimeRange(LocalTime(12, 0), LocalTime(17, 0)),
                evening = TimeRange(LocalTime(17, 0), LocalTime(22, 0)),
            )
    }
}

/**
 * The user's planner settings (*Tasks*: Decided questions).
 *
 * [cancelNearNextRepeatDays] is null when cancel near next repeat is off.
 */
data class UserSettings(
    val gracePeriod: Duration,
    val wakingHours: WakingHours,
    val lookAheadDays: Int,
    val autoMove: Boolean,
    val cancelNearNextRepeatDays: Int?,
    val askAfterMoves: Int,
    val lateMarkingDays: Int,
    val timesOfDay: TimesOfDay,
) {
    companion object {
        val DEFAULT =
            UserSettings(
                gracePeriod = 60.minutes,
                wakingHours = WakingHours.everyDay(TimeRange(LocalTime(8, 0), LocalTime(22, 0))),
                lookAheadDays = 14,
                autoMove = true,
                cancelNearNextRepeatDays = 2,
                askAfterMoves = 3,
                lateMarkingDays = 7,
                timesOfDay = TimesOfDay.DEFAULT,
            )
    }
}
