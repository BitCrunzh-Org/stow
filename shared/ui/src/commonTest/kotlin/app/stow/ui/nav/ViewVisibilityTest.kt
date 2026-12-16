package app.stow.ui.nav

import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-16 navigation shell logic (AC-21): which views the bottom bar holds, which
 * view the app opens on, and when the bottom bar is gone. Plain functions over
 * the synced `ViewSettingsDto` (plan 003 `nav`), so they run without Compose.
 *
 * API (plan 003 `shared/ui` `nav`; names chosen by these tests):
 * - `visibleViews(settings: ViewSettingsDto): List<AppViewDto>` in bar order
 * - `startView(settings: ViewSettingsDto): AppViewDto`
 * - `showsBottomBar(settings: ViewSettingsDto): Boolean`
 */
class ViewVisibilityTest {
    @Test
    fun `AC-21 the bottom bar holds Next then Today then Week by default`() {
        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.TODAY, AppViewDto.WEEK), visibleViews(ViewSettingsDto()))
    }

    @Test
    fun `AC-21 hiding Today leaves Next and Week`() {
        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.WEEK), visibleViews(ViewSettingsDto(todayHidden = true)))
    }

    @Test
    fun `AC-21 hiding Week leaves Next and Today`() {
        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.TODAY), visibleViews(ViewSettingsDto(weekHidden = true)))
    }

    @Test
    fun `AC-21 hiding both leaves only Next`() {
        assertEquals(listOf(AppViewDto.NEXT), visibleViews(ViewSettingsDto(todayHidden = true, weekHidden = true)))
    }

    @Test
    fun `AC-21 the app opens on Next by default`() {
        assertEquals(AppViewDto.NEXT, startView(ViewSettingsDto()))
    }

    @Test
    fun `AC-21 the app opens on the start view the user picked`() {
        assertEquals(AppViewDto.TODAY, startView(ViewSettingsDto(startView = AppViewDto.TODAY)))
        assertEquals(AppViewDto.WEEK, startView(ViewSettingsDto(startView = AppViewDto.WEEK)))
    }

    @Test
    fun `AC-21 a hidden start view falls back to Next`() {
        assertEquals(AppViewDto.NEXT, startView(ViewSettingsDto(startView = AppViewDto.WEEK, weekHidden = true)))
        assertEquals(AppViewDto.NEXT, startView(ViewSettingsDto(startView = AppViewDto.TODAY, todayHidden = true)))
    }

    @Test
    fun `AC-21 the bottom bar shows while more than one view is visible`() {
        assertTrue(showsBottomBar(ViewSettingsDto()))
        assertTrue(showsBottomBar(ViewSettingsDto(todayHidden = true)))
        assertTrue(showsBottomBar(ViewSettingsDto(weekHidden = true)))
    }

    @Test
    fun `AC-21 with only Next left the bottom bar is gone`() {
        assertFalse(showsBottomBar(ViewSettingsDto(todayHidden = true, weekHidden = true)))
    }
}
