package app.stow.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * T-2 user settings. Expected values come from spec 001 AC-6, the *Tasks* spec
 * "Decided questions" and "Daily capacity and day load", and the owner's answers
 * to issues #1 (times of day) and #2 (30-minute slot grid).
 */
class SettingsTest {
    private val defaults = UserSettings.DEFAULT

    // ---------------------------------------------------------------- AC-6

    @Test
    fun `AC-6 the grace period is 30 minutes by default`() {
        assertEquals(30.minutes, defaults.gracePeriod)
    }

    @Test
    fun `AC-6 AC-11 missed tasks wait for the end of the day except those due today by default`() {
        assertEquals(MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY, defaults.missedTasks)
    }

    @Test
    fun `AC-6 waking hours are 08_00 to 22_00 on every weekday by default`() {
        for (day in DayOfWeek.entries) {
            val hours = defaults.wakingHours.on(day)
            assertEquals(LocalTime(8, 0), hours.start, "start on $day")
            assertEquals(LocalTime(22, 0), hours.end, "end on $day")
        }
    }

    @Test
    fun `AC-6 the look-ahead is 14 days by default`() {
        assertEquals(14, defaults.lookAheadDays)
    }

    @Test
    fun `AC-6 auto-move is on by default`() {
        assertTrue(defaults.autoMove)
    }

    @Test
    fun `AC-6 cancel near next repeat is on with 2 days by default`() {
        assertEquals(2, defaults.cancelNearNextRepeatDays)
    }

    @Test
    fun `AC-6 the user is asked after 3 moves by default`() {
        assertEquals(3, defaults.askAfterMoves)
    }

    @Test
    fun `AC-6 late marking reaches 7 days back by default`() {
        assertEquals(7, defaults.lateMarkingDays)
    }

    @Test
    fun `AC-6 the default times of day are morning 08-12 afternoon 12-17 evening 17-22`() {
        val times = defaults.timesOfDay

        assertEquals(TimeRange(LocalTime(8, 0), LocalTime(12, 0)), times.morning)
        assertEquals(TimeRange(LocalTime(12, 0), LocalTime(17, 0)), times.afternoon)
        assertEquals(TimeRange(LocalTime(17, 0), LocalTime(22, 0)), times.evening)
    }

    @Test
    fun `AC-6 a time of day includes its start and excludes its end`() {
        val morning = defaults.timesOfDay.morning

        assertTrue(LocalTime(8, 0) in morning, "08:00 is morning")
        assertTrue(LocalTime(11, 59) in morning, "11:59 is morning")
        assertFalse(LocalTime(12, 0) in morning, "12:00 is not morning")
        assertFalse(LocalTime(7, 59) in morning, "07:59 is not morning")
    }

    @Test
    fun `AC-6 each time on a boundary belongs to the part of the day that starts there`() {
        val times = defaults.timesOfDay

        assertEquals(PreferredTime.MORNING, times.at(LocalTime(8, 0)))
        assertEquals(PreferredTime.MORNING, times.at(LocalTime(11, 59)))
        assertEquals(PreferredTime.AFTERNOON, times.at(LocalTime(12, 0)))
        assertEquals(PreferredTime.AFTERNOON, times.at(LocalTime(16, 59)))
        assertEquals(PreferredTime.EVENING, times.at(LocalTime(17, 0)))
        assertEquals(PreferredTime.EVENING, times.at(LocalTime(21, 59)))
    }

    @Test
    fun `AC-6 a time outside the three times of day belongs to none of them`() {
        val times = defaults.timesOfDay

        assertNull(times.at(LocalTime(7, 59)))
        assertNull(times.at(LocalTime(22, 0)))
        assertNull(times.at(LocalTime(0, 0)))
    }

    @Test
    fun `AC-6 the user can adjust the times of day`() {
        val earlyBird =
            defaults.copy(
                timesOfDay =
                    TimesOfDay(
                        morning = TimeRange(LocalTime(6, 0), LocalTime(11, 0)),
                        afternoon = TimeRange(LocalTime(11, 0), LocalTime(16, 0)),
                        evening = TimeRange(LocalTime(16, 0), LocalTime(21, 0)),
                    ),
            )

        assertEquals(PreferredTime.MORNING, earlyBird.timesOfDay.at(LocalTime(6, 30)))
        assertEquals(PreferredTime.AFTERNOON, earlyBird.timesOfDay.at(LocalTime(11, 0)))
        assertEquals(PreferredTime.EVENING, earlyBird.timesOfDay.at(LocalTime(16, 0)))
        assertNull(earlyBird.timesOfDay.at(LocalTime(21, 0)))
        // The shared default is unchanged.
        assertEquals(PreferredTime.MORNING, UserSettings.DEFAULT.timesOfDay.at(LocalTime(11, 0)))
    }

    @Test
    fun `AC-6 the user can set waking hours per weekday`() {
        val lateWeekend =
            WakingHours(
                DayOfWeek.entries.associateWith { day ->
                    if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
                        TimeRange(LocalTime(10, 0), LocalTime(23, 0))
                    } else {
                        TimeRange(LocalTime(7, 0), LocalTime(22, 0))
                    }
                },
            )
        val settings = defaults.copy(wakingHours = lateWeekend)

        assertEquals(TimeRange(LocalTime(10, 0), LocalTime(23, 0)), settings.wakingHours.on(DayOfWeek.SATURDAY))
        assertEquals(TimeRange(LocalTime(7, 0), LocalTime(22, 0)), settings.wakingHours.on(DayOfWeek.TUESDAY))
        assertEquals(
            TimeRange(LocalTime(8, 0), LocalTime(22, 0)),
            UserSettings.DEFAULT.wakingHours.on(DayOfWeek.SATURDAY),
            "the shared default is unchanged",
        )
    }

    @Test
    fun `AC-6 the user can adjust the other settings`() {
        val adjusted =
            defaults.copy(
                gracePeriod = 45.minutes,
                missedTasks = MissedTasks.SAME_DAY,
                lookAheadDays = 21,
                autoMove = false,
                cancelNearNextRepeatDays = null,
                askAfterMoves = 5,
                lateMarkingDays = 3,
            )

        assertEquals(45.minutes, adjusted.gracePeriod)
        assertEquals(MissedTasks.SAME_DAY, adjusted.missedTasks)
        assertEquals(21, adjusted.lookAheadDays)
        assertFalse(adjusted.autoMove)
        assertNull(adjusted.cancelNearNextRepeatDays, "null means cancel near next repeat is off")
        assertEquals(5, adjusted.askAfterMoves)
        assertEquals(3, adjusted.lateMarkingDays)
    }

    // ---------------------------------------------------------------- AC-10 (constant only)

    @Test
    fun `AC-10 new fixed start times use a 30-minute slot grid`() {
        assertEquals(30, SLOT_GRID_MINUTES)
    }
}
