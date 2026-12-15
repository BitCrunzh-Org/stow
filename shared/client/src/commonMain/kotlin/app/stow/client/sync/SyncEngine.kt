package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.store.LocalStore
import app.stow.client.store.kind
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** At most this many actions go in one `POST /api/actions` (AC-14). */
const val MAX_ACTIONS_PER_REQUEST = 500

/** The wait before the first resend after a failed send (AC-14); it doubles with each failure. */
val FIRST_BACKOFF = 2.seconds

/** The longest wait between resends (AC-14). */
val MAX_BACKOFF = 5.minutes

/** How [SyncEngine.sendDue] ended. */
enum class SendOutcome {
    /** Every due action was sent and answered; what is left waits for its time. */
    NOTHING_DUE,

    /** The server answered 401: sending stopped and the queue is kept (AC-9). */
    UNAUTHORIZED,
}

/**
 * Sync with the server (plan 003 "sync/SyncEngine.kt"). T-8 is the sending
 * half; pulling, triggers and the sync status follow in T-9.
 *
 * Sending (AC-14, AC-16): the due actions go to `POST /api/actions` in queue
 * order, at most [MAX_ACTIONS_PER_REQUEST] per request. Applied and rejected
 * actions leave the queue; each rejected one becomes one notice. A batch that
 * gets no answer, a timeout, a 5xx or a 4xx other than 401 and 413 stays
 * queued: the try is stored with each action, and the same actions are sent
 * again with the same ids after a backoff of [FIRST_BACKOFF], doubling up to
 * [MAX_BACKOFF], back to [FIRST_BACKOFF] after a batch goes through. A 413
 * splits the batch into halves sent one after the other at once. A 401 stops.
 * Nothing made after an action that is held back is sent before it.
 *
 * Edge cases follow the suggested defaults of spec question OQ-14 (issue #91):
 * a 413 on a single action and any other 4xx are retried with the backoff
 * (nothing dropped, no notice); an action the answer has no result for stays
 * queued and is retried the same way; results for ids not sent are ignored; a
 * rejected action without a task gives a notice with its kind and no task; a
 * notice names the task by its stored title, except for an added task, which
 * is named by the title it was added with.
 *
 * The engine reads the queue through [ActionQueue.due], which takes turns
 * with Undo, and holds no lock while it waits for the server. Nothing here
 * logs: task text never goes to logs (design §8).
 */
class SyncEngine(
    private val store: LocalStore,
    private val queue: ActionQueue,
    private val api: StowApi,
    private val clock: Clock,
) {
    private var backoff = FIRST_BACKOFF

    /** Sends every due action; returns when nothing is due any more, or at once on a 401. */
    suspend fun sendDue(): SendOutcome {
        while (true) {
            val due = queue.due()
            if (due.isEmpty()) return SendOutcome.NOTHING_DUE
            when (send(due.take(MAX_ACTIONS_PER_REQUEST).map { it.action })) {
                Round.SENT -> {
                    backoff = FIRST_BACKOFF
                }

                Round.UNAUTHORIZED -> {
                    return SendOutcome.UNAUTHORIZED
                }

                Round.HELD -> {
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                }
            }
        }
    }

    /** What happened to one batch: all answered, stopped by a 401, or (partly) held back for a resend. */
    private enum class Round { SENT, UNAUTHORIZED, HELD }

    private suspend fun send(actions: List<Action>): Round =
        when (val answer = api.sendActions(actions)) {
            is ApiResult.Ok -> record(actions, answer.value.results)
            ApiResult.Unauthorized -> Round.UNAUTHORIZED
            ApiResult.TooLarge -> if (actions.size > 1) sendHalves(actions) else holdBack(actions)
            is ApiResult.Rejected, ApiResult.NetworkError, ApiResult.ServerError -> holdBack(actions)
        }

    /** After a 413: the first half, then (only if it went through) the second, without waiting. */
    private suspend fun sendHalves(actions: List<Action>): Round {
        val firstSize = (actions.size + 1) / 2
        val first = send(actions.take(firstSize))
        return if (first == Round.SENT) send(actions.drop(firstSize)) else first
    }

    /** Stores a failed try with each action, with the next try after the current backoff. */
    private suspend fun holdBack(actions: List<Action>): Round {
        val nextTry = clock.now() + backoff
        actions.forEach { store.recordAttempt(it.clientActionId, nextTry) }
        return Round.HELD
    }

    /** Takes applied and rejected actions off the queue; holds back those the answer has no result for. */
    private suspend fun record(
        sent: List<Action>,
        results: List<ActionResult>,
    ): Round {
        val resultById = results.associateBy { it.clientActionId }
        val unanswered = mutableListOf<Action>()
        val titles = TitleLookup(store)
        sent.forEach { action ->
            when (val result = resultById[action.clientActionId]) {
                null -> {
                    unanswered += action
                }

                is ActionResult.Applied -> {
                    store.deletePending(action.clientActionId)
                }

                is ActionResult.Rejected -> {
                    val taskId = action.taskId()
                    store.addNotice(result.reason, action.kind, taskId, titles.titleFor(action, taskId))
                    store.deletePending(action.clientActionId)
                }
            }
        }
        return if (unanswered.isEmpty()) Round.SENT else holdBack(unanswered)
    }
}

/** Reads the stored task titles once, the first time a rejected action needs one. */
private class TitleLookup(
    private val store: LocalStore,
) {
    private var stored: Map<String, String>? = null

    suspend fun titleFor(
        action: Action,
        taskId: String?,
    ): String? =
        when {
            action is Action.AddTask -> action.task.title
            taskId == null -> null
            else -> storedTitles()[taskId]
        }

    private suspend fun storedTitles(): Map<String, String> {
        val titles = stored ?: store.serverCopy().tasks.associate { it.id to it.title }
        stored = titles
        return titles
    }
}

/** The task this action is about, or null for an action without a task. */
private fun Action.taskId(): String? =
    when (this) {
        is Action.AddTask -> task.id
        is Action.EditTask -> task.id
        is Action.DeleteTask -> taskId
        is Action.MarkDone -> taskId
        is Action.MarkSkipped -> taskId
        is Action.PostponeReminder -> taskId
        is Action.MoveByHand -> taskId
        is Action.Unanchor -> taskId
        is Action.ReplanExpired -> taskId
        is Action.PushRestOfToday, is Action.UndoMoves, is Action.UpdatePlanSettings -> null
    }
