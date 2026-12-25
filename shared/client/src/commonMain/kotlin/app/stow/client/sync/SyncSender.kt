package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.store.LocalStore
import app.stow.client.store.PendingAction
import app.stow.client.store.kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

/**
 * The sending half of [SyncEngine] (AC-14, AC-16); see [SyncEngine] for the
 * rules. Callers make sure only one [sendDue] runs at a time.
 */
internal class SyncSender(
    private val store: LocalStore,
    private val queue: ActionQueue,
    private val api: StowApi,
    private val clock: Clock,
) {
    private var backoff = FIRST_BACKOFF

    /** Signals that the network came back; a running backoff wait ends at once. */
    private val networkBack = Channel<Unit>(Channel.CONFLATED)

    fun networkBack() {
        networkBack.trySend(Unit)
    }

    suspend fun sendDue(): SendOutcome {
        var retryNow = false
        while (true) {
            val batch = queue.claim(retryNow, MAX_ACTIONS_PER_REQUEST)
            if (batch.isEmpty()) return SendOutcome.NOTHING_DUE
            when (sendClaimed(batch)) {
                Round.SENT -> {
                    backoff = FIRST_BACKOFF
                    retryNow = false
                }

                Round.UNAUTHORIZED -> {
                    return SendOutcome.UNAUTHORIZED
                }

                Round.HELD -> {
                    retryNow = waitBackoff()
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                }
            }
        }
    }

    /**
     * Sends every due action once (a background run, spec 004 AC-21): an action that failed before is sent at
     * once, and the first batch held back ends the sending with [SendOutcome.HELD] instead of waiting out the
     * backoff.
     */
    suspend fun sendOnce(): SendOutcome {
        var round = Round.SENT
        var batch = queue.claim(retryNow = true, max = MAX_ACTIONS_PER_REQUEST)
        while (batch.isNotEmpty() && round == Round.SENT) {
            round = sendClaimed(batch)
            if (round == Round.SENT) {
                backoff = FIRST_BACKOFF
                batch = queue.claim(retryNow = true, max = MAX_ACTIONS_PER_REQUEST)
            }
        }
        if (round == Round.HELD) backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
        return when (round) {
            Round.SENT -> SendOutcome.NOTHING_DUE
            Round.UNAUTHORIZED -> SendOutcome.UNAUTHORIZED
            Round.HELD -> SendOutcome.HELD
        }
    }

    /**
     * Sends a claimed [batch] and then releases the claim. When the send is cancelled once the batch is on its
     * way, the server may have it (review note on PR 113; AC-14, AC-29): the actions not yet answered get a
     * recorded attempt before the claim ends, so [ActionQueue.takeBack] refuses them and they are sent again
     * later with the same ids.
     */
    private suspend fun sendClaimed(batch: List<PendingAction>): Round =
        try {
            send(batch.map { it.action })
        } catch (e: CancellationException) {
            withContext(NonCancellable) { holdBackStillQueued(batch) }
            throw e
        } finally {
            withContext(NonCancellable) { queue.release(batch) }
        }

    /** Records an attempt for the actions of [batch] that are still queued unanswered. */
    private suspend fun holdBackStillQueued(batch: List<PendingAction>) {
        val queued = store.pendingActions().map { it.action.clientActionId }.toSet()
        holdBack(batch.map { it.action }.filter { it.clientActionId in queued })
    }

    /**
     * Waits out the current backoff; returns true when the network came back
     * first. A signal from before this wait began does not count.
     */
    private suspend fun waitBackoff(): Boolean {
        networkBack.tryReceive()
        return withTimeoutOrNull(backoff) { networkBack.receive() } != null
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

    /**
     * Takes applied and rejected actions off the queue; holds back those the
     * answer has no result for. An applied action is kept as applied, shown
     * until the next stored pull ([LocalStore.markApplied]). A rejection is recorded with
     * [LocalStore.rejectPending], one transaction for the notice and the
     * removal (review note on PR 92).
     */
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

                // The server has taken a proposed action too. Only a helper gets that, never this app.
                is ActionResult.Applied, is ActionResult.Proposed -> {
                    store.markApplied(action.clientActionId)
                }

                is ActionResult.Rejected -> {
                    val taskId = action.taskId()
                    val title = titles.titleFor(action, taskId)
                    store.rejectPending(action.clientActionId, result.reason, action.kind, taskId, title)
                }
            }
        }
        return if (unanswered.isEmpty()) Round.SENT else holdBack(unanswered)
    }
}

/**
 * Reads the stored task titles once, the first time a rejected action needs one.
 * A rejected `EditOccurrence` is named by the stored series title, not by the
 * title it tried to set for that one time (spec 003 AC-48).
 */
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

        is Action.Unanchor -> taskId

        is Action.AnswerCheckIn -> taskId

        is Action.MarkDone,
        is Action.UnmarkDone,
        is Action.MarkSkipped,
        is Action.PostponeReminder,
        is Action.MoveByHand,
        is Action.ReplanExpired,
        is Action.PostponeToAnotherDay,
        is Action.EditOccurrence,
        is Action.MarkSubtask,
        -> occurrenceTaskId()

        is Action.PushRestOfToday,
        is Action.UndoMoves,
        is Action.UpdatePlanSettings,
        is Action.UpdateViewSettings,
        is Action.UpdateReminderSettings,
        -> null
    }

/** The task of an action that names one occurrence, or null for any other action. */
private fun Action.occurrenceTaskId(): String? =
    when (this) {
        is Action.MarkDone -> taskId
        is Action.UnmarkDone -> taskId
        is Action.MarkSkipped -> taskId
        is Action.PostponeReminder -> taskId
        is Action.MoveByHand -> taskId
        is Action.ReplanExpired -> taskId
        is Action.PostponeToAnotherDay -> taskId
        is Action.EditOccurrence -> taskId
        is Action.MarkSubtask -> taskId
        else -> null
    }
