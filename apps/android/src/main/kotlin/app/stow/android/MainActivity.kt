package app.stow.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.stow.android.reminders.PermissionPrompt
import app.stow.android.reminders.PrefsPermissionMarks
import app.stow.client.sync.SyncEngine
import app.stow.ui.StowApp
import app.stow.ui.handleOpenedUrl
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

/**
 * Hosts the shared Compose app and hands it the sign-in links the phone opens (plan 003 "App shells"; AC-2,
 * AC-7). While on screen it explains and asks for the reminder permissions once a reminder is due (spec 004
 * AC-10).
 *
 * A tapped reminder opens this activity with the occurrence id (or Today) as an extra (spec 004 AC-15).
 * TODO(spec 004 AC-15): route that extra into the shared UI (open the task sheet, or Today); `StowShell` and
 * `TaskSheetFlow` have no entry point for it yet, so for now the tap opens the app on its start view.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation) has handled its link already.
        if (savedInstanceState == null) openLink(intent)
        setContent { StowApp() }
        askReminderPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        intent.dataString?.let { handleOpenedUrl(it) }
    }

    private fun askReminderPermissions() {
        val prompt = PermissionPrompt(this, PrefsPermissionMarks(this))
        val engine = KoinPlatform.getKoin().get<SyncEngine>()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                engine.plan.filterNotNull().collect { prompt.check(it) }
            }
        }
    }
}
