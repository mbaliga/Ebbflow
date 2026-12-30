package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.baseline.app.widget.EbbflowWidget
import ai.ebbflow.baseline.app.widget.Made
import ai.ebbflow.baseline.app.widget.Speak
import ai.ebbflow.baseline.app.widget.Voice
import ai.ebbflow.baseline.app.widget.Widgets
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.asystemofcells.widgetkit.WidgetKit
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** The things a person writes down, one press each. It keeps this name and place because launchers know a placed widget by them. */
class LogWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean) = Look(Speak.log(v, Widgets.facts(c), shown, Widgets.today()))
    override fun made(v: Voice) = Look(Speak.log(v, Made.facts(v), true, Made.DAY))

    companion object {
        /** For the emulator journey's picture. */
        internal fun draw(context: Context): RemoteViews = WidgetKit.render(context, LogWidget().face(context, 0), null)
    }
}

/** Draws the widgets again just after midnight, so that yesterday's ticks do not stand for today. One wait for each day. */
class NewDay(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result { RhythmRepository.get(applicationContext).redraw(); return Result.success() }

    companion object {
        fun wait(context: Context) {
            val next = LocalDate.now().plusDays(1); val ms = next.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 60_000 - System.currentTimeMillis()
            WorkManager.getInstance(context).enqueueUniqueWork("day-$next", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<NewDay>().setInitialDelay(ms, TimeUnit.MILLISECONDS).build())
        }
    }
}

/** A quick-settings tile that opens the evening's few taps. */
class LogTile : TileService() {
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val to: PendingIntent = Reminders.open(this, MainActivity.EVENING)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(to)
        else @Suppress("DEPRECATION") startActivityAndCollapse(Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN, MainActivity.EVENING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
