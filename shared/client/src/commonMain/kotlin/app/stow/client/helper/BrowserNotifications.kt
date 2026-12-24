package app.stow.client.helper

import kotlinx.coroutines.flow.StateFlow

/** Whether the helper's browser lets the page show notifications. */
enum class NotificationPermission { NOT_ASKED, ALLOWED, BLOCKED, UNSUPPORTED }

/** The notifications of the browser the page is open in (slice 005 AC-37, AC-38). */
interface BrowserNotifications {
    val permission: StateFlow<NotificationPermission>

    /**
     * Makes the browser ask the helper; the answer comes in [permission]. Only for a press, and called in the press
     * itself, as some browsers refuse to ask later. So it does not suspend.
     */
    fun ask()

    /**
     * Shows [title] and nothing else, in place of an earlier one, if the browser allows it. A press on it brings the
     * page forward and calls [onOpen].
     */
    fun show(
        title: String,
        onOpen: () -> Unit,
    )
}
