package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.api.ResultResponse
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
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

    /** Only from [SyncEngine.syncOnce]: a batch was held back and is still queued for a later try. */
    HELD,
}

/** How [SyncEngine.pull] or [SyncEngine.syncNow] ended. */
enum class PullOutcome {
    /** The answer is stored; the shown plan is up to date with the server. */
    PULLED,

    /** The server answered 401 (to sending or pulling); nothing more was asked. */
    UNAUTHORIZED,

    /** No usable answer; the store is unchanged and the next trigger tries again. */
    FAILED,
}

/**
 * Sync with the server (plan 003 "sync/SyncEngine.kt").
 *
 * Sending (AC-14, AC-16): the due actions go to `POST /api/actions` in queue
 * order, at most [MAX_ACTIONS_PER_REQUEST] per request. Applied and rejected
 * actions leave the queue; each rejected one becomes one notice, written in
 * the same store transaction that takes it off the queue. A batch that gets
 * no answer, a timeout, a 5xx or a 4xx other than 401 and 413 stays queued:
 * the try is stored with each action, and the same actions are sent again
 * with the same ids after a backoff of [FIRST_BACKOFF], doubling up to
 * [MAX_BACKOFF], back to [FIRST_BACKOFF] after a batch goes through; when
 * the network comes back ([onNetworkBack]) the wait ends at once. A 413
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
 * Pulling (AC-15): `GET /api/changes` with the stored cursor, or without one
 * for the full plan; the answer is stored in one transaction with the
 * clock's now as the last pull time. On `400 invalid_cursor` the full plan is
 * pulled at once and replaces the copy (the queue is kept). Any other
 * failure leaves the store as it was.
 *
 * The shown plan (AC-16, AC-20): [plan] is the server copy with the unsent
 * actions on top, read again after every stored pull, local change, Undo and
 * [syncNow]; the [listeners] are told before the call returns, only when the
 * plan differs from the one shown before. An applied action stays in the
 * store as applied and on top of the plan until the next stored pull
 * deletes it in the same transaction (also across a restart, AC-12), so a
 * change never vanishes between "Applied" and the pull. Sends and pulls take
 * turns under one lock, so nothing is marked applied while a pull is on its
 * way and every applied action a stored pull deletes is covered by it.
 * [syncNow] updates the plan once, after its pull.
 *
 * Triggers (AC-15): [start] (app start), [onForeground], [refresh]
 * (pull-to-refresh), [onNetworkBack], every [enqueue], and every
 * [SYNC_INTERVAL] while in the foreground; see [SyncLoop]. [sendDue], [pull]
 * and [syncNow] take turns, so syncs never overlap.
 *
 * The engine reads the queue through [ActionQueue.due], which takes turns
 * with Undo, and holds no queue lock while it waits for the server. Nothing
 * here logs: task text never goes to logs (design §8).
 */
