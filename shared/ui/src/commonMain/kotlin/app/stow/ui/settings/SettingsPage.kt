package app.stow.ui.settings

import androidx.compose.runtime.saveable.Saver
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_page_busy
import app.stow.ui.resources.settings_page_days
import app.stow.ui.resources.settings_page_planning
import app.stow.ui.resources.settings_page_views
import org.jetbrains.compose.resources.StringResource

/**
 * The pages of the settings (AC-41): the view settings; day limits and waking hours per weekday; busy time; the
 * planner settings, the times of day and the time zone. T-28 part 2 adds the account.
 */
enum class SettingsPage { VIEWS, DAYS, BUSY, PLANNING }

/** Keeps the chosen page over configuration changes. */
internal val pageSaver = Saver<SettingsPage, Int>(save = { it.ordinal }, restore = { SettingsPage.entries[it] })

/** The words on the page's tab. */
internal fun SettingsPage.label(): StringResource =
    when (this) {
        SettingsPage.VIEWS -> Res.string.settings_page_views
        SettingsPage.DAYS -> Res.string.settings_page_days
        SettingsPage.BUSY -> Res.string.settings_page_busy
        SettingsPage.PLANNING -> Res.string.settings_page_planning
    }
