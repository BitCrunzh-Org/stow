package app.stow.client.views

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-11 view prefs (spec 003 AC-21, AC-35 logic, AC-49; Views "Navigation",
 * "Detail settings").
 *
 * Intended API (plan 003 "views/ViewPrefs.kt", names chosen here), package
 * `app.stow.client.views`, pure. Every function takes the synced
 * `ShownPlan.viewSettings`, which is null until the first sync, and then
 * uses the *Views* defaults:
 * - `object ViewPrefs {
 *     fun of(settings: ViewSettingsDto?): ViewSettingsDto
 *     fun visibleViews(settings: ViewSettingsDto?): List<AppViewDto>
 *     fun startView(settings: ViewSettingsDto?): AppViewDto
 *     fun showsBottomBar(settings: ViewSettingsDto?): Boolean
 *     fun change(settings: ViewSettingsDto?, edit: (ViewSettingsDto) -> ViewSettingsDto): Action.UpdateViewSettings }`
 *   `change` sends the whole edited settings with `clientActionId = ""`.
 *
 * shared/ui's `visibleViews`, `startView` and `showsBottomBar` (T-16) are
 * expected to delegate to these.
 */
class ViewPrefsTest {
    @Test
    fun `AC-35 uses the Views table defaults for Next when nothing is synced yet`() {
        val next = ViewPrefs.of(null).next

        assertEquals(
            NextDetailsDto(
                time = true,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                thenLine = false,
                doneCount = false,
                movedMark = false,
                taskNote = false,
            ),
            next,
        )
    }

    @Test
    fun `AC-35 uses the Views table defaults for Today when nothing is synced yet`() {
        val today = ViewPrefs.of(null).today

        assertEquals(
            TodayDetailsDto(
                time = true,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                doneCount = true,
                dayLoad = false,
                busyTime = true,
                movedMark = false,
                taskNote = false,
            ),
            today,
        )
    }

    @Test
    fun `AC-35 uses the Views table defaults for Week when nothing is synced yet`() {
        val week = ViewPrefs.of(null).week

        assertEquals(
            WeekDetailsDto(
                time = false,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                doneCount = false,
                dayLoad = true,
                tasksPerDay = true,
                busyTime = false,
                movedMark = false,
            ),
            week,
        )
    }

    @Test
    fun `AC-35 starts on Next with every view shown and the calendar on when nothing is synced yet`() {
        val settings = ViewPrefs.of(null)

        assertEquals(AppViewDto.NEXT, settings.startView)
        assertFalse(settings.todayHidden)
        assertFalse(settings.weekHidden)
        assertTrue(settings.calendarOn)
    }

    @Test
    fun `AC-35 reads the synced switches as they are`() {
        val synced = ViewSettingsDto(next = NextDetailsDto(energy = true), week = WeekDetailsDto(dayLoad = false))

        assertEquals(synced, ViewPrefs.of(synced))
    }

    @Test
    fun `AC-35 changes a switch by sending UpdateViewSettings with the whole settings`() {
        val action = ViewPrefs.change(null) { it.copy(next = it.next.copy(thenLine = true)) }

        assertEquals(Action.UpdateViewSettings("", ViewSettingsDto(next = NextDetailsDto(thenLine = true))), action)
    }

    @Test
    fun `AC-35 keeps the other synced switches when one is changed`() {
        val synced = ViewSettingsDto(startView = AppViewDto.WEEK, today = TodayDetailsDto(dayLoad = true))

        val action = ViewPrefs.change(synced) { it.copy(calendarOn = false) }

        assertEquals(synced.copy(calendarOn = false), action.settings)
    }

    @Test
    fun `AC-21 opens on Next by default`() {
        assertEquals(AppViewDto.NEXT, ViewPrefs.startView(null))
    }

    @Test
    fun `AC-21 opens on the start view the user picked`() {
        assertEquals(AppViewDto.WEEK, ViewPrefs.startView(ViewSettingsDto(startView = AppViewDto.WEEK)))
    }

    @Test
    fun `AC-21 opens on Next when the picked start view is hidden`() {
        val settings = ViewSettingsDto(startView = AppViewDto.TODAY, todayHidden = true)

        assertEquals(AppViewDto.NEXT, ViewPrefs.startView(settings))
    }

    @Test
    fun `AC-21 shows Next Today and Week in the bottom bar by default`() {
        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.TODAY, AppViewDto.WEEK), ViewPrefs.visibleViews(null))
        assertTrue(ViewPrefs.showsBottomBar(null))
    }

    @Test
    fun `AC-21 leaves a hidden Today out of the bottom bar`() {
        val settings = ViewSettingsDto(todayHidden = true)

        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.WEEK), ViewPrefs.visibleViews(settings))
        assertTrue(ViewPrefs.showsBottomBar(settings))
    }

    @Test
    fun `AC-21 leaves a hidden Week out of the bottom bar`() {
        val settings = ViewSettingsDto(weekHidden = true)

        assertEquals(listOf(AppViewDto.NEXT, AppViewDto.TODAY), ViewPrefs.visibleViews(settings))
    }

    @Test
    fun `AC-21 removes the bottom bar when only Next is left`() {
        val settings = ViewSettingsDto(todayHidden = true, weekHidden = true)

        assertEquals(listOf(AppViewDto.NEXT), ViewPrefs.visibleViews(settings))
        assertFalse(ViewPrefs.showsBottomBar(settings))
    }
}
