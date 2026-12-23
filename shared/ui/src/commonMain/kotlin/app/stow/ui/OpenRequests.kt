package app.stow.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a tapped reminder opens the app (spec 004 AC-15). Carries the occurrence id only, never task text. */
sealed interface OpenRequest {
    /** A reminder of one time of a task: Today with that task's sheet. */
    data class TaskSheet(
        val occurrenceId: String,
    ) : OpenRequest

    /** The daily bundle or a check-in question: Today. */
    data object Today : OpenRequest

    /** The morning note: Week. */
    data object Week : OpenRequest
}

/**
 * Taps on reminders (spec 004 AC-15), held until the main screen opens them. One per app (Koin `single`);
 * the latest tap wins.
 */
class OpenRequests {
    private val latest = MutableStateFlow<OpenRequest?>(null)

    /** The last tapped request not opened yet. */
    val pending: StateFlow<OpenRequest?> = latest.asStateFlow()

    /** Keeps [request] until it is opened. */
    fun open(request: OpenRequest) {
        latest.value = request
    }

    /** [request] has been opened; a newer tap made meanwhile stays. */
    fun taken(request: OpenRequest) {
        latest.compareAndSet(request, null)
    }
}