@Suppress("TooManyFunctions") // one entry point per trigger and per sync step, by design
class SyncEngine(
    private val store: LocalStore,
    private val queue: ActionQueue,
    private val api: StowApi,
    private val clock: Clock,
    listeners: PlanListeners = PlanListeners(),
) {
    private val createdAt = clock.now()
    private val syncLock = Mutex()
    private val sender = SyncSender(store, queue, api, clock)
    private val shown = ShownPlanState(store, clock, listeners)
    private val loop = SyncLoop(store, clock, load = shown::load, sync = ::syncNow)

    /** The plan the views show; null until the store has been read. */
    val plan: StateFlow<ShownPlan?> = shown.plan

    private val mutablePullCount = MutableStateFlow(0L)

    /**
     * Another number after each stored pull, also one that changed nothing in [plan]: for what is kept beside the plan
     * and asked for as often (spec 005 AC-13).
     */
    val pullCount: StateFlow<Long> = mutablePullCount.asStateFlow()

    /**
     * Sends every due action; returns when nothing is due any more, or at once on a 401.
     * It holds the sync lock through its own backoff waits, so a pull-to-refresh
     * meanwhile waits behind it (accepted for V1).
     */
    suspend fun sendDue(): SendOutcome = syncLock.withLock { sender.sendDue() }

    /** One pull (see the class notes); the shown plan follows a stored answer. */
    suspend fun pull(): PullOutcome {
        shown.load()
        val outcome = syncLock.withLock { pullOnce() }
        if (outcome == PullOutcome.PULLED) shown.refresh()
        return outcome
    }

    /** Sends the due actions, then pulls; after a 401 from sending it does not pull. */
    suspend fun syncNow(): PullOutcome {
        shown.load()
        val outcome =
            syncLock.withLock {
                if (sender.sendDue() == SendOutcome.UNAUTHORIZED) PullOutcome.UNAUTHORIZED else pullOnce()
            }
        shown.refresh()
        return outcome
    }

    /**
     * One background run (spec 004 AC-13, AC-21): waits out the Undo hold of actions queued just before (a
     * notification's Done has no Undo), sends every due action once without waiting out a send backoff, then
     * pulls, as [syncNow]. Returns the pull's outcome; [hasQueued] tells whether something is left to send.
     */
    suspend fun syncOnce(): PullOutcome {
        shown.load()
        waitOutUndoHold()
        val outcome =
            syncLock.withLock {
                if (sender.sendOnce() == SendOutcome.UNAUTHORIZED) PullOutcome.UNAUTHORIZED else pullOnce()
            }
        shown.refresh()
        return outcome
    }

    /** Whether an action is still queued to be sent. */
    suspend fun hasQueued(): Boolean = store.pendingActions().isNotEmpty()

    /** A local change (AC-13): queued, shown at once, and (once started) sent by the next sync. */
    suspend fun enqueue(action: Action): Action {
        shown.load()
        val queued = queue.enqueue(action)
        shown.refresh()
        loop.trigger()
        return queued
    }

    /** Undo (AC-39) through [ActionQueue.cancel]; when it took the action back, the plan drops it at once. */
    suspend fun cancel(clientActionId: String): Boolean {
        shown.load()
        val cancelled = queue.cancel(clientActionId)
        if (cancelled) shown.refresh()
        return cancelled
    }

    /**
     * Takes back an unsent action, held or not (the push, AC-29), through
     * [ActionQueue.takeBack]; when it did, the plan drops it at once. It does
     * not take the sync lock, so it never waits behind a send backoff; an
     * action in the batch on its way is refused by the queue.
     */
    suspend fun takeBack(clientActionId: String): Boolean {
        shown.load()
        val takenBack = queue.takeBack(clientActionId)
        if (takenBack) shown.refresh()
        return takenBack
    }

    /**
     * Reads the shown plan from the store if it has not been read yet, without syncing: a receiver woken in a
     * fresh process (a reminder's alarm or button, spec 004 AC-9, AC-13) needs the phone's copy.
     */
    suspend fun load() = shown.load()

    /** What the quiet sync line shows now (AC-17); see [syncStatus]. */
    suspend fun status(): SyncStatus = store.syncStatus(clock.now(), since = createdAt)

    /** App start: reads the shown plan, syncs at once and keeps syncing in [scope] until the job is cancelled. */
    fun start(scope: CoroutineScope): Job = loop.start(scope)

    /** Coming to the foreground: syncs at once and runs the [SYNC_INTERVAL] timer again. */
    fun onForeground() = loop.onForeground()

    /** Going to the background: the timer stops. */
    fun onBackground() = loop.onBackground()

    /** The network came back: syncs at once and ends a running send backoff. */
    fun onNetworkBack() {
        sender.networkBack()
        loop.trigger()
    }

    /** Pull-to-refresh: syncs at once. */
    fun refresh() = loop.trigger()

    private suspend fun waitOutUndoHold() {
        val held = store.pendingActions().filter { it.attempts == 0 }.maxOfOrNull { it.notBefore } ?: return
        val wait = (held - clock.now()).coerceAtMost(UNDO_HOLD)
        if (wait.isPositive()) delay(wait)
    }

    private suspend fun pullOnce(): PullOutcome {
        val cursor = store.syncState().cursor
        return when (val answer = api.changes(cursor)) {
            is ApiResult.Ok -> stored(answer.value, if (cursor == null) FeedKind.SNAPSHOT else FeedKind.CHANGES)
            is ApiResult.Rejected -> if (answer.isInvalidCursor(cursor)) pullFullPlan() else PullOutcome.FAILED
            ApiResult.Unauthorized -> PullOutcome.UNAUTHORIZED
            ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> PullOutcome.FAILED
        }
    }

    /** After `invalid_cursor`: the full plan, replacing the copy. */
    private suspend fun pullFullPlan(): PullOutcome =
        when (val answer = api.changes(since = null)) {
            is ApiResult.Ok -> stored(answer.value, FeedKind.SNAPSHOT)
            ApiResult.Unauthorized -> PullOutcome.UNAUTHORIZED
            else -> PullOutcome.FAILED
        }

    private suspend fun stored(
        feed: ChangeFeed,
        kind: FeedKind,
    ): PullOutcome {
        store.applyFeed(feed, kind, pulledAt = clock.now())
        mutablePullCount.update { it + 1 }
        return PullOutcome.PULLED
    }
}

/** `400 invalid_cursor` to a pull that sent a cursor; without one there is nothing to start over from. */
private fun ApiResult.Rejected.isInvalidCursor(cursor: Long?): Boolean {
    val sentCursor = cursor != null
    return sentCursor && code == ResultResponse.INVALID_CURSOR
}
