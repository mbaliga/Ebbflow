package ai.ebbflow.baseline.app.widget

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.model.StreamHub
import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.baseline.app.rhythm.LogWidget
import ai.ebbflow.baseline.app.rhythm.Logger
import ai.ebbflow.baseline.app.rhythm.NewDay
import ai.ebbflow.baseline.app.rhythm.Reminders
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.rhythm.Say
import android.app.PendingIntent
import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import com.asystemofcells.widgetkit.Art
import com.asystemofcells.widgetkit.Face
import com.asystemofcells.widgetkit.KitWidget
import com.asystemofcells.widgetkit.Snapshot
import com.asystemofcells.widgetkit.WidgetKit
import com.asystemofcells.widgetkit.WidgetSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * The home screen widgets (docs/WIDGETS.md). The record leaves a small file of what they may say each time it is drawn, and only while
 * one of them is on a home screen; they draw from that file. No timer, no network, no permission.
 */
object Widgets {
    /** Those that speak of the person's record. */
    private val RECORD = arrayOf<Class<out KitWidget>>(LogWidget::class.java, TodayWidget::class.java, LastNightWidget::class.java, LastRecordingWidget::class.java)
    /** Those for which a new day is a new page. */
    private val DAILY = arrayOf<Class<out KitWidget>>(LogWidget::class.java, TodayWidget::class.java, LastNightWidget::class.java)
    private val ALL = RECORD + arrayOf<Class<out KitWidget>>(HeadsetWidget::class.java, QuickStartWidget::class.java)

    private const val FILE = "ebbflow"
    private const val LINK = "headset"
    internal const val SHOW = "show"
    private const val TAG = "Widgets"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Once, when the app's process starts. */
    fun start(app: Context) {
        WidgetKit.followTextSize(app, *ALL)
        scope.launch { WidgetKit.offerPreviews(app, *ALL) }
        scope.launch { runCatching { follow(app) }.onFailure { Log.w(TAG, "Headset not followed: ${it.message}") } }
    }

    /** The record was drawn. Off the main thread, and it never stands in the record's way. */
    fun drawn(context: Context, s: RhythmState) {
        try {
            if (!s.started) Snapshot.forget(context, LINK)
            if (!WidgetKit.placed(context, *RECORD)) { Snapshot.forget(context, FILE); return }
            if (WidgetKit.placed(context, *DAILY)) NewDay.wait(context)
            clock(context)
            val off = SourceIds.EEG in s.sources.off
            keep(context) { was -> Facts.of(s.a, s.habits, s.started, s.sample, s.lastSyncMs ?: 0L, off, if (off || s.sample || !s.started) null else last(context, was?.recording), today()) }
        } catch (e: Exception) { Log.w(TAG, "Not left for the widgets: ${e.message}") }
    }

    /** Nothing is left lying about when the last widget is gone. */
    internal fun gone(context: Context) { if (!WidgetKit.placed(context, *RECORD)) Snapshot.forget(context, FILE) }

    @Synchronized private fun keep(context: Context, now: (Facts?) -> Facts) {
        val was = read(context); val f = now(was)
        // Drawn again only when there is something else to say.
        if (f != was && Snapshot.write(context, FILE, f.toJson())) WidgetKit.refresh(context, *RECORD)
    }

    private fun read(context: Context): Facts? = Snapshot.read(context, FILE)?.let { Facts.parse(it.toString()) }

    @Volatile private var opening: Job? = null

    /** What the record left. The first widget comes before that: then the record is opened, for as long as Android lets a widget wait. */
    internal fun facts(context: Context): Facts? = read(context) ?: run {
        val repo = RhythmRepository.get(context)
        val job = opening?.takeIf { it.isActive } ?: scope.launch { runCatching { repo.redraw() }.onFailure { Log.w(TAG, "Record not opened: ${it.message}") } }.also { opening = it }
        runBlocking { withTimeoutOrNull(WAIT_MS) { job.join() } }; read(context)
    }
    private const val WAIT_MS = 8_000L

    internal fun link(context: Context): LinkFact? = Snapshot.read(context, LINK)?.let { LinkFact.parse(it.toString()) }

