package app.stow.domain.helper

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

private val QUIET_START = LocalTime.parse("22:00")
private val QUIET_END = LocalTime.parse("07:00")

/** The summary of the day comes at this time. */
private val SUMMARY = LocalTime.parse("08:00")

/**
 * How a helper wants their alerts (spec 005 AC-37). Quiet hours are on the
 * user's clock, from [quietStart] until [quietEnd], 22:00 to 07:00 unless they
 * choose others, over midnight when the end is the earlier one. The same start
 * and end is no quiet hours.
 */
data class AlertSettings(
    val email: Boolean = true,
    /** Browser notifications. */
    val browser: Boolean = true,
    /** One summary a day; false is each alert at once. */
    val daily: Boolean = false,
    val quietStart: LocalTime = QUIET_START,
    val quietEnd: LocalTime = QUIET_END,
)

/** When the email about a helper's alerts may go (spec 005 AC-37). */
object AlertMailTimes {
    /**
     * The first moment, [now] or later, when one email may go about every
     * alert that waits; null with email off. [waitingSince] is when the oldest
     * of them was made and [zone] is the user's. The email may go now when this
     * is [now] itself.
     *
     * A summary that is late goes as soon as it may, not the next day.
     */
    fun next(
        settings: AlertSettings,
        zone: TimeZone,
        waitingSince: Instant,
        now: Instant,
    ): Instant? = if (settings.email) AlertTimes.next(settings, zone, waitingSince, now) else null
}

/** When a browser notification may tell of a helper's alert (spec 005 AC-37). */
object BrowserAlertTimes {
    /**
     * Whether the browser may tell [now] of an alert made at [madeAt], where [zone] is the user's: just when an email
     * about that alert alone could go, but by the switch for the browser and not by the one for email.
     */
    fun mayTell(
        settings: AlertSettings,
        zone: TimeZone,
        madeAt: Instant,
        now: Instant,
    ): Boolean = settings.browser && AlertTimes.next(settings, zone, madeAt, now) == now
}

/** What the settings mean for email and browser alike, whether each is on or off. */
private object AlertTimes {
    /** The first moment, [now] or later, for the alerts that have waited since [waitingSince]. */
    fun next(
        settings: AlertSettings,
        zone: TimeZone,
        waitingSince: Instant,
        now: Instant,
    ): Instant {
        val from = if (settings.daily) maxOf(now, summaryAfter(waitingSince, zone)) else now
        return settings.afterQuietHours(from, zone)
    }

    private fun summaryAfter(
        moment: Instant,
        zone: TimeZone,
    ): Instant {
        val day = moment.toLocalDateTime(zone).date
        val sameDay = day.atTime(SUMMARY).toInstant(zone)
        return if (sameDay > moment) sameDay else day.plus(1, DateTimeUnit.DAY).atTime(SUMMARY).toInstant(zone)
    }

    /** [moment], or the end of the quiet hours it is in. */
    private fun AlertSettings.afterQuietHours(
        moment: Instant,
        zone: TimeZone,
    ): Instant {
        val (day, time) = moment.toLocalDateTime(zone).let { it.date to it.time }
        if (!isQuietAt(time)) return moment
        val endDay = if (time < quietEnd) day else day.plus(1, DateTimeUnit.DAY)
        val end = endDay.atTime(quietEnd).toInstant(zone)
        // In the hour that comes twice when summer time ends, that is the first of the two, which may have passed.
        return if (end > moment) end else moment + (quietEnd.toNanosecondOfDay() - time.toNanosecondOfDay()).nanoseconds
    }

    private fun AlertSettings.isQuietAt(time: LocalTime): Boolean =
        if (quietStart <= quietEnd) {
            time >= quietStart && time < quietEnd
        } else {
            time >= quietStart || time < quietEnd
        }
}
