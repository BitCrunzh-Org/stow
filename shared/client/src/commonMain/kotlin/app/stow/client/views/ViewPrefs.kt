package app.stow.client.views

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto

/**
 * View prefs (plan 003 "views/ViewPrefs.kt"; spec 003 AC-21, AC-35, AC-49):
 * pure. Every function takes the synced `ShownPlan.viewSettings`, which is
 * null until the first sync, and then uses the *Views* table defaults
 * (`ViewSettingsDto()`).
 */
object ViewPrefs {
    /** The settings to use: the synced ones, or the defaults. */
    fun of(settings: ViewSettingsDto?): ViewSettingsDto = settings ?: ViewSettingsDto()

    /** The views in the bottom bar, in bar order: Next always, then Today and Week unless hidden (AC-21). */
    fun visibleViews(settings: ViewSettingsDto?): List<AppViewDto> {
        val shown = of(settings)
        return buildList {
            add(AppViewDto.NEXT)
            if (!shown.todayHidden) add(AppViewDto.TODAY)
            if (!shown.weekHidden) add(AppViewDto.WEEK)
        }
    }

    /** The view the app opens on: the user's start view, or Next when that view is hidden (AC-21). */
    fun startView(settings: ViewSettingsDto?): AppViewDto {
        val picked = of(settings).startView
        return if (picked in visibleViews(settings)) picked else AppViewDto.NEXT
    }

    /** The bottom bar is gone when only Next is left (AC-21). */
    fun showsBottomBar(settings: ViewSettingsDto?): Boolean = visibleViews(settings).size > 1

    /** Whether Today and Week show the subtask progress bar: the app-wide switch, on by default (spec 006 AC-12). */
    fun showsSubtaskProgress(settings: ViewSettingsDto?): Boolean = of(settings).subtaskProgress

    /** Sends the whole settings after [edit] (AC-35, AC-49); the queue fills in the client action id. */
    fun change(
        settings: ViewSettingsDto?,
        edit: (ViewSettingsDto) -> ViewSettingsDto,
    ): Action.UpdateViewSettings = Action.UpdateViewSettings("", edit(of(settings)))
}