    /** The headset's link and battery, as they change. A link that broke with the app is put right the next time the app runs. */
    private suspend fun follow(context: Context) {
        var was: StreamPhase? = null
        val opens = setOf(StreamPhase.CONNECTING_RFCOMM, StreamPhase.STREAMING)
        StreamHub.state.map { it.phase to it.batteryPercent }.distinctUntilChanged().collect { (phase, battery) ->
            val old = link(context) ?: LinkFact(); val on = phase == StreamPhase.STREAMING
            val new = old.next(on, phase in opens && was !in opens, battery, System.currentTimeMillis())
            if (new != old) Snapshot.write(context, LINK, new.toJson())
            if (new != old || (was != null && was != phase)) WidgetKit.refresh(context, HeadsetWidget::class.java)
            if (new.live != old.live) { if (!on) recorded(context); WidgetKit.refresh(context, LastRecordingWidget::class.java) }
            was = phase
        }
    }

    private fun recorded(context: Context) {
        val f = read(context) ?: return
        if (f.started && !f.sample && !f.eegOff && WidgetKit.placed(context, LastRecordingWidget::class.java)) keep(context) { was -> (was ?: f).copy(recording = last(context, was?.recording)) }
    }

    /** The headset leaves four rows a second. Only the newest of them are looked at, and not again when none was added. */
    private fun last(context: Context, known: RecordingFact?): RecordingFact? {
        val db = AppDatabase.get(context).openHelper.readableDatabase
        val newest = db.query("SELECT MAX(id) FROM signal_quality_samples").use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else return null }
        if (known?.last == newest) return known
        val minutes = ArrayList<Recordings.Minute>()
        // Rows without any share are from the first builds, which kept none.
        db.query("SELECT MIN(timestampMs), MAX(timestampMs), COUNT(*), AVG(usableChannelsFraction) FROM signal_quality_samples WHERE id > ${newest - MOST_ROWS} AND usableChannelsFraction + clippedSamplesFraction + flatlineChannelsFraction > 0 GROUP BY timestampMs / 60000 ORDER BY 1").use { c ->
            while (c.moveToNext()) minutes += Recordings.Minute(c.getLong(0), c.getLong(1), c.getInt(2), c.getDouble(3))
        }
        return Recordings.last(minutes, newest)
    }
    /** About a day of recording without a break. */
    private const val MOST_ROWS = 350_000L

    internal fun today(): Long = LocalDate.now().toEpochDay()
    private fun clock(context: Context) { Say.h24 = DateFormat.is24HourFormat(context) }

    internal fun voice(context: Context): Voice { clock(context); return Voice({ id, with -> if (with.isEmpty()) context.getString(id) else context.getString(id, *with) }, { WidgetKit.`when`(context, it) }) }

    internal fun face(c: Context, id: Int, w: Words, art: Art?): Face {
        val f = Face().label(w.label).asOf(w.asOf).title(w.title).body(w.body).glyph(icon(w.mark)).says(w.says).tap(press(c, id, w.press))
        if (art != null) f.art(art)
        w.lines.forEach { l -> f.row(Face.Row(l.title, l.sub, "", l.mark?.let(::icon) ?: 0, l.press?.let { press(c, id, it) })) }
        w.keys.forEach { k -> f.pad(Face.Pad(icon(k.mark), k.name, k.main, press(c, id, k.press))) }
        return if (w.lines.isEmpty()) f else f.more(w.inAll, c.getString(R.string.w_more))
    }

    private fun press(c: Context, id: Int, p: Press): PendingIntent = when (p) {
        Press.Switch -> WidgetSwitch.press(c, id, SHOW)
        is Press.Open -> Reminders.open(c, p.to)
        is Press.Log -> Logger.intent(c, p.habit)
    }

    private fun icon(m: Mark): Int = when (m) {
        Mark.CELL -> R.drawable.w_cell; Mark.CELL_OPEN -> R.drawable.w_cell_open; Mark.DAY -> R.drawable.w_day; Mark.NIGHT -> R.drawable.w_night
        Mark.HEADSET -> R.drawable.w_headset; Mark.HEADSET_OPEN -> R.drawable.w_headset_open; Mark.RECORD -> R.drawable.w_record; Mark.EYE -> R.drawable.w_eye
        Mark.TIME -> R.drawable.w_time; Mark.GO -> R.drawable.w_go
    }
}

/** What all of them share: what to say comes from [Speak], how to draw it from the kit. */
abstract class EbbflowWidget : KitWidget() {
    internal class Look(val words: Words, val art: Art? = null)

    internal abstract fun look(c: Context, v: Voice, shown: Boolean): Look
    /** Made up, for the launcher's list. */
    internal abstract fun made(v: Voice): Look

