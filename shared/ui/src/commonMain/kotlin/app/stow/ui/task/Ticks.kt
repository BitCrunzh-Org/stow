// The ticks on the task cards that can be taken back (slice 003 AC-39a), shared by Today and Week.
@file:Suppress("ktlint:standard:filename")

package app.stow.ui.task

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import app.stow.api.Action
import app.stow.client.views.NextTask
import app.stow.client.views.TodayRow
import app.stow.ui.next.UNDO_HOLD
import app.stow.ui.next.UndoOffer
import kotlinx.coroutines.delay

/**
 * Calls [onGone] for each of [ticked] when it has been there for [UNDO_HOLD], each by its own time. It belongs to the
 * whole screen, not to the card, so that the time goes on while the card is not shown.
 */
@Composable
internal fun TickTimes(
    ticked: Map<String, UndoOffer>,
    onGone: (UndoOffer) -> Unit,
) {
    val gone by rememberUpdatedState(onGone)
    ticked.values.forEach { offer ->
        key(offer) {
            LaunchedEffect(Unit) {
                delay(UNDO_HOLD)
                gone(offer)
            }
        }
    }
}

/**
 * Takes back that [row] is done. The mark [offer] is taken out of the queue; when it cannot be any more, and without
 * one, `UnmarkDone` is sent. Without one nothing is sent unless the plan has a mark that [canUntick].
 */
internal suspend fun takeTickBack(
    row: TodayRow,
    offer: UndoOffer?,
    canUntick: Boolean,
    enqueue: suspend (Action) -> Action,
    cancel: suspend (String) -> Boolean,
) {
    val isCancelled = offer != null && cancel(offer.clientActionId)
    if (!isCancelled && (offer != null || canUntick)) enqueue(NextTask.undone(row))
}

/** These ticks but the one of [offer]. */
internal fun Map<String, UndoOffer>.without(offer: UndoOffer): Map<String, UndoOffer> = filterValues { it != offer }
