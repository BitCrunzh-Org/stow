package app.stow.client.sync

import app.stow.client.reminders.ReminderSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How often the phone syncs in the background with the app closed (spec 004 AC-21; ADR-0015: 15 to 30 min). */
val BACKGROUND_SYNC_INTERVAL: Duration = 15.minutes

/** The longest one background run takes; WorkManager stops a worker after 10 minutes. */
val BACKGROUND_RUN_LIMIT: Duration = 5.minutes

/** How a background run ended; the platform job maps it to its own result. */
enum class BackgroundResult {
    /** Done, or nothing a retry could help with (signed out, a 401). */
    SUCCESS,

    /** The pull failed, an action is still queued, or the run broke: try again later. */
    RETRY,
}

/**
 * One periodic or "soon" background run with the app closed (spec 004 AC-9, AC-13, AC-14, AC-21; ADR-0015):
 * one [SyncEngine.syncOnce] (send the queue once, then pull) and then [ReminderSync.reschedule], since nothing
 * else follows the plan in a process the job woke. Signed out ([signedIn] false) it talks to no server. It
 * never waits out the engine's send backoff and ends within [BACKGROUND_RUN_LIMIT]; the platform's backoff
 * retries. It gets no input data and logs nothing (design §8).
 */
class BackgroundSync(
    private val engine: SyncEngine,
    private val reminders: ReminderSync,
    private val signedIn: suspend () -> Boolean,
) {
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // a broken run is retried; nothing is logged
    suspend fun run(): BackgroundResult =
        try {
            if (signedIn()) {
                withTimeoutOrNull(BACKGROUND_RUN_LIMIT) { syncAndReschedule() } ?: BackgroundResult.RETRY
            } else {
                BackgroundResult.SUCCESS
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackgroundResult.RETRY
        }

    private suspend fun syncAndReschedule(): BackgroundResult {
        val outcome = engine.syncOnce()
        reminders.reschedule()
        return when (outcome) {
            PullOutcome.UNAUTHORIZED -> BackgroundResult.SUCCESS
            PullOutcome.FAILED -> BackgroundResult.RETRY
            PullOutcome.PULLED -> if (engine.hasQueued()) BackgroundResult.RETRY else BackgroundResult.SUCCESS
        }
    }
}
