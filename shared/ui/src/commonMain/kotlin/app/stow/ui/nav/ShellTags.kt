package app.stow.ui.nav

import app.stow.api.AppViewDto

/** Test tags of the navigation shell; never shown to the user. */
object ShellTags {
    const val BOTTOM_BAR = "bottom-bar"
    const val ADD_BUTTON = "add-button"
    const val SETTINGS_BUTTON = "settings-button"
    const val SYNC_LINE = "sync-line"
    const val NOTICE = "notice"
    const val NOTICE_DISMISS = "notice-dismiss"

    /** The bottom bar item for [view]. */
    fun tab(view: AppViewDto): String = "tab-${view.name.lowercase()}"
}
