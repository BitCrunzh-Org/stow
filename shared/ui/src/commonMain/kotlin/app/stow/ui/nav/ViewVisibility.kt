package app.stow.ui.nav

import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.views.ViewPrefs

/** The views in the bottom bar, in bar order: Next always, then Today and Week unless hidden (AC-21). */
fun visibleViews(settings: ViewSettingsDto): List<AppViewDto> = ViewPrefs.visibleViews(settings)

/** The view the app opens on: the user's start view, or Next when that view is hidden (AC-21). */
fun startView(settings: ViewSettingsDto): AppViewDto = ViewPrefs.startView(settings)

/** The bottom bar is gone when only Next is left (AC-21). */
fun showsBottomBar(settings: ViewSettingsDto): Boolean = ViewPrefs.showsBottomBar(settings)
