package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Say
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

/** Today in a line, and up to four habits to write down with one tap each. */
class LogWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = manager.updateAppWidget(ids, draw(context))

    companion object {
        fun refresh(context: Context) {
            val m = AppWidgetManager.getInstance(context) ?: return; val me = ComponentName(context, LogWidget::class.java)
            if (m.getAppWidgetIds(me).isNotEmpty()) m.updateAppWidget(me, draw(context))
        }

        private val ROWS = listOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3)
        private val NAMES = listOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        private val CELLS = listOf(R.id.cell0, R.id.cell1, R.id.cell2, R.id.cell3)

        internal fun draw(context: Context): RemoteViews {
            val s = RhythmRepository.get(context).state.value; val v = RemoteViews(context.packageName, R.layout.widget_log)
            v.setTextViewText(R.id.headline, s.a?.views?.today()?.headline ?: s.firstLook?.headline ?: context.getString(R.string.app_name))
            v.setOnClickPendingIntent(R.id.headline, Reminders.open(context, MainActivity.TODAY))
            val rows = s.habits?.rows.orEmpty().filter { it.how != HabitHow.AUTOMATIC }.take(ROWS.size)
            ROWS.forEachIndexed { i, id ->
                val r = rows.getOrNull(i); v.setViewVisibility(id, if (r == null) View.GONE else View.VISIBLE); if (r == null) return@forEachIndexed
                val text = r.texts.getOrNull(s.habits!!.today)?.takeIf { r.how != HabitHow.DONE }
                v.setTextViewText(NAMES[i], listOfNotNull(r.label, text).joinToString("  "))
                v.setImageViewResource(CELLS[i], if (r.today != null) R.drawable.ic_cell else R.drawable.ic_cell_open)
                v.setContentDescription(id, "${r.label}, ${if (r.today != null) text ?: "done" else "not yet"}" + if (r.how == HabitHow.AMOUNT) ", adds ${Say.size(r.key, r.step)}" else "")
                // One to five needs a choice, so it opens the evening page.
                v.setOnClickPendingIntent(id, if (r.how == HabitHow.SCALE) Reminders.open(context, MainActivity.EVENING) else Logger.intent(context, r.id))
            }
            return v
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
