package app.stow.domain.helper

import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Spec 005 T-23, AC-37: whether the browser may tell of an alert now. Days are those of `AlertFixtures`; the user is
 * one hour ahead of UTC. The change to and from summer time is in `AlertMailTimesZoneTest`.
 *
 * Contract assumed here (for the implementer). In `app.stow.domain.helper`, pure, next to [AlertMailTimes]:
 *
 *     object BrowserAlertTimes {
 *         fun mayTell(settings: AlertSettings, zone: TimeZone, madeAt: Instant, now: Instant): Boolean
 *     }
 *
 * `madeAt` is when the alert was made, and `zone` is the user's (OQ-5 no. 4).
 *
 * Reading: the same settings mean the same for the browser as for the email, whose readings are on
 * `AlertMailTimesTest`. So the browser may tell when an email about that alert alone could go now, but by the browser
 * switch and not by the email one.
 */
class BrowserAlertTimesTest {
    private val atOnce = AlertSettings()
    private val daily = AlertSettings(daily = true)

    private fun mayTell(
        settings: AlertSettings,
        madeAt: Instant,
        now: Instant = madeAt,
    ): Boolean = BrowserAlertTimes.mayTell(settings, USER_ZONE, madeAt, now)

    @Test
    fun `AC-37 at once is told from the moment it is made and later`() {
        assertTrue(mayTell(atOnce, MONDAY.at(12)))
        assertTrue(mayTell(atOnce, madeAt = MONDAY.at(12), now = WEDNESDAY.at(15)))
    }

    @Test
    fun `AC-37 nothing is told in quiet hours and all of it when they end`() {
        listOf(MONDAY.at(12), MONDAY.at(23)).forEach { madeAt ->
            assertFalse(mayTell(atOnce, madeAt, now = MONDAY.at(23, 30)))
            assertFalse(mayTell(atOnce, madeAt, now = TUESDAY.at(6, 59)))
            assertTrue(mayTell(atOnce, madeAt, now = TUESDAY.at(7)))
        }
        assertTrue(mayTell(atOnce, MONDAY.at(21, 59)))
        assertFalse(mayTell(atOnce, MONDAY.at(22)))
    }

    @Test
    fun `AC-37 with one summary a day an alert is told from the next 8 o'clock`() {
        assertFalse(mayTell(daily, MONDAY.at(10)))
        assertFalse(mayTell(daily, madeAt = MONDAY.at(10), now = TUESDAY.at(7, 59)))
        assertTrue(mayTell(daily, madeAt = MONDAY.at(10), now = TUESDAY.at(8)))
        assertTrue(mayTell(daily, madeAt = MONDAY.at(10), now = TUESDAY.at(17)))
        assertFalse(mayTell(daily, madeAt = TUESDAY.at(8), now = TUESDAY.at(17)))
    }

    @Test
    fun `AC-37 a summary at 8 in quiet hours is told when they end`() {
        val lateMorning = daily.copy(quietEnd = LocalTime(9, 30))

        assertFalse(mayTell(lateMorning, madeAt = MONDAY.at(10), now = TUESDAY.at(9, 29)))
        assertTrue(mayTell(lateMorning, madeAt = MONDAY.at(10), now = TUESDAY.at(9, 30)))
    }

    @Test
    fun `AC-37 with the browser off nothing is told and email off makes no difference`() {
        listOf(atOnce, daily).forEach { settings ->
            assertFalse(mayTell(settings.copy(browser = false), madeAt = MONDAY.at(10), now = TUESDAY.at(12)))
            assertTrue(mayTell(settings.copy(email = false), madeAt = MONDAY.at(10), now = TUESDAY.at(12)))
        }
    }

    @Test
    fun `AC-37 the browser may tell exactly when an email could go`() {
        val night = LocalTime(22, 0) to LocalTime(7, 0)
        val longNight = LocalTime(23, 30) to LocalTime(10, 15)
        val day = LocalTime(7, 45) to LocalTime(8, 10)
        val none = LocalTime(8, 0) to LocalTime(8, 0)
        val all =
            listOf(night, longNight, day, none).flatMap { (start, end) ->
                listOf(false, true).map { AlertSettings(daily = it, quietStart = start, quietEnd = end) }
            }
        for (settings in all) {
            for (quarter in 0 until QUARTERS_IN_TWO_DAYS) {
                val now = MONDAY.at(10) + (quarter * QUARTER).minutes
                val mayMail = AlertMailTimes.next(settings, USER_ZONE, MONDAY.at(10), now) == now

                assertEquals(mayMail, mayTell(settings, MONDAY.at(10), now), "$settings at $now")
            }
        }
    }

    private companion object {
        const val QUARTER = 15
        const val QUARTERS_IN_TWO_DAYS = 192
    }
}
