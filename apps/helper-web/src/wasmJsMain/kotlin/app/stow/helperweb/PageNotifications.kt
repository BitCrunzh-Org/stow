@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.NotificationPermission
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.js.ExperimentalWasmJsInterop

/**
 * The browser's own notifications (spec 005 AC-37, AC-38). Make one for the page: it watches for as long as that is
 * open.
 */
internal class PageNotifications : BrowserNotifications {
    /** The browser has `Notification` and refused to make one, as Chrome on Android does. */
    private var refuses = false
    private val mutablePermission = MutableStateFlow(permissionNow())
    override val permission: StateFlow<NotificationPermission> = mutablePermission.asStateFlow()

    init {
        // The helper may have been in the browser's settings.
        watchVisibility(onShown = ::readAgain, onHidden = {})
    }

    override fun ask() {
        if (permissionNow() != NotificationPermission.UNSUPPORTED) askBrowser(::readAgain)
    }

    override fun show(
        title: String,
        onOpen: () -> Unit,
    ) {
        readAgain()
        if (permission.value != NotificationPermission.ALLOWED) return
        refuses = !showNotification(title, onOpen)
        readAgain()
    }

    private fun readAgain() {
        mutablePermission.value = permissionNow()
    }

    private fun permissionNow(): NotificationPermission =
        when (if (refuses) "" else browserPermission()) {
            "granted" -> NotificationPermission.ALLOWED
            "denied" -> NotificationPermission.BLOCKED
            "default" -> NotificationPermission.NOT_ASKED
            else -> NotificationPermission.UNSUPPORTED
        }
}

/** Empty in a browser without notifications. */
private fun browserPermission(): String = js("globalThis.Notification ? Notification.permission : ''")

@Suppress("UnusedParameter") // used in js("…")
private fun askBrowser(then: () -> Unit): Unit =
    js("{ Notification.requestPermission().then(() => then(), () => then()); }")

/**
 * Returns whether the browser made it. All have one tag, so a new one takes the place of the one before, without a
 * sound of its own. The browser gets the [title] and nothing else about what it is for.
 */
@Suppress("UnusedParameter") // used in js("…")
private fun showNotification(
    title: String,
    onOpen: () -> Unit,
): Boolean =
    js(
        """{
        try {
            const notification = new Notification(title, { tag: 'stow-alerts' });
            notification.onclick = () => {
                window.focus();
                notification.close();
                onOpen();
            };
            return true;
        } catch (e) {
            return false;
        }
    }""",
    )
