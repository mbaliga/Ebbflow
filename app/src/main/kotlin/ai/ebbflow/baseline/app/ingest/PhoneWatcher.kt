package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.LookRow
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.rhythm.StateLook
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Notes the phone's sound mode, Do Not Disturb and theme. Android tells any app what they are now, with
 * no permission, but keeps no history of them, so what is not noted is gone.
 *
 * It does not keep a service running. Android wakes Ebbflow when the sound or Do Not Disturb setting is
 * written, which gives the moment of the change; a look every quarter of an hour or so catches what that
 * misses. Android may put looks off while the phone sleeps, and hours without a look stay unknown.
 */
class PhoneWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!RhythmRepository.get(applicationContext).watchesPhone()) { stop(applicationContext); return Result.success() }
        note(applicationContext, seen = inputData.getBoolean(SEEN, false))
        // A trigger fires once, so it is set again each time.
        if (inputData.getBoolean(SEEN, false)) listen(applicationContext, after = true)
        return Result.success()
    }

    companion object {
        private const val LOOKS = "phone-looks"
        private const val CHANGES = "phone-changes"
        private const val SEEN = "seen"
        /** Not in the public list of settings, but its address can be watched; the value is read from NotificationManager. */
        private const val ZEN_MODE = "zen_mode"

        fun look(context: Context, seen: Boolean = false): StateLook {
            val sound = when (context.getSystemService(AudioManager::class.java).ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> StateLook.Sound.SILENT
                AudioManager.RINGER_MODE_VIBRATE -> StateLook.Sound.VIBRATE
                else -> StateLook.Sound.RING
            }
            val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
            val dnd = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            val night = context.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return StateLook(System.currentTimeMillis(), sound, dnd, (night == Configuration.UI_MODE_NIGHT_YES).takeIf { night != Configuration.UI_MODE_NIGHT_UNDEFINED }, seen)
        }

        suspend fun note(context: Context, seen: Boolean = false) {
            val l = look(context, seen)
            AppDatabase.get(context).rhythmDao().addLook(LookRow(l.atMs, l.sound.name, l.doNotDisturb, l.dark, l.seen))
        }

        fun start(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(LOOKS, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PhoneWatcher>(15, TimeUnit.MINUTES).build())
            listen(context)
        }

        /** [after] this one: a trigger that has just fired is still running, so the next one waits behind it. */
        private fun listen(context: Context, after: Boolean = false) {
            val when_ = Constraints.Builder()
                .addContentUriTrigger(Settings.Global.getUriFor(Settings.Global.MODE_RINGER), false)
                .addContentUriTrigger(Settings.Global.getUriFor(ZEN_MODE), false)
                .setTriggerContentUpdateDelay(Duration.ofSeconds(1))
                .setTriggerContentMaxDelay(Duration.ofSeconds(15))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(CHANGES, if (after) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PhoneWatcher>().setConstraints(when_).setInputData(workDataOf(SEEN to true)).build())
        }

        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(LOOKS)
            WorkManager.getInstance(context).cancelUniqueWork(CHANGES)
        }
    }
}
