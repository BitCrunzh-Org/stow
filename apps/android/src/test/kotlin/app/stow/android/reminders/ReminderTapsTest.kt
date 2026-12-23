package app.stow.android.reminders

import app.stow.ui.OpenRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Spec 004 T-13 (AC-15): a tapped reminder opens `MainActivity` with the occurrence id
 * (`ReminderIntents.EXTRA_OCCURRENCE`) or the Today flag (`ReminderIntents.EXTRA_TODAY`) as extras.
 * `MainActivity` reads the two extras and turns them into the shared app's `OpenRequest`; that turn is plain
 * Kotlin, so it is tested here without Android.
 *
 * API (names chosen by these tests): in `app.stow.android.reminders`,
 * `object ReminderTaps { fun requestOf(occurrenceId: String?, today: Boolean): OpenRequest? }`, plain Kotlin
 * (no `android.*`). The occurrence id wins over the Today flag; a blank id counts as none; neither gives null,
 * so starting the app from the launcher opens nothing special.
 *
 * T-13a (OQ-5, issue 180): the morning note's tap carries a Week flag (`ReminderIntents.EXTRA_WEEK`), so
 * `requestOf` gains `week: Boolean = false` as its third parameter and gives `OpenRequest.Week` for it. A
 * question's tap carries the Today flag. The occurrence id still wins over both flags.
 */
class ReminderTapsTest {
    @Test
    fun `AC-15 a tapped reminder with an occurrence id asks for that task's sheet`() {
        assertEquals(OpenRequest.TaskSheet("occ-laundry"), ReminderTaps.requestOf("occ-laundry", today = false))
    }

    @Test
    fun `AC-15 a tapped daily bundle asks for Today`() {
        assertEquals(OpenRequest.Today, ReminderTaps.requestOf(null, today = true))
    }

    @Test
    fun `AC-15 an occurrence id wins over the Today flag`() {
        assertEquals(OpenRequest.TaskSheet("occ-laundry"), ReminderTaps.requestOf("occ-laundry", today = true))
    }

    @Test
    fun `AC-15 an app start without reminder extras asks for nothing`() {
        assertNull(ReminderTaps.requestOf(null, today = false))
    }

    @Test
    fun `AC-15 a blank occurrence id counts as none`() {
        assertNull(ReminderTaps.requestOf(" ", today = false))
        assertEquals(OpenRequest.Today, ReminderTaps.requestOf("", today = true))
    }

    @Test
    fun `AC-15 a tapped morning note asks for Week`() {
        assertEquals(OpenRequest.Week, ReminderTaps.requestOf(null, today = false, week = true))
    }

    @Test
    fun `AC-15 a tapped question asks for Today`() {
        assertEquals(OpenRequest.Today, ReminderTaps.requestOf(null, today = true, week = false))
    }

    @Test
    fun `AC-15 an occurrence id wins over the Week flag`() {
        val request = ReminderTaps.requestOf("occ-laundry", today = false, week = true)

        assertEquals(OpenRequest.TaskSheet("occ-laundry"), request)
    }
}
