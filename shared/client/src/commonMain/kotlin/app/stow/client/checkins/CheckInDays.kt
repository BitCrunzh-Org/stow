package app.stow.client.checkins

import app.stow.api.toUserSettings
import app.stow.client.sync.ShownPlan
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * The waking hours and late-marking days the check-ins use (spec 004 AC-16 …
 * AC-19): from the plan settings, or [UserSettings.DEFAULT] before any are
 * synced. Pure, time passed in.
 */
internal class CheckInDays(
    plan: ShownPlan,
    private val zone: TimeZone,
) {
    private val user = plan.settings?.toUserSettings() ?: UserSettings.DEFAULT

    /** How many days back a task can still be marked done late. */
    val lateMarkingDays: Int get() = user.lateMarkingDays

    /** The start of [date]'s waking hours (that weekday's) in [zone]. */
    fun wakingStart(date: LocalDate): Instant {
        val start = user.wakingHours.on(date.dayOfWeek).start
        return LocalDateTime(date, start).toInstant(zone)
    }

    /** The end of [date]'s waking hours (that weekday's) in [zone]. */
    fun wakingEnd(date: LocalDate): Instant {
        val end = user.wakingHours.on(date.dayOfWeek).end
        return LocalDateTime(date, end).toInstant(zone)
    }
}
