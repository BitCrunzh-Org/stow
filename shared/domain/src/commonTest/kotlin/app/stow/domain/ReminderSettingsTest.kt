package app.stow.domain

import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 004 T-2 reminder settings and follow-up level (spec 004 AC-3; plan
 * 004 "Domain and API"; *Views* "Reminders" and "Follow-up levels"; decided
 * questions 3 to 6; OQ-3 decided: one gentle-repeat setting for all tasks).
 *
 * Expected API (plan 004 names `ReminderSettings` and `FollowUpLevel`; the
 * sound enum's name is fixed here):
 *
 *     enum class ReminderSound { DEFAULT, VIBRATE, SILENT }
 *     enum class FollowUpLevel { NONE, LIGHT, DAILY }
 *     data class ReminderSettings(
 *         val bundleTime: LocalTime = LocalTime(10, 0),
 *         val gentleRepeats: Int = 1,              // 0..3, refused otherwise
 *         val showTitles: Boolean = true,
 *         val sound: ReminderSound = ReminderSound.DEFAULT,
 *         val anchoredThroughFocus: Boolean = false,
 *         val followUp: FollowUpLevel = FollowUpLevel.LIGHT,
 *         val openTaskReminders: Boolean = false,  // T-4a, AC-4a
 *     )
 *
 * Gentle repeats outside 0 to 3 are refused with [IllegalArgumentException],
 * as the other domain types refuse values (`Energy`, `DayLimit`).
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a; OQ-4 answered: one setting for all
 * tasks without a time): "remind me of tasks without a time" is one switch,
 * off by default.
 */
class ReminderSettingsTest {
    private val defaults = ReminderSettings()

    // ---------------------------------------------------------------- defaults

    @Test
    fun `AC-3 the daily bundle comes at ten in the morning by default`() {
        assertEquals(LocalTime(10, 0), defaults.bundleTime)
    }

    @Test
    fun `AC-3 there is one gentle repeat by default`() {
        assertEquals(1, defaults.gentleRepeats)
    }

    @Test
    fun `AC-3 titles are shown on the lock screen by default`() {
        assertTrue(defaults.showTitles)
    }

    @Test
    fun `AC-3 reminders use the default sound by default`() {
        assertEquals(ReminderSound.DEFAULT, defaults.sound)
    }

    @Test
    fun `AC-3 Anchored daily care does not break through Focus or Do Not Disturb by default`() {
        assertFalse(defaults.anchoredThroughFocus)
    }

    @Test
    fun `AC-3 the follow-up level is Light by default`() {
        assertEquals(FollowUpLevel.LIGHT, defaults.followUp)
    }

    @Test
    fun `AC-4a reminders for tasks without a time are off by default`() {
        assertFalse(defaults.openTaskReminders)
    }

    @Test
    fun `AC-4a reminders for tasks without a time can be turned on and off again`() {
        val on = defaults.copy(openTaskReminders = true)

        assertTrue(on.openTaskReminders)
        assertFalse(on.copy(openTaskReminders = false).openTaskReminders)
    }

    @Test
    fun `AC-4a turning on reminders for tasks without a time changes no other setting`() {
        val on = ReminderSettings(openTaskReminders = true)

        assertEquals(defaults, on.copy(openTaskReminders = false))
    }

    // ---------------------------------------------------------------- choices

    @Test
    fun `AC-3 the sound can be the default sound vibrate only or silent in that order`() {
        assertEquals(
            listOf(ReminderSound.DEFAULT, ReminderSound.VIBRATE, ReminderSound.SILENT),
            ReminderSound.entries.toList(),
        )
    }

    @Test
    fun `AC-3 the follow-up level can be None Light or Daily in that order`() {
        assertEquals(
            listOf(FollowUpLevel.NONE, FollowUpLevel.LIGHT, FollowUpLevel.DAILY),
            FollowUpLevel.entries.toList(),
        )
    }

    @Test
    fun `AC-3 every setting can be changed away from its default`() {
        val changed =
            ReminderSettings(
                bundleTime = LocalTime(8, 30),
                gentleRepeats = 3,
                showTitles = false,
                sound = ReminderSound.SILENT,
                anchoredThroughFocus = true,
                followUp = FollowUpLevel.DAILY,
                openTaskReminders = true,
            )

        assertEquals(LocalTime(8, 30), changed.bundleTime)
        assertEquals(3, changed.gentleRepeats)
        assertFalse(changed.showTitles)
        assertEquals(ReminderSound.SILENT, changed.sound)
        assertTrue(changed.anchoredThroughFocus)
        assertEquals(FollowUpLevel.DAILY, changed.followUp)
        assertTrue(changed.openTaskReminders)
    }

    // ---------------------------------------------------------------- gentle repeats 0 to 3

    @Test
    fun `AC-3 gentle repeats from 0 to 3 are accepted`() {
        (0..3).forEach { repeats ->
            assertEquals(repeats, ReminderSettings(gentleRepeats = repeats).gentleRepeats)
        }
    }

    @Test
    fun `AC-3 no gentle repeats at all is allowed`() {
        assertEquals(0, defaults.copy(gentleRepeats = 0).gentleRepeats)
    }

    @Test
    fun `AC-3 more than 3 gentle repeats are refused`() {
        assertFailsWith<IllegalArgumentException> { ReminderSettings(gentleRepeats = 4) }
        assertFailsWith<IllegalArgumentException> { ReminderSettings(gentleRepeats = 100) }
    }

    @Test
    fun `AC-3 a negative number of gentle repeats is refused`() {
        assertFailsWith<IllegalArgumentException> { ReminderSettings(gentleRepeats = -1) }
    }

    @Test
    fun `AC-3 changing the settings by copy is checked too`() {
        assertFailsWith<IllegalArgumentException> { defaults.copy(gentleRepeats = 4) }
    }
}
