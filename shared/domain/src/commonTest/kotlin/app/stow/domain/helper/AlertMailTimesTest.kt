package app.stow.domain.helper

import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Spec 005 T-22, first part, AC-37: when the email about alerts that have not been mailed may go. Days are those of
 * `AlertFixtures`; the user is one hour ahead of UTC. The change to and from summer time is in
 * `AlertMailTimesZoneTest`.
 *
 * Contract assumed here (for the implementer), as the plan names the settings but not the rule. In
 * `app.stow.domain.helper`, pure:
 *
 *     data class AlertSettings(
 *         val email: Boolean = true,
 *         val browser: Boolean = true,
 *         val daily: Boolean = false,                  // one summary a day; false is each alert at once
 *         val quietStart: LocalTime = LocalTime(22, 0),
 *         val quietEnd: LocalTime = LocalTime(7, 0),
 *     )
 *     object AlertMailTimes {
 *         fun next(settings: AlertSettings, zone: TimeZone, waitingSince: Instant, now: Instant): Instant?
 *     }
 *
 * [AlertMailTimes.next] is the first moment, [now] or later, when one email may go about every alert that waits.
 * `waitingSince` is when the oldest of them was made, and `zone` is the user's (OQ-5 no. 4). It is null when email is
 * off. An email may go now when it gives `now` itself.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. Email and browser notifications are both on, and alerts come at once, until the helper says otherwise. The spec
 *    names a default for the quiet hours only.
 * 2. The first minute of the quiet hours is quiet and the last is not: from 22:00, until 07:00.
 * 3. The same start and end means no quiet hours. There is no switch for them in the spec, and a whole quiet day is
 *    what turning email off is for.
 * 4. The summary is the first 08:00 after the oldest alert. One made at 08:00 sharp comes the next day, so there are
 *    never two on one day by that.
 * 5. A summary that could not go at its time (the mail failed, or a pause) goes as soon as it may, outside quiet
 *    hours, and does not wait for the next 08:00.
 */
class AlertMailTimesTest {
    private val atOnce = AlertSettings()
    private val daily = AlertSettings(daily = true)

    private fun next(
        settings: AlertSettings,
        waitingSince: Instant,
        now: Instant = waitingSince,
    ): Instant? = AlertMailTimes.next(settings, USER_ZONE, waitingSince, now)

    private fun quiet(
        start: LocalTime,
        end: LocalTime,
        daily: Boolean = false,
    ) = AlertSettings(daily = daily, quietStart = start, quietEnd = end)

    @Test
    fun `AC-37 the defaults are both kinds on and each alert at once with quiet hours from 22 to 7`() {
        val expected =
            AlertSettings(
                email = true,
                browser = true,
                daily = false,
                quietStart = LocalTime(22, 0),
                quietEnd = LocalTime(7, 0),
            )

        assertEquals(expected, AlertSettings())
    }

    @Test
    fun `AC-37 at once is now outside quiet hours also for an alert that has waited`() {
        assertEquals(MONDAY.at(12), next(atOnce, MONDAY.at(12)))
        assertEquals(MONDAY.at(15, 20), next(atOnce, waitingSince = MONDAY.at(12), now = MONDAY.at(15, 20)))
    }

    @Test
    fun `AC-37 alerts in quiet hours over midnight wait until the morning they end`() {
        assertEquals(TUESDAY.at(7), next(atOnce, MONDAY.at(23, 30)))
        assertEquals(TUESDAY.at(7), next(atOnce, TUESDAY.at(3)))
    }

    @Test
    fun `AC-37 quiet hours begin on their first minute and are over on their last`() {
        assertEquals(MONDAY.at(21, 59), next(atOnce, MONDAY.at(21, 59)))
        assertEquals(TUESDAY.at(7), next(atOnce, MONDAY.at(22)))
        assertEquals(TUESDAY.at(7), next(atOnce, TUESDAY.at(6, 59)))
        assertEquals(TUESDAY.at(7), next(atOnce, TUESDAY.at(7)))
    }

    @Test
    fun `AC-37 an alert from before the quiet hours waits too when its email did not go in time`() {
        assertEquals(TUESDAY.at(7), next(atOnce, waitingSince = MONDAY.at(21, 58), now = MONDAY.at(22, 3)))
    }

    @Test
    fun `AC-37 alerts made through the night share the one moment when the quiet hours end`() {
        val asked = listOf(MONDAY.at(22, 30), TUESDAY.at(1), TUESDAY.at(6))

        assertEquals(setOf<Instant?>(TUESDAY.at(7)), asked.map { next(atOnce, MONDAY.at(22, 30), it) }.toSet())
    }