    public override fun face(c: Context, widgetId: Int): Face = look(c, Widgets.voice(c), WidgetSwitch.on(c, widgetId, Widgets.SHOW)).let { Widgets.face(c, widgetId, it.words, it.art) }
    override fun sample(c: Context): Face = made(Widgets.voice(c)).let { Widgets.face(c, 0, it.words, it.art) }
    override fun trouble(c: Context): Face = Widgets.face(c, 0, Speak.trouble(Widgets.voice(c)), null)
    override fun onDisabled(c: Context) { super.onDisabled(c); Widgets.gone(c) }
}

/** What today came to so far: plain readings, nothing about how they compare. */
class TodayWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean) = Look(Speak.today(v, Widgets.facts(c), shown, Widgets.today()))
    override fun made(v: Voice) = Look(Speak.today(v, Made.facts(v), true, Made.DAY))
}

/** Last night, and the six before it as they lay on the clock. */
class LastNightWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean): Look { val f = Widgets.facts(c); val day = Widgets.today(); return Look(Speak.night(v, f, shown, day), if (shown && f != null && f.nights.isNotEmpty()) NightsArt(f.nights, day) else null) }
    override fun made(v: Voice): Look { val f = Made.facts(v); return Look(Speak.night(v, f, true, Made.DAY), NightsArt(f.nights, Made.DAY)) }
}

/** Whether the headset is linked, and its battery. */
class HeadsetWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean): Look { val p = StreamHub.state.value.phase; return Look(Speak.headset(v, Widgets.link(c), p), HeadsetArt(p == StreamPhase.STREAMING)) }
    override fun made(v: Voice) = Look(Speak.headset(v, LinkFact(true, Made.at(14, 5), 72, Made.at(14, 5)), StreamPhase.STREAMING), HeadsetArt(true))
}

/** How long the last recording was, and how good the signal. */
class LastRecordingWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean): Look { val f = Widgets.facts(c); val p = StreamHub.state.value.phase; return Look(Speak.recording(v, f, shown, p), f?.recording?.takeIf { shown && !f.eegOff && p != StreamPhase.STREAMING && it.slices.size > 1 }?.let { SignalArt(it.slices) }) }
    override fun made(v: Voice): Look { val f = Made.facts(v); return Look(Speak.recording(v, f, true, StreamPhase.IDLE), SignalArt(f.recording!!.slices)) }
}

/** Three ways in. Nothing of the record is on it. */
class QuickStartWidget : EbbflowWidget() {
    override fun look(c: Context, v: Voice, shown: Boolean) = Look(Speak.start(v))
    override fun made(v: Voice) = Look(Speak.start(v))
}

/** Content that is nobody's, for [KitWidget.sample] and nothing else. */
internal object Made {
    /** 9 December 2026, a Wednesday. */
    const val DAY = 20_796L
    fun at(h: Int, m: Int): Long = LocalDate.now().atTime(h, m).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun facts(v: Voice): Facts {
        fun row(key: String, id: Int, text: String) = RowFact(key, v[id], text, "${v[id]}, $text")
        val nights = listOf(415 to 175, 452 to 182, 388 to 230, 430 to 195, 505 to 262, 470 to 240, 432 to 190)
        return Facts(DAY, at(14, 5),
            habits = listOf(HabitFact("a", v[R.string.w_sample_water], true, Say.value("water.ml", 750.0), false), HabitFact("b", v[R.string.w_sample_walk], true, null, false), HabitFact("c", v[R.string.w_sample_reading], false, null, false), HabitFact("d", v[R.string.w_sample_stretch], false, null, false)),
            today = listOf(row("hr.resting", R.string.w_sample_heart, Say.value("hr.resting", 58.0)), row("steps", R.string.w_sample_steps, Say.value("steps", 6240.0)), row("exercise.minutes", R.string.w_sample_exercise, Say.minutes(32.0)), row("phone.screen.minutes", R.string.w_sample_screen, Say.minutes(94.0))),
            nights = nights.mapIndexed { i, (min, mid) -> NightFact(DAY - 6 + i, min, mid) },
            recording = RecordingFact(at(9, 10), at(9, 52), 91, listOf(62, 88, 94, 96, 97, 95, 90, 71, 86, 95, 98, 97, 96, 97, 95, 93), 0))
    }
}
