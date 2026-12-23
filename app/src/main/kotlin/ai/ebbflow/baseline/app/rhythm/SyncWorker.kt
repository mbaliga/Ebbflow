package ai.ebbflow.baseline.app.rhythm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Keeps the record current while the app is closed: usage and EEG minutes every few hours. Health
 * Connect also reads here when Android allows it; when it does not, the next app open catches up.
 * No network: the worker has no network constraint because Ebbflow never uses one.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RhythmRepository.get(applicationContext).sync(closed = true)
        return Result.success()
    }

    companion object {
        private const val NAME = "rhythm-sync"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(4, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
