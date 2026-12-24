package app.stow.ui.helper

import app.stow.client.helper.BrowserNotifications
import app.stow.client.helper.NotificationPermission
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/** The helper's browser, which already allows notifications unless told otherwise. */
internal class FakeNotifications(
    permission: NotificationPermission = NotificationPermission.ALLOWED,
) : BrowserNotifications {
    /** A notification on the screen; pressing it is [onOpen]. */
    class Shown(
        val title: String,
        val onOpen: () -> Unit,
    )

    override val permission = MutableStateFlow(permission)

    /** How many times the browser has asked the helper, who has not answered until the test sets [permission]. */
    var asked = 0
        private set

    /** What was given to be shown while the browser allowed it. */
    val shown = CopyOnWriteArrayList<Shown>()

    override fun ask() {
        asked++
    }

    override fun show(
        title: String,
        onOpen: () -> Unit,
    ) {
        if (permission.value == NotificationPermission.ALLOWED) shown += Shown(title, onOpen)
    }
}
