package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.LocalStore
import app.stow.client.store.PendingAction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** How long Done, Skip and Delete wait in the queue so Undo can take them back (AC-39). */
val UNDO_HOLD = 5.seconds

/**
 * The persistent queue of unsent actions (plan 003 "sync/ActionQueue.kt").
 * Every change gets a new unique id and is stored before anything else sees
 * it (AC-13); actions are due in the order they were made (AC-14); Done,
 * Skip and Delete are held for [UNDO_HOLD] so Undo can cancel them (AC-39).
 * The hold is stored with the action, so it lasts across an app restart.
 *
 * [due], [claim], [cancel] and [takeBack] take turns (review note on PR 88):
 * Undo reads and then deletes, so without this the sync engine could read an
 * action Undo is taking back and send it. None holds the lock while talking
 * to the server.
 *
 * The sender [claim]s the batch it is about to send and [release]s it once
 * the answer is recorded; [takeBack] refuses a claimed action, since it may
 * have reached the server. The claim is a short in-memory mark, not the sync
 * lock, so a push can be taken back while the sender waits out a backoff
 * (AC-29) and never waits behind that wait: during a backoff nothing is
 * claimed, and every action that was tried has a recorded attempt.
 */
class ActionQueue(
    private val store: LocalStore,
    private val clock: Clock,
) {
    private val lock = Mutex()

    /** The ids of the batch the sender has on its way now; empty between batches. */
    private val inFlight = mutableSetOf<String>()

    /** Stores [action] under a fresh id (the caller's id is not used) and returns it as stored. */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun enqueue(action: Action): Action {
        val queued = action.withClientActionId(Uuid.random().toString())
        val now = clock.now()
        val notBefore = if (queued.isHeldForUndo()) now + UNDO_HOLD else now
        store.addPending(queued, notBefore, madeAt = now)
        return queued
    }

    /**
     * The actions that may be sent now, in order, stopping at the first one
     * that must still wait. With [retryNow] an action that already failed to
     * send is due at once, without waiting out its backoff (the network came
     * back). Such an action is past any Undo hold, so this never sends one
     * that Undo could still take back.
     */
    suspend fun due(retryNow: Boolean = false): List<PendingAction> =
        lock.withLock {
            val now = clock.now()
            store.pendingActions().takeWhile { it.notBefore <= now || (retryNow && it.attempts > 0) }
        }

    /**
     * The first [max] [due] actions, marked as on their way so [takeBack] and
     * [cancel] leave them alone until [release]. Callers send them and then
     * release them, also when the send fails.
     */
    suspend fun claim(
        retryNow: Boolean,
        max: Int,
    ): List<PendingAction> =
        lock.withLock {
            val now = clock.now()
            val batch =
                store
                    .pendingActions()
                    .takeWhile { it.notBefore <= now || (retryNow && it.attempts > 0) }
                    .take(max)
            inFlight += batch.map { it.action.clientActionId }
            batch
        }

    /** Ends the claim on [batch]; its sent actions now carry their result or a recorded attempt. */
    suspend fun release(batch: List<PendingAction>) {
        lock.withLock { inFlight -= batch.map { it.action.clientActionId }.toSet() }
    }

    /**
     * Takes back an unsent action at once, held or not (the push, AC-29), and
     * returns true. False for an unknown action, one already taken back, one
     * the server applied, one with a recorded send attempt, and one in the
     * batch on its way: the server may have those.
     */
    suspend fun takeBack(clientActionId: String): Boolean =
        lock.withLock {
            val pending = store.pendingActions().firstOrNull { it.action.clientActionId == clientActionId }
            val unsent = pending != null && pending.attempts == 0 && clientActionId !in inFlight
            if (unsent) store.deletePending(clientActionId)
            unsent
        }

    /**
     * Undo (AC-39): removes the action and returns true while its hold lasts.
     * Returns false for an unknown action, one already cancelled, one whose
     * hold has passed, or one that was not held. An action with a recorded
     * send attempt is never cancelled: held actions are only tried after
     * their hold, and a retry moves `notBefore` without starting a new hold.
     */
    suspend fun cancel(clientActionId: String): Boolean =
        lock.withLock {
            val now = clock.now()
            val pending = store.pendingActions().firstOrNull { it.action.clientActionId == clientActionId }
            val withinHold =
                pending != null && pending.attempts == 0 && now < pending.notBefore && clientActionId !in inFlight
            if (withinHold) store.deletePending(clientActionId)
            withinHold
        }
}

private fun Action.isHeldForUndo(): Boolean =
    when (this) {
        is Action.MarkDone, is Action.MarkSkipped, is Action.DeleteTask -> true
        else -> false
    }

/** A copy of this action with [id] as its client action id. */
internal fun Action.withClientActionId(id: String): Action =
    when (this) {
        is Action.AddTask -> copy(clientActionId = id)

        is Action.EditTask -> copy(clientActionId = id)

        is Action.DeleteTask -> copy(clientActionId = id)

        is Action.Unanchor -> copy(clientActionId = id)

        is Action.PushRestOfToday -> copy(clientActionId = id)

        is Action.UndoMoves -> copy(clientActionId = id)

        is Action.UpdatePlanSettings -> copy(clientActionId = id)

        is Action.UpdateViewSettings -> copy(clientActionId = id)

        is Action.UpdateReminderSettings -> copy(clientActionId = id)

        is Action.AnswerCheckIn -> copy(clientActionId = id)

        is Action.MarkSubtask -> copy(clientActionId = id)

        is Action.MarkDone,
        is Action.UnmarkDone,
        is Action.MarkSkipped,
        is Action.PostponeReminder,
        is Action.MoveByHand,
        is Action.ReplanExpired,
        is Action.PostponeToAnotherDay,
        is Action.EditOccurrence,
        -> occurrenceActionWithId(id)
    }

/** [withClientActionId] for the actions that name a single occurrence. */
private fun Action.occurrenceActionWithId(id: String): Action =
    when (this) {
        is Action.MarkDone -> copy(clientActionId = id)
        is Action.UnmarkDone -> copy(clientActionId = id)
        is Action.MarkSkipped -> copy(clientActionId = id)
        is Action.PostponeReminder -> copy(clientActionId = id)
        is Action.MoveByHand -> copy(clientActionId = id)
        is Action.ReplanExpired -> copy(clientActionId = id)
        is Action.PostponeToAnotherDay -> copy(clientActionId = id)
        is Action.EditOccurrence -> copy(clientActionId = id)
        else -> error("Not an action on one occurrence")
    }
