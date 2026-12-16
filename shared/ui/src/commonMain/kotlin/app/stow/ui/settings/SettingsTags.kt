package app.stow.ui.settings

import app.stow.api.AppViewDto

/** Test tags of the settings; never shown to the user. */
object SettingsTags {
    const val TITLE = "settings-title"
    const val CLOSE = "settings-close"
    const val PREVIEW = "settings-preview"
    const val CALENDAR = "settings-calendar"

    /** The choice of [view] as the start view. */
    fun startView(view: AppViewDto): String = "settings-start-view-$view"

    /** The Show switch of [view]. */
    fun shown(view: AppViewDto): String = "settings-shown-$view"

    /** The choice of [view] as the view whose details are listed. */
    fun detailsOf(view: AppViewDto): String = "settings-details-of-$view"

    /** The switch of [detail] in [view]. */
    fun detail(
        view: AppViewDto,
        detail: ViewDetail,
    ): String = "settings-detail-$view-$detail"
}
