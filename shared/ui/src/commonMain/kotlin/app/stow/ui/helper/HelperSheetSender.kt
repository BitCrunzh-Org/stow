package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.helper.HandledRequest
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.Now
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_settings_changed_meanwhile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** What the page has now, for what the helper does to read each time it needs it. */
internal class PageNow(
    val shown: () -> HelperPlanState.Shown?,
    val now: () -> Now,
    val send: suspend (List<Action>) -> HelperSendResult,
    val pushPreview: suspend () -> HelperPreviewResult,
    val sendSettings: suspend (HelperSettingsChange) -> HelperSendResult,
    val sendHandled: suspend (HandledRequest) -> HelperSendResult,
)

/** Sends what the helper does in a sheet, once at a time, and holds the [problem] to say there. */
@Stable
internal class SheetSender(
    private val page: PageNow,
    private val scope: CoroutineScope,
) {
    var problem by mutableStateOf<StringResource?>(null)

    /** Goes up when a sheet opens or closes, so that an answer to an earlier one changes nothing in the next. */
    private var opening = 0

    /** The [opening] whose actions are on their way. */
    private var sendingIn: Int? = null

    /** A sheet opens or closes. */
    fun startOver() {
        opening++
        problem = null
    }

    /**
     * Sends [actions] unless some are on their way; returns whether it did. [onDone] when the server has taken them,
     * with whether they are done or wait for approval, and [onLate] when it has not and the sheet is closed by then.
     */
    fun send(
        actions: List<Action>,
        onLate: (StringResource) -> Unit = {},
        onDone: (HelperSendResult) -> Unit,
    ): Boolean = send({ page.send(actions) }, { it.words(actions) }, onLate, onDone)

    /** As [send] with actions, for any [request], with the [words] for why it was not done. */
    fun send(
        request: suspend () -> HelperSendResult,
        words: (HelperSendResult) -> StringResource,
        onLate: (StringResource) -> Unit,
        onDone: (HelperSendResult) -> Unit,
    ): Boolean {
        val mine = opening
        if (sendingIn == mine) return false
        sendingIn = mine
        problem = null
        scope.launch {
            val result = request()
            if (sendingIn == mine) sendingIn = null
            val isTaken = result == HelperSendResult.Done || result == HelperSendResult.Proposed
            when {
                opening != mine -> if (!isTaken) onLate(words(result))
                isTaken -> onDone(result)
                else -> problem = words(result)
            }
        }
        return true
    }
}

/** Why [actions] were not done. */
internal fun HelperSendResult.words(actions: List<Action>): StringResource = words(isAlone = actions.size == 1)

/** Why it was not done; [isAlone] when nothing else was sent with it. */
internal fun HelperSendResult.words(isAlone: Boolean): StringResource =
    when (this) {
        HelperSendResult.Done, HelperSendResult.Proposed, HelperSendResult.NoAnswer -> {
            Res.string.helper_send_no_answer
        }

        HelperSendResult.NoAccess -> {
            Res.string.helper_send_not_allowed
        }

        HelperSendResult.Outdated -> {
            Res.string.helper_settings_changed_meanwhile
        }

        is HelperSendResult.Refused -> {
            when (reason) {
                RejectReason.TASK_NOT_FOUND -> {
                    Res.string.helper_send_gone
                }

                // It says that nothing is changed, which is not known of the others sent with it.
                RejectReason.NOT_ALLOWED -> {
                    if (isAlone) Res.string.helper_send_not_allowed else Res.string.helper_send_refused
                }

                RejectReason.ANCHORED, RejectReason.TOO_LATE, RejectReason.NOT_APPLICABLE -> {
                    Res.string.helper_send_refused
                }
            }
        }
    }
