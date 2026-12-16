package app.stow.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.stow.ui.StowApp
import app.stow.ui.handleOpenedUrl

/** Hosts the shared Compose app and hands it the sign-in links the phone opens (plan 003 "App shells"; AC-2, AC-7). */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation) has handled its link already.
        if (savedInstanceState == null) openLink(intent)
        setContent { StowApp() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        intent.dataString?.let { handleOpenedUrl(it) }
    }
}
