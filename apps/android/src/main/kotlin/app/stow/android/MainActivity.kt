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
import app.stow.android.reminders.ReminderIntents
import app.stow.android.reminders.ReminderTaps
import app.stow.android.sync.ForegroundSync
import app.stow.client.sync.SyncEngine
import app.stow.ui.StowApp
import app.stow.ui.handleOpenRequest
import app.stow.ui.handleOpenedUrl
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

/**
 * Hosts the shared Compose app and hands it the sign-in links the phone opens (plan 003 "App shells"; AC-2,
 * AC-7). While on screen it explains and asks for the reminder permissions once a reminder is due (spec 004
 * AC-10).
 *
 * A tapped reminder opens this activity with the occurrence id (or Today) as an extra; it goes to the shared
 * app, which opens that task's sheet or Today (spec 004 AC-15). The activity is `singleTask`, so a tap while
 * the app runs arrives in [onNewIntent].
 *
 * Coming to the foreground and getting the network back sync at once ([ForegroundSync], spec 004 AC-21).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation) has handled its link or tap already.
        if (savedInstanceState == null) {
            openTap(intent)
            openLink(intent)
        }
        setContent { StowApp() }
        askReminderPermissions()
        lifecycle.addObserver(ForegroundSync(this, KoinPlatform.getKoin().get<SyncEngine>()))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openTap(intent)
        openLink(intent)
    }

    private fun openTap(intent: Intent?) {
        // Reopened from the recent apps, the old tap is not a new one.
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val request =
            ReminderTaps.requestOf(
                intent.getStringExtra(ReminderIntents.EXTRA_OCCURRENCE),
                intent.getBooleanExtra(ReminderIntents.EXTRA_TODAY, false),
                intent.getBooleanExtra(ReminderIntents.EXTRA_WEEK, false),
            )
        request?.let { handleOpenRequest(it) }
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
