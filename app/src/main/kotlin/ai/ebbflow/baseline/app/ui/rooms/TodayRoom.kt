package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.SourceRow
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.Like
import ai.ebbflow.rhythm.MeasureRow
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.TodayView
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.toEpochDay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** This day among days like it. */
@Composable
fun TodayRoom(s: Scene, act: Acts, day: Long?, onDay: (Long?) -> Unit) {
    val a = s.a
    var like by remember(day) { mutableStateOf<Like?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    val now = a?.today?.toEpochDay()
    val t: TodayView? = if (a == null) s.firstLook else remember(a, day, like) { a.views.today(day?.let(::dayOf) ?: a.today, like) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        DayBar(t?.title ?: "", back = a != null, on = day != null && now != null && day < now, onBack = { onDay((day ?: now!!) - 1) }, onNext = { onDay(((day ?: now!!) + 1).takeIf { it != now }) },
            onDay = t?.let { { act.go(Place.Days(it.day)) } }, end = { SettingsDoor(act) })
        if (t == null) return@Column
        Column(Modifier.padding(horizontal = EDGE)) {
            Head(t.headline, Modifier.padding(top = 10.dp))
            if (t.kinds.isNotEmpty()) Mid(t.kinds.joinToString("  ") { it.label }, Type.label, Modifier.padding(top = 6.dp))
            if (s.empty) { EmptyRecord(s, act); return@Column }
            Spacer(Modifier.height(10.dp))
            if (a != null) Words(t.choices.map { it.label }, t.chosen, { like = t.choices[it].like }) else Spacer(Modifier.height(48.dp))
            Spacer(Modifier.height(8.dp))
            (if (all) t.rows else t.rows.take(t.first)).forEach { r -> Measure(r) { act.go(Place.Measure(r.key, t.day)) } }
            // One of the two doors may still be shut. It says so once, and goes when asked to.
            if (day == null && !s.sample && a != null) s.sources.filter { (it.id == "health" || it.id == "usage") && it.state == SourceRow.State.OFF && it.id !in s.quiet }.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Line(r.label, null, Modifier.weight(1f), hint = r.hint); Word("Allow", { act.allow(r.id) }, about = r.label); Word("Not now", { act.hush(r.id) }, strong = false, about = r.label) }
            }
            // A backup that fails is only found out when it is needed, unless it says so here.
            if (day == null && !s.sample && s.backup.on && s.backup.problem != null && !s.backup.busy) Line("Backup isn't being written", { act.go(Place.Backup) }, hint = s.backup.problem)
            if (day == null && a != null && "reminders" !in s.quiet && (a.mine.checkin.on || a.mine.habits.any { it.active && it.remind } || a.mine.shownTests().any { it.remind != null && it.stopped == null && it.last >= a.today })) NoReminders(s, act) { act.hush("reminders") }
            if (s.syncing && ((a?.readings ?: 0L) < 200 || day == null && t.rows.take(t.first).any { it.value == null })) Mid("Reading", Type.label, Modifier.padding(top = 8.dp))
            if (t.rows.size > t.first) Word(if (all) "Less" else "More", { all = !all }, Modifier.padding(top = 8.dp).flush(), strong = false)
            Spacer(Modifier.height(28.dp))
        }
    }
}

val Scene.empty: Boolean get() = a != null && a.readings == 0L && a.mine.habits.isEmpty()

/** The day, one back, one on. A tap on the day names it. */
@Composable
fun DayBar(title: String, back: Boolean, on: Boolean, onBack: () -> Unit, onNext: () -> Unit, onDay: (() -> Unit)?, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Mark.BACK, "Day before", onBack, enabled = back); Word(title, onDay ?: {}, enabled = onDay != null); Icon(Mark.NEXT, "Day after", onNext, enabled = on)
        Spacer(Modifier.weight(1f)); end()
    }
}

@Composable fun SettingsDoor(act: Acts) = Icon(Mark.SETTINGS, "Settings", { act.go(Place.Settings) })

/** Its name, its number, a word if the day is unusual, and the days like it. */
@Composable
fun Measure(r: MeasureRow, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = hyle()
    Column(modifier.fillMaxWidth().press(onClick = onClick).clearAndSetSemantics { contentDescription = r.aloud; role = Role.Button; onClick { onClick(); true } }.padding(vertical = 11.dp)) {
        if (large()) { Mid(r.label, Type.label); Row(verticalAlignment = Alignment.CenterVertically) { T(r.text, Type.value); r.tag?.let { T(it, Type.small, Modifier.padding(start = 14.dp)) } } }
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { Mid(r.label, Type.label, Modifier.weight(1f, fill = false), lines = 1); r.tag?.let { T(it, Type.small, Modifier.padding(start = 12.dp), lines = 1) } }
            T(r.text, Type.value, Modifier.padding(start = 10.dp), color = if (r.value == null) c.textMid else c.textHigh, align = TextAlign.End, lines = 1)
        }
        if (r.strip.dots.isNotEmpty()) StripPlot(r.strip, Modifier.padding(top = 2.dp)) else Spacer(Modifier.height(8.dp))
    }
}

/** Nothing recorded: the two doors that fix it, and a look at a made-up record. */
@Composable
private fun EmptyRecord(s: Scene, act: Acts) {
    Spacer(Modifier.height(18.dp))
    if (s.syncing) Mid("Reading", Type.label, Modifier.padding(bottom = 6.dp))
    s.sources.filter { it.id == "health" || it.id == "usage" }.forEach { r -> SourceLine(r, act) }
    Word("Show made-up samples", { act.samples(true) }, Modifier.padding(top = 18.dp).flush(), strong = false)
}

/** First run: what it is, and one button. */
@Composable
fun Welcome(act: Acts) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 30.dp)) {
        Spacer(Modifier.height(90.dp))
        Emblem(Modifier.fillMaxWidth().height(250.dp))
        Spacer(Modifier.height(44.dp))
        Head("Ebbflow", style = Type.number)
        T("Find your rhythm.", Type.value, Modifier.padding(top = 6.dp), color = hyle().textMid)
        Spacer(Modifier.height(48.dp))
        Do("Start", { act.start() }, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) { Word("Restore", { act.restorePick() }, Modifier.flush(), strong = false); Spacer(Modifier.weight(1f)); Word("Samples", { act.samples(true) }, strong = false) }
        Mid("Stays on this phone. ${Say.HEALTH_LIMIT}", Type.small, Modifier.padding(top = 22.dp, bottom = 30.dp))
    }
}
