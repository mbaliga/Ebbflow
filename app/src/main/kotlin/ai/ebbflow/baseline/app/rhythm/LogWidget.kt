package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Today in a line, and up to four habits to write down with one tap each. */
class LogWidget : AppWidgetProvider() {
    /** Android asks after a restart too, when nothing has been read yet: the record is opened and then drawn. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, draw(context))
        val wait = goAsync(); CoroutineScope(Dispatchers.Default).launch { try { RhythmRepository.get(context).redraw() } catch (e: Exception) { android.util.Log.w("LogWidget", "Not drawn: ${e.message}") } finally { wait.finish() } }
    }

    companion object {
        fun refresh(context: Context) {
            val m = AppWidgetManager.getInstance(context) ?: return; val me = ComponentName(context, LogWidget::class.java)
            if (m.getAppWidgetIds(me).isEmpty()) return
            m.updateAppWidget(me, draw(context)); NewDay.wait(context)
        }

        private val ROWS = listOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3)
        private val NAMES = listOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        private val CELLS = listOf(R.id.cell0, R.id.cell1, R.id.cell2, R.id.cell3)

        internal fun draw(context: Context): RemoteViews {
            val s = RhythmRepository.get(context).state.value; val v = RemoteViews(context.packageName, R.layout.widget_log)
            // Made-up samples stay in the app: on the home screen they would pass for the person's own day.
            v.setTextViewText(R.id.headline, if (s.sample) "Samples are on" else s.a?.views?.today()?.outside ?: s.firstLook?.outside?.ifEmpty { null } ?: context.getString(R.string.app_name))
            v.setOnClickPendingIntent(R.id.headline, Reminders.open(context, MainActivity.TODAY))
            val rows = s.habits?.rows.orEmpty().takeIf { !s.sample }.orEmpty().filter { it.how != HabitHow.AUTOMATIC && it.key !in Signals.SENSITIVE && it.key !in s.a?.mine?.mixed.orEmpty() }.take(ROWS.size)
            ROWS.forEachIndexed { i, id ->
                val r = rows.getOrNull(i); v.setViewVisibility(id, if (r == null) View.GONE else View.VISIBLE); if (r == null) return@forEachIndexed
                val text = r.texts.getOrNull(s.habits!!.today)?.takeIf { r.how != HabitHow.DONE }
                v.setTextViewText(NAMES[i], listOfNotNull(r.label, text).joinToString("  "))
                v.setImageViewResource(CELLS[i], if (r.today != null) R.drawable.ic_cell else R.drawable.ic_cell_open)
                v.setContentDescription(id, "${r.label}, ${if (r.today != null) text ?: "done" else "not yet"}" + if (r.how == HabitHow.AMOUNT && !Habits.typed(r.key)) ", adds ${Say.size(r.key, r.step)}" else "")
                // One to five needs a choice and a weight a number, so they open the evening page.
                v.setOnClickPendingIntent(id, if (r.how == HabitHow.SCALE || Habits.typed(r.key)) Reminders.open(context, MainActivity.EVENING) else Logger.intent(context, r.id))
            }
            return v
        }
    }
}

/** Draws the widget again just after midnight, so that yesterday's ticks do not stand for today. One wait for each day. */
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
