package app.stow.android.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.stow.client.sync.BackgroundResult
import app.stow.client.sync.BackgroundSync
import org.koin.mp.KoinPlatform

/**
 * The periodic and the "soon" background sync with the app closed (spec 004 AC-13, AC-14, AC-21; ADR-0015):
 * runs [BackgroundSync] and maps its result, so WorkManager's backoff retries a failed run. It gets no work
 * data; the sync reads the phone's store, and no task text goes into WorkManager's database (design §8).
 */
class BackgroundSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        when (KoinPlatform.getKoin().get<BackgroundSync>().run()) {
            BackgroundResult.RETRY -> Result.retry()
            BackgroundResult.SUCCESS -> Result.success()
        }
}
