package app.stow.ui.nav

import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto

/** The views in the bottom bar, in bar order: Next always, then Today and Week unless hidden (AC-21). */
fun visibleViews(settings: ViewSettingsDto): List<AppViewDto> =
    buildList {
        add(AppViewDto.NEXT)
        if (!settings.todayHidden) add(AppViewDto.TODAY)
        if (!settings.weekHidden) add(AppViewDto.WEEK)
    }

/** The view the app opens on: the user's start view, or Next when that view is hidden (AC-21). */
fun startView(settings: ViewSettingsDto): AppViewDto {
    val picked = settings.startView
    return if (picked in visibleViews(settings)) picked else AppViewDto.NEXT
}

/** The bottom bar is gone when only Next is left (AC-21). */
fun showsBottomBar(settings: ViewSettingsDto): Boolean = visibleViews(settings).size > 1
