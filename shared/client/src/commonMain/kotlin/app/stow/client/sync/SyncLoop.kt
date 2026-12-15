package app.stow.client.sync

import app.stow.client.store.LocalStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How often the app syncs while it is open in the foreground (AC-15). */
val SYNC_INTERVAL: Duration = 5.minutes

/**
 * The sync triggers of [SyncEngine] (AC-15). One coroutine runs every sync,
 * so syncs never overlap. A trigger is a signal on a conflated channel: one
 * that comes during a sync is kept and gives one more sync right after it,
 * and many at once give one. Between syncs the loop waits for a trigger, for
 * [SYNC_INTERVAL] while in the foreground, and for the moment the first
 * queued action may be sent (an Undo hold or a backoff ending). After a 401
 * it does not wait for queued actions, which would only get a 401 again.
 */
internal class SyncLoop(
    private val store: LocalStore,
    private val clock: Clock,
    private val load: suspend () -> Unit,
    private val sync: suspend () -> PullOutcome,
) {
    private val triggers = Channel<Unit>(Channel.CONFLATED)
    private val foreground = MutableStateFlow(true)

    fun start(scope: CoroutineScope): Job {
        foreground.value = true
        return scope.launch {
            load()
            var last = syncCoveringTriggers()
            while (true) {
                val triggered = withTimeoutOrNull(waitTime(last)) { triggers.receive() } != null
                if (triggered || foreground.value || queuedActionDue()) last = syncCoveringTriggers()
            }
        }
    }

    /**
     * A sync that starts now covers every trigger that came before it; one
     * that comes during it is kept. A round that throws (the store or an
     * unexpected answer) is lost and counts as failed: the queue is as the
     * store left it and the next trigger or timer syncs again (AC-14,
     * AC-15). Nothing is logged (design §8). Cancellation is passed on.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun syncCoveringTriggers(): PullOutcome {
        triggers.tryReceive()
        return try {
            sync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PullOutcome.FAILED
        }
    }

    /** Asks for a sync as soon as the running one (if any) is done. */
    fun trigger() {
        triggers.trySend(Unit)
    }

    fun onForeground() {
        foreground.value = true
        trigger()
    }

    /** The timer stops; an explicit trigger still syncs. */
    fun onBackground() {
        foreground.value = false
    }

    private suspend fun waitTime(last: PullOutcome): Duration {
        val timer = if (foreground.value) SYNC_INTERVAL else Duration.INFINITE
        val next = if (last == PullOutcome.UNAUTHORIZED) null else firstNotBefore()
        return if (next == null) timer else minOf(timer, (next - clock.now()).coerceAtLeast(Duration.ZERO))
    }

    private suspend fun queuedActionDue(): Boolean {
        val next = firstNotBefore()
        return next != null && next <= clock.now()
    }

    private suspend fun firstNotBefore() = store.pendingActions().firstOrNull()?.notBefore
}
