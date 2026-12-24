package app.stow.domain.helper

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Spec 005 T-22, AC-37 and OQ-5 no. 4: quiet hours and the summary follow the clock on the user's wall, also when it
 * changes to and from summer time. On the JVM only, as Wasm has no named time zones; the contract is on
 * `AlertMailTimesTest`, and that of what the browser may tell (T-23) on `BrowserAlertTimesTest`.
 */
class AlertMailTimesZoneTest {
    private val copenhagen = TimeZone.of("Europe/Copenhagen")
    private val atOnce = AlertSettings()
    private val daily = AlertSettings(daily = true)

    private fun next(
        settings: AlertSettings,
        waitingSince: String,
        zone: TimeZone = copenhagen,
    ): Instant? {
        val since = Instant.parse(waitingSince)
        return AlertMailTimes.next(settings, zone, since, since)
    }

    /** The clock goes from 02:00 to 03:00 on Sunday 28 March 2027. */
    @Test
    fun `AC-37 on the night summer time begins the email comes at the same time on the wall`() {
        assertEquals(Instant.parse("2027-03-28T05:00:00Z"), next(atOnce, "2027-03-27T22:30:00Z"))
        assertEquals(Instant.parse("2027-03-28T06:00:00Z"), next(daily, "2027-03-27T11:00:00Z"))
    }

    /** The clock goes from 03:00 to 02:00 on Sunday 25 October 2026. */
    @Test
    fun `AC-37 on the night summer time ends the email comes at the same time on the wall`() {
        assertEquals(Instant.parse("2026-10-25T06:00:00Z"), next(atOnce, "2026-10-24T21:30:00Z"))
        assertEquals(Instant.parse("2026-10-25T07:00:00Z"), next(daily, "2026-10-24T10:00:00Z"))
    }

    @Test
    fun `AC-37 the same moment is day for a user in Copenhagen and night for one in New York`() {
        val newYork = TimeZone.of("America/New_York")
        val moment = "2026-12-15T08:00:00Z"

        assertEquals(Instant.parse(moment), next(atOnce, moment))
        assertEquals(Instant.parse("2026-12-15T12:00:00Z"), next(atOnce, moment, newYork))
        assertEquals(Instant.parse("2026-12-15T13:00:00Z"), next(daily, moment, newYork))
    }

    @Test
    fun `AC-37 the browser tells from the same time on the wall as the email also when summer time begins or ends`() {
        mapOf(
            "2027-03-27T11:00:00Z" to listOf("2027-03-28T05:00:00Z", "2027-03-28T06:00:00Z"),
            "2026-10-24T10:00:00Z" to listOf("2026-10-25T06:00:00Z", "2026-10-25T07:00:00Z"),
        ).forEach { (madeAt, from) ->
            listOf(atOnce, daily).zip(from.map(Instant::parse)).forEach { (settings, first) ->
                val mayTell = { now: Instant ->
                    BrowserAlertTimes.mayTell(settings, copenhagen, Instant.parse(madeAt), now)
                }
                assertFalse(mayTell(first - 1.minutes), "$settings before $first")
                assertTrue(mayTell(first), "$settings at $first")
            }
        }
    }
}
