package app.stow.android.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.stow.client.sync.BACKGROUND_SYNC_INTERVAL
import app.stow.client.sync.SyncSchedule
import kotlin.time.toJavaDuration

/**
 * [SyncSchedule] with WorkManager (spec 004 AC-21; ADR-0015): unique periodic work every
 * [BACKGROUND_SYNC_INTERVAL] with a connected network, kept as it is when the app starts again; "soon" is
 * unique one-time work with the same constraint, appended after a run in progress so a new answer is sent
 * too. It is not expedited: on Android 11 and older that would need a foreground notification.
 */
class WorkManagerSyncSchedule(
    private val context: Context,
) : SyncSchedule {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private fun work(): WorkManager = WorkManager.getInstance(context)

    override fun startPeriodic() {
        val request =
            PeriodicWorkRequestBuilder<BackgroundSyncWorker>(BACKGROUND_SYNC_INTERVAL.toJavaDuration())
                .setConstraints(network)
                .build()
        val _ = work().enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun stop() {
        val _ = work().cancelUniqueWork(PERIODIC)
        val _ = work().cancelUniqueWork(SOON)
    }

    override fun requestSoon() {
        val request = OneTimeWorkRequestBuilder<BackgroundSyncWorker>().setConstraints(network).build()
        val _ = work().enqueueUniqueWork(SOON, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private companion object {
        const val PERIODIC = "background-sync"
        const val SOON = "background-sync-soon"
    }
}
