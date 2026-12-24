package app.stow.ui.settings

import androidx.compose.runtime.saveable.Saver
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_page_account
import app.stow.ui.resources.settings_page_busy
import app.stow.ui.resources.settings_page_days
import app.stow.ui.resources.settings_page_follow_up
import app.stow.ui.resources.settings_page_helpers
import app.stow.ui.resources.settings_page_planning
import app.stow.ui.resources.settings_page_reminders
import app.stow.ui.resources.settings_page_views
import org.jetbrains.compose.resources.StringResource

/**
 * The pages of the settings (AC-41): the view settings; day limits and waking hours per weekday; busy time; the
 * planner settings, the times of day and the time zone; reminders and the follow-up level (spec 004 AC-3); the
 * helper (slice 005 AC-6); the account and Sign out.
 */
enum class SettingsPage { VIEWS, DAYS, BUSY, PLANNING, REMINDERS, FOLLOW_UP, HELPERS, ACCOUNT }

/** Keeps the chosen page over configuration changes. */
internal val pageSaver = Saver<SettingsPage, Int>(save = { it.ordinal }, restore = { SettingsPage.entries[it] })

/** The words on the page's tab. */
internal fun SettingsPage.label(): StringResource =
    when (this) {
        SettingsPage.VIEWS -> Res.string.settings_page_views
        SettingsPage.DAYS -> Res.string.settings_page_days
        SettingsPage.BUSY -> Res.string.settings_page_busy
        SettingsPage.PLANNING -> Res.string.settings_page_planning
        SettingsPage.REMINDERS -> Res.string.settings_page_reminders
        SettingsPage.FOLLOW_UP -> Res.string.settings_page_follow_up
        SettingsPage.HELPERS -> Res.string.settings_page_helpers
        SettingsPage.ACCOUNT -> Res.string.settings_page_account
    }
