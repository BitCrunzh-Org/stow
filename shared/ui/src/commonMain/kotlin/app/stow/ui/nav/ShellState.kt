package app.stow.ui.nav

import app.stow.api.ViewSettingsDto
import app.stow.client.store.Notice
import app.stow.client.sync.SyncStatus
import kotlinx.datetime.TimeZone

/**
 * What the shell shows around the views: the synced view settings (AC-21),
 * the sync status (AC-17), the notices waiting to be dismissed (AC-16), and
 * the plan settings' zone the sync line's time is in (AC-19).
 */
data class ShellState(
    val settings: ViewSettingsDto,
    val syncStatus: SyncStatus,
    val notices: List<Notice>,
    val zone: TimeZone,
)
