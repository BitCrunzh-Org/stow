package app.stow.ui.today

import app.stow.client.sync.ShownPlan
import app.stow.client.views.PushFlow
import app.stow.client.views.PushScreen
import app.stow.client.views.PushUndo
import app.stow.domain.Now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The push screen and its Undo (AC-28, AC-29): whether the screen is [open]
 * (with no [preview] yet it is waiting), whether the push's Undo button
 * shows, and the last Undo's outcome as [message] until it has been shown.
 */
data class PushScreenState(
    val open: Boolean = false,
    val preview: PushScreen? = null,
    val undoOffered: Boolean = false,
    val message: PushUndo? = null,
)

/**
 * The push screen's state holder over [push] (plan 003 `today`; AC-28,
 * AC-29), for the shown [plan] at [now].
 *
 * - [open] shows the screen at once, then the preview [PushFlow.preview] gives.
 * - [confirm] queues the push and closes the screen; Undo is offered for
 *   the rest of the day, unless the preview confirmed moved nothing.
 * - [undo] says its outcome in [PushScreenState.message]; the Undo button
 *   goes after it brought the push back or it is too late, and stays after
 *   [PushUndo.TryAgain]. On another day [refresh] takes the button away.
 *
 * Meant for one screen on the main thread.
 */
class PushScreenFlow(
    private val push: PushFlow,
    private val plan: StateFlow<ShownPlan?>,
    private val now: () -> Now,
) {
    private val shown = MutableStateFlow(PushScreenState())

    val state: StateFlow<PushScreenState> = shown.asStateFlow()

    /** Shows the push screen at once, waiting, and then its preview. */
    suspend fun open() {
        val current = plan.value ?: return
        shown.update { it.copy(open = true, preview = null) }
        val preview = push.preview(current, now())
        shown.update { if (it.open) it.copy(preview = preview) else it }
    }

    /** Cancel: the screen closes and nothing is queued. */
    fun cancel() {
        shown.update { it.copy(open = false, preview = null) }
    }

    /** Confirm: queues the push for today and closes the screen. */
    suspend fun confirm() {
        val current = plan.value ?: return
        val moving =
            shown.value.preview
                ?.text
                ?.movingCount ?: 0
        push.confirm(current, now())
        shown.update { it.copy(open = false, preview = null, undoOffered = moving > 0, message = null) }
    }

    /** Undo of today's push; its outcome goes in the message. */
    suspend fun undo() {
        val current = plan.value ?: return
        val outcome = push.undo(current, now().date)
        val stays = outcome == PushUndo.TryAgain
        shown.update { it.copy(undoOffered = stays && it.undoOffered, message = outcome) }
    }

    /** Time has passed: on another day than the push's the Undo button goes. */
    fun refresh() {
        if (!push.canUndo(now().date)) shown.update { it.copy(undoOffered = false) }
    }

    /** The message has been shown and goes. */
    fun messageShown() {
        shown.update { it.copy(message = null) }
    }
}
