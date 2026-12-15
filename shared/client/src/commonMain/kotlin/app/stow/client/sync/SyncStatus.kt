package app.stow.client.sync

import app.stow.client.store.LocalStore
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A change that has waited longer than this to be sent shows the sync line (AC-17). */
val WAITING_LIMIT = 1.minutes

/** A last successful pull older than this shows the sync line (AC-17). */
val PULL_AGE_LIMIT = 15.minutes

/** What the quiet sync line at the top of a view shows (AC-17); the words are in the views. */
sealed interface SyncStatus {
    /** Nothing about sync is shown. */
    data object Quiet : SyncStatus

    /**
     * "Not synced since [lastPullAt] · [waitingChanges] changes waiting".
     * [lastPullAt] is null when the phone has never pulled successfully.
     */
    data class Behind(
        val lastPullAt: Instant?,
        val waitingChanges: Int,
    ) : SyncStatus
}

/**
 * The sync status at [now] (AC-17): [SyncStatus.Behind] while the oldest
 * unsent action was made more than [WAITING_LIMIT] ago, or the last
 * successful pull is more than [PULL_AGE_LIMIT] old; else [SyncStatus.Quiet].
 * Every unsent action counts as a change waiting, also those still within
 * [WAITING_LIMIT] or held for Undo. A phone that has never pulled
 * successfully measures the pull age from [since] (when the engine was made),
 * so a first start shows nothing until it has tried for [PULL_AGE_LIMIT].
 */
internal suspend fun LocalStore.syncStatus(
    now: Instant,
    since: Instant,
): SyncStatus {
    val pending = pendingActions()
    val lastPullAt = syncState().lastPullAt
    val oldest = pending.minOfOrNull { it.madeAt }
    val waitedTooLong = oldest != null && now - oldest > WAITING_LIMIT
    val pullTooOld = now - (lastPullAt ?: since) > PULL_AGE_LIMIT
    return if (waitedTooLong || pullTooOld) SyncStatus.Behind(lastPullAt, pending.size) else SyncStatus.Quiet
}
