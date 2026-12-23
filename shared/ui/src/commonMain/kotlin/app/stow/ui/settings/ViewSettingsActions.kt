package app.stow.ui.settings

import app.stow.api.AppViewDto

/** What the view settings report; [ViewSettingsFlow] does the work. */
interface ViewSettingsActions {
    fun startView(view: AppViewDto)

    fun shown(
        view: AppViewDto,
        shown: Boolean,
    )

    fun calendar(on: Boolean)

    /** "Vis fremskridt for delopgaver", app-wide (spec 006 AC-12). */
    fun subtaskProgress(on: Boolean)

    /** Which view's detail switches and preview to show; nothing is saved. */
    fun detailsOf(view: AppViewDto)

    fun detail(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    )
}
