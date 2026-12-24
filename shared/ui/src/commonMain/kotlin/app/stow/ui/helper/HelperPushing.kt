package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.ui.newTaskId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** A push the helper can undo on its day. Unless [isSure], nobody knows whether it went through. */
internal data class PushMade(
    val push: Action.PushRestOfToday,
    val isSure: Boolean,
)

/**
 * The helper pushes the rest of the user's day (slice 005 AC-34): the sheet with what the server says will happen, the
 * push itself and its undo. Each push has its own id, by which it is undone, and has it again only when it is tried
 * again after no answer, so it is done once.
 */
@Stable
internal class HelperPushing(
    private val page: PageNow,
    private val scope: CoroutineScope,
    private val problems: PageProblems,
) {
    var isOpen by mutableStateOf(false)
        private set

    /** What the server says; null until it has answered. */
    var preview by mutableStateOf<HelperPreviewResult?>(null)
        private set
    var problem by mutableStateOf<StringResource?>(null)
        private set

    /** The last push that can be undone, if any, and why its undo did not go through. */
    var made by mutableStateOf<PushMade?>(null)
        private set
    var undoProblem by mutableStateOf<StringResource?>(null)
        private set

    /** The last push was undone, until that has been said. */
    var isUndone by mutableStateOf(false)
        private set

    private var unanswered: Action.PushRestOfToday? = null
    private var isPushing = false
    private var isUndoing = false
    private var opening = 0

    fun open() {
        val mine = ++opening
        isOpen = true
        preview = null
        problem = null
        isUndone = false
        scope.launch {
            val answer = page.pushPreview()
            if (opening == mine) preview = answer
        }
    }

    fun close() {
        isOpen = false
        // While it is on its way, its answer says what to offer.
        if (!isPushing) unanswered?.let(::offerUnsure)
    }

    fun confirm() {
        if (isPushing) return
        isPushing = true
        problem = null
        val today = page.now().date
        val push = unanswered?.takeIf { it.date == today } ?: Action.PushRestOfToday(newTaskId(), today)
        unanswered = push
        scope.launch {
            val result = page.send(listOf(push))
            isPushing = false
            take(push, result)
        }
    }

    private fun take(
        push: Action.PushRestOfToday,
        result: HelperSendResult,
    ) {
        if (result != HelperSendResult.NoAnswer) {
            unanswered = null
            if (made?.push == push) made = null
        }
        when {
            result == HelperSendResult.Done -> {
                made = PushMade(push, isSure = true)
                undoProblem = null
                isOpen = false
            }

            isOpen -> {
                problem = result.words(listOf(push))
            }

            result == HelperSendResult.NoAnswer -> {
                offerUnsure(push)
            }

            else -> {
                problems.add(PageProblem(title = null, result.words(listOf(push))))
            }
        }
    }

    private fun offerUnsure(push: Action.PushRestOfToday) {
        made = PushMade(push, isSure = false)
        undoProblem = null
    }

    fun undo() {
        val push = made?.push ?: return
        if (isUndoing || isPushing) return
        isUndoing = true
        undoProblem = null
        // With its old id the server would not push again after the undo.
        unanswered = null
        val actions = listOf(Action.UndoMoves("", pushActionId = push.clientActionId))
        scope.launch {
            val result = page.send(actions)
            isUndoing = false
            val isLast = made?.push == push
            if (result == HelperSendResult.NoAnswer && isLast) {
                undoProblem = result.words(actions)
                return@launch
            }
            if (isLast) made = null
            if (result == HelperSendResult.Done) {
                isUndone = true
            } else {
                problems.add(PageProblem(title = null, result.words(actions)))
            }
        }
    }

    fun undoneSaid() {
        isUndone = false
    }
}