    @Test
    fun `AC-37 quiet hours within one day end the same day`() {
        val afternoon = quiet(LocalTime(12, 0), LocalTime(14, 30))

        assertEquals(MONDAY.at(11, 59), next(afternoon, MONDAY.at(11, 59)))
        assertEquals(MONDAY.at(14, 30), next(afternoon, MONDAY.at(12)))
        assertEquals(MONDAY.at(23), next(afternoon, MONDAY.at(23)))
    }

    @Test
    fun `AC-37 the same start and end is no quiet hours`() {
        val none = quiet(LocalTime(22, 0), LocalTime(22, 0))

        listOf(MONDAY.at(3), MONDAY.at(22), MONDAY.at(23)).forEach { assertEquals(it, next(none, it)) }
    }

    @Test
    fun `AC-37 the summary of the day comes at 8 for all alerts since the last one`() {
        assertEquals(MONDAY.at(8), next(daily, MONDAY.at(7, 30)))
        assertEquals(TUESDAY.at(8), next(daily, MONDAY.at(10)))
        assertEquals(TUESDAY.at(8), next(daily, waitingSince = MONDAY.at(10), now = MONDAY.at(21)))
        assertEquals(TUESDAY.at(8), next(daily, waitingSince = MONDAY.at(10), now = TUESDAY.at(7, 30)))
        assertEquals(TUESDAY.at(8), next(daily, waitingSince = MONDAY.at(10), now = TUESDAY.at(8)))
    }

    @Test
    fun `AC-37 an alert made at 8 sharp is in the summary of the next day`() {
        assertEquals(TUESDAY.at(8), next(daily, MONDAY.at(8)))
    }

    @Test
    fun `AC-37 a summary at 8 in quiet hours waits until they end`() {
        val lateMorning = quiet(LocalTime(22, 0), LocalTime(9, 30), daily = true)
        val untilEight = quiet(LocalTime(22, 0), LocalTime(8, 0), daily = true)

        assertEquals(TUESDAY.at(9, 30), next(lateMorning, MONDAY.at(10)))
        assertEquals(TUESDAY.at(9, 30), next(lateMorning, waitingSince = MONDAY.at(10), now = TUESDAY.at(8, 30)))
        assertEquals(TUESDAY.at(8), next(untilEight, MONDAY.at(10)))
    }

    @Test
    fun `AC-37 a summary that did not go at its time goes as soon as it may`() {
        assertEquals(TUESDAY.at(8, 20), next(daily, waitingSince = MONDAY.at(10), now = TUESDAY.at(8, 20)))
        assertEquals(WEDNESDAY.at(7), next(daily, waitingSince = MONDAY.at(10), now = TUESDAY.at(22, 30)))
    }

    @Test
    fun `AC-37 with email off there is no next email and the browser setting makes no difference`() {
        listOf(atOnce, daily).forEach { settings ->
            assertNull(next(settings.copy(email = false), MONDAY.at(12)))
            assertNull(next(settings.copy(email = false, browser = false), MONDAY.at(12)))
            assertEquals(next(settings, MONDAY.at(12)), next(settings.copy(browser = false), MONDAY.at(12)))
        }
    }

    /** Whoever asks again at the moment it gave gets that moment, so an email is not put off for ever. */
    @Test
    fun `AC-37 the moment is never in the past or in quiet hours and stays when asked again`() {
        val nights = listOf(LocalTime(22, 0) to LocalTime(7, 0), LocalTime(23, 30) to LocalTime(10, 15))
        val days = listOf(LocalTime(0, 0) to LocalTime(6, 0), LocalTime(7, 45) to LocalTime(8, 10))
        val none = listOf(LocalTime(8, 0) to LocalTime(8, 0))
        val hours = nights + days + none
        val all = hours.map { quiet(it.first, it.second) } + hours.map { quiet(it.first, it.second, daily = true) }
        for (settings in all) {
            for (quarter in 0 until QUARTERS_IN_TWO_DAYS) {
                val now = MONDAY.at(0) + (quarter * QUARTER).minutes
                val moment = checkNotNull(next(settings, MONDAY.at(0), now))

                assertTrue(moment >= now, "$settings at $now gives $moment")
                assertTrue(!settings.areQuietAt(moment), "$settings at $now gives $moment")
                assertEquals(moment, next(settings, MONDAY.at(0), moment))
            }
        }
    }

    private fun AlertSettings.areQuietAt(moment: Instant): Boolean {
        val time = moment.toLocalDateTime(USER_ZONE).time
        val begun = time >= quietStart
        val over = time >= quietEnd
        return if (quietStart <= quietEnd) begun && !over else begun || !over
    }

    private companion object {
        const val QUARTER = 15
        const val QUARTERS_IN_TWO_DAYS = 192
    }
}
