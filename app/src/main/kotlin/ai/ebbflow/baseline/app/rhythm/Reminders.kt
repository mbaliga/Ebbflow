package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.localDay
import ai.ebbflow.rhythm.toEpochDay
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Nudge
import ai.ebbflow.rhythm.Nudges
import ai.ebbflow.rhythm.toEpochDay
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import java.util.concurrent.TimeUnit

/**
 * The reminders the person asked for, one at a time: only the next one is ever waiting. Android may bring it a
 * few minutes late to save the battery, which a reminder can bear; an alarm to the second would need a permission.
 */
object Reminders {
    private const val WORK = "nudge"
    private const val CHANNEL = "reminders"

    /** Android lets them show: the permission, the app's notifications and this kind of them. */
    fun allowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).let { it.areNotificationsEnabled() && it.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE }

    private fun done(a: Analysis): (Habit, Long) -> Boolean = { x, day -> a.days.days(x.key)[dayOf(day)]?.let { it > 0 || x.how == HabitHow.SCALE } == true }
    private fun next(a: Analysis, now: Long) = Nudges.ahead(a.mine, now, TimeZone.currentSystemDefault(), done = done(a)).firstOrNull()?.atMs
    internal fun due(a: Analysis, since: Long, now: Long) = Nudges.due(a.mine, maxOf(since, now - LATE), now, TimeZone.currentSystemDefault(), done(a))

    /** After anything changed in the person's own record. A reminder that is due and not shown yet is not lost over it: it comes now. */
    fun plan(context: Context, a: Analysis, now: Long = System.currentTimeMillis()) {
        // One that is showing goes with its habit or test: switched off, ended or gone.
        val here = a.mine.habits.filter { it.active && !a.mine.off(it.key) }.map { tag(Nudge.Kind.HABIT, it.id) } + a.mine.shownTests().map { tag(Nudge.Kind.TEST, it.id) }
        val notes = context.getSystemService(NotificationManager::class.java); val ours = listOf(Nudge.Kind.HABIT, Nudge.Kind.TEST).map { "${it.name}:" }
        runCatching { notes.activeNotifications.forEach { n -> n.tag?.takeIf { t -> ours.any(t::startsWith) && t !in here }?.let { notes.cancel(it, 1) } } }
        val armed = marks(context).getLong(ARMED, 0L)
        arm(context, if (armed in 1..now && due(a, armed, now).isNotEmpty()) armed else next(a, now), ExistingWorkPolicy.REPLACE)
    }

    /** From the worker itself, which must not call itself off: hence APPEND. */
    internal fun goOn(context: Context, a: Analysis, now: Long) = arm(context, next(a, now), ExistingWorkPolicy.APPEND_OR_REPLACE)

    private fun arm(context: Context, at: Long?, how: ExistingWorkPolicy) {
        val work = WorkManager.getInstance(context); marks(context).edit().putLong(ARMED, at ?: 0L).apply()
        if (at == null) { if (how == ExistingWorkPolicy.REPLACE) work.cancelUniqueWork(WORK); return }
        work.enqueueUniqueWork(WORK, how, OneTimeWorkRequestBuilder<NudgeWorker>().setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("at" to at)).build())
    }

    private fun marks(context: Context) = context.getSharedPreferences(WORK, Context.MODE_PRIVATE)
    private const val ARMED = "armed"
    /** Later than this a reminder is no help any more. */
    private const val LATE = 6 * 3_600_000L

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK); marks(context).edit().clear().apply()
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    internal fun show(context: Context, kind: Nudge.Kind, id: String, title: String, day: Long, tap: Boolean) {
        if (!allowed(context)) return
        val notes = context.getSystemService(NotificationManager::class.java)
        notes.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_DEFAULT))
        val to = when (kind) { Nudge.Kind.TEST -> MainActivity.TEST + id; else -> "${MainActivity.EVENING}:$day" }
        val b = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_cell).setContentTitle(title).setAutoCancel(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setTimeoutAfter(6 * 3_600_000L).setContentIntent(open(context, to))
        if (tap) b.addAction(0, context.getString(R.string.done), Logger.intent(context, id, day))
        notes.notify(tag(kind, id), 1, b.build())
    }

    internal fun tag(kind: Nudge.Kind, id: String) = "${kind.name}:$id"

    fun open(context: Context, to: String): PendingIntent = PendingIntent.getActivity(context, to.hashCode(),
        Intent(context, MainActivity::class.java).setData(Uri.parse("ebbflow:$to")).putExtra(MainActivity.OPEN, to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class NudgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // The person's own record, also while samples show. A habit may have happened, or been changed, since this was set.
        val a = RhythmRepository.get(applicationContext).own() ?: return Result.success(); val now = System.currentTimeMillis()
        Reminders.due(a, inputData.getLong("at", now), now).forEach { n -> Reminders.show(applicationContext, n.kind, n.id, n.title, localDay(n.atMs, TimeZone.currentSystemDefault()).toEpochDay(), n.kind == Nudge.Kind.HABIT && a.mine.habits.any { it.id == n.id && it.how == HabitHow.DONE }) }
        Reminders.goOn(applicationContext, a, now)
        return Result.success()
    }
}

/** One tap, from a reminder or the widget: writes a habit down without opening the app. */
class Logger : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(HABIT) ?: return; val day = intent.getLongExtra(DAY, 0L).takeIf { it > 0 }?.let(::dayOf); val wait = goAsync(); val app = context.applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            try {
                RhythmRepository.get(app).tap(id, day)
                app.getSystemService(NotificationManager::class.java).cancel(Reminders.tag(Nudge.Kind.HABIT, id), 1)
            } catch (e: Exception) {
                // A full phone, most likely. A tap that did not count is said, never swallowed.
                android.util.Log.w("Reminders", "Not saved: ${e.message}"); Reminders.show(app, Nudge.Kind.HABIT, id, app.getString(R.string.not_saved), day?.toEpochDay() ?: localDay(System.currentTimeMillis(), TimeZone.currentSystemDefault()).toEpochDay(), false)
            } finally { wait.finish() }
        }
    }

    companion object {
        private const val HABIT = "habit"
        private const val DAY = "day"
        /** [day] is the day it is about. Without one: the day it is pressed on. */
        fun intent(context: Context, habit: String, day: Long = 0L): PendingIntent = PendingIntent.getBroadcast(context, habit.hashCode(),
            Intent(context, Logger::class.java).setData(Uri.parse("ebbflow:log/$habit/$day")).putExtra(HABIT, habit).putExtra(DAY, day), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
