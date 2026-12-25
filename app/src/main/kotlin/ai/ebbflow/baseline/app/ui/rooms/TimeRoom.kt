package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.DayLines
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.Mark as DayMark
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.DayKind
import ai.ebbflow.rhythm.Rule
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.Why
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.localTime
import ai.ebbflow.rhythm.plusDays
import ai.ebbflow.rhythm.toEpochDay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber

@Composable
fun TimeRoom(s: Scene, act: Acts, day: Long?, onDay: (Long?) -> Unit, start: Int = 0) {
    var view by rememberSaveable { mutableIntStateOf(start) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Words(listOf("Day", "Weeks", "Year"), view, { view = it }, Modifier.weight(1f)); SettingsDoor(act) }
        if (s.a == null) return@Column
        when (view) { 0 -> DayView(s, act, day, onDay); 1 -> WeeksPane(s, act); else -> YearPane(s, act) }
    }
}

/** One day as lines: what each device recorded, whose word was taken, and what the phone was doing. */
@Composable
private fun DayView(s: Scene, act: Acts, day: Long?, onDay: (Long?) -> Unit) {
    val a = s.a!!; val now = a.today.toEpochDay(); val at = day ?: now; val date = dayOf(at)
    val d by produceState<DayLines?>(null, a, at) { value = act.lines(date) }
    val keys = remember(a, at) { a.resolved.filter { it.key in a.selected && date in it.value && it.value.getValue(date).stretches.isNotEmpty() }.keys.sortedBy { k -> ai.ebbflow.rhythm.Views.MAIN.indexOf(k).let { if (it < 0) 99 else it } } }
    var key by remember { mutableStateOf<String?>(null) }; val shown = key?.takeIf { it in keys } ?: keys.firstOrNull { it == "steps" } ?: keys.firstOrNull()
    var picked by remember(at, shown) { mutableStateOf<ai.ebbflow.rhythm.Resolved.Stretch?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        DayBar(Say.day(date, a.today), true, at < now, { onDay(at - 1) }, { onDay((at + 1).takeIf { it != now }) }, { act.go(Place.Days(at)) })
        val l = d ?: return@Column
        Column(Modifier.padding(horizontal = EDGE)) {
            if (l.devices.isEmpty() && l.phone.isEmpty()) { Mid("No readings", Type.body, Modifier.padding(top = 30.dp)); return@Column }
            if (l.devices.isNotEmpty()) { Spacer(Modifier.height(8.dp)); DeviceLanes(s, l, null) }
            val told = shown?.let { l.settled[it] }
            if (told != null) {
                Part("Counted", tip = "Whose number was used, stretch by stretch. Tap one to change it.")
                Words(keys.take(6).map { a.labelOf(it) }, keys.indexOf(shown).coerceAtLeast(0), { key = keys[it] })
                val zone = TimeZone.currentSystemDefault(); val c = hyle()
                fun clock(t: Long) = localTime(t, zone).let { Say.clock(it.hour * 60 + it.minute) }
                val kind = l.devices.withIndex().associate { it.value.device to Texture.of(it.index + 1) }
                Canvas(Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp).semantics { contentDescription = told.stretches.joinToString(", ") { "${clock(it.at)} to ${clock(it.until)}, ${s.nameOf(it.device)}, ${Say.why(it.why)}" }
                    customActions = told.stretches.map { p -> CustomAccessibilityAction("${clock(p.at)} to ${clock(p.until)}") { picked = p; true } } }
                    .pointerInput(told) { detectTapGestures { p -> val t = l.span.start + ((p.x / size.width) * (l.span.end - l.span.start)).toLong(); picked = told.stretches.minByOrNull { if (t in it.at..it.until) 0L else minOf(kotlin.math.abs(it.at - t), kotlin.math.abs(it.until - t)) } } }) {
                    fun x(t: Long) = ((t - l.span.start).toFloat() / (l.span.end - l.span.start)).coerceIn(0f, 1f) * size.width
                    told.stretches.forEach { stretch(x(it.at), x(it.until), 8.dp.toPx(), 32.dp.toPx(), kind[it.device] ?: Texture.SOLID, if (it === picked && c.dark) Radium else c.textHigh, if (it === picked) .4f else .14f) }
                }
                T(Say.value(told.key, told.value, told.unit) + "   " + Say.certainty(told.certainty), Type.label, Modifier.padding(top = 4.dp))
                picked?.let { p ->
                    Line("${clock(p.at)} to ${clock(p.until)}", null, hint = "${s.nameOf(p.device)}   ${Say.why(p.why)}")
                    // A night, a workout or a morning pulse is told whole: there the order for the measure decides, not a stretch.
                    val inParts = Resolver.ruleOf(told.key).let { it == Rule.TIME_SLICES || it == Rule.ONE_SENSOR }; val told2 = told.others.map { it.device }.toSet() + told.stretches.map { it.device }
                    if (!inParts) { if (told2.any { it != p.device }) Word("Change the order", { act.go(Place.Rule(told.key)) }, Modifier.flush()) }
                    val others = if (!inParts) emptyList() else l.devices.filter { o -> o.device != p.device && o.device in told2 && o.spans.any { it.start < p.until && it.end > p.at } }
                    if (others.isNotEmpty() || p.why == Why.YOUR_CHOICE) Row {
                        others.take(2).forEach { o -> Word("Use ${s.nameOf(o.device)}", { act.rules(a.rules.copy(stretches = a.rules.stretches.filterNot { it.from < p.until && it.until > p.at && it.key == told.key } + ai.ebbflow.rhythm.StretchChoice(p.at, p.until, o.device, told.key))); picked = null }) }
                        if (p.why == Why.YOUR_CHOICE) Word("Put back", { act.rules(a.rules.copy(stretches = a.rules.stretches.filterNot { it.from < p.until && it.until > p.at && (it.key == told.key || it.key == null) })); picked = null }, strong = false)
                    }
                }
            }
            if (l.phone.isNotEmpty()) {
                Part("Phone", tip = "Dotted means looked up every quarter of an hour, so off by a few minutes.")
                l.phone.forEach { p -> val name = Signals.kindOf(p.key).label; Mid("$name   ${Say.minutes(p.spans.sumOf { it.end - it.start } / 60_000.0)}", modifier = Modifier.padding(top = 6.dp)); Lane(l.span, p.spans, if (p.looked) Texture.DOTS else Texture.SOLID, "$name, ${Say.minutes(p.spans.sumOf { it.end - it.start } / 60_000.0)}", tall = 14.dp) }
                Clock(Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(36.dp))
        }
    }
}

/** Twelve weeks: every measure on one line of time, with what changed. */
@Composable
private fun WeeksPane(s: Scene, act: Acts) {
    val a = s.a!!; var all by rememberSaveable { mutableStateOf(false) }
    val w = remember(a, all) { a.views.weeks(a.views.main().let { if (all) it.take(24) else it.take(6) }) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE)) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Mid(Say.days(dayOf(w.from), dayOf(w.until), a.today), modifier = Modifier.weight(1f)); Tip("Band: your usual range at the time. Step: a change that lasted. Hatched: days you marked.", "the weeks") }
        w.traces.forEach { t ->
            Column(Modifier.fillMaxWidth().press(onClick = { act.go(Place.Measure(t.key, a.today.toEpochDay())) }).padding(vertical = 7.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) { Mid(t.label, Type.label, Modifier.weight(1f), lines = 1); T(t.text, Type.label) }
                TracePlot(t, w.marks, w.from, Modifier.padding(top = 4.dp))
            }
        }
        if (w.marks.isNotEmpty()) { Part("Marked days"); w.marks.sortedByDescending { it.from }.forEach { m -> Line(m.label, { act.go(Place.Days(m.from, m.until, m.id)) }, hint = Say.days(dayOf(m.from), dayOf(m.until), a.today), go = false) } }
        if (w.changes.isNotEmpty()) { Part("Changes"); w.changes.take(if (all) 30 else 6).forEach { ChangeLine(it, act) } }
        if (a.views.main().size > 6) Word(if (all) "Less" else "More", { all = !all }, Modifier.padding(top = 8.dp).flush(), strong = false)
        Spacer(Modifier.height(36.dp))
    }
}

/** A year of one measure, month by month, or only its Mondays. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YearPane(s: Scene, act: Acts) {
    val a = s.a!!; val keys = remember(a) { a.views.main() }; var key by rememberSaveable { mutableStateOf<String?>(null) }; var only by rememberSaveable { mutableIntStateOf(0) }; var more by rememberSaveable { mutableStateOf(false) }
    if (keys.isEmpty()) return
    val k = key?.takeIf { it in keys } ?: keys.first(); val y = remember(a, k, only) { a.views.year(k, if (only == 0) null else DayOfWeek.entries[only - 1]) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE)) {
        val names = if (more) keys else (listOf(k) + keys.filter { it != k }).take(5)
        Words(names.map { a.labelOf(it) }, names.indexOf(k), { key = names[it]; more = false }, Modifier.padding(top = 6.dp))
        if (keys.size > 5 && !more) Word("More", { more = true }, Modifier.flush(), strong = false)
        BoxColumns(y.months, y.lo, y.hi, y.aloud, Modifier.padding(top = 18.dp), tall = 250.dp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) { Mid(Say.value(k, y.lo)); Spacer(Modifier.weight(1f)); Mid(Say.value(k, y.hi)) }
        Words(listOf("All") + DayNames.week(), only, { only = it }, Modifier.padding(top = 18.dp), near = 7.dp)
        Part("Weekdays"); BoxColumns(y.week, y.lo, y.hi, y.weekAloud, atIn = (only - 1).takeIf { it >= 0 })
        Spacer(Modifier.height(36.dp))
    }
}

/** Naming days: a trip, a cold, a new job. The same page names one day, a change, or edits what was named. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DaysPage(s: Scene, act: Acts, at: Place.Days) {
    val a = s.a ?: return; var also by rememberSaveable { mutableStateOf(false) }
    // One day opens what it was called already, so that it can be changed or taken back.
    val old = if (also) null else a.mine.marks.firstOrNull { it.id == at.mark } ?: if (at.until == null) a.mine.marks.filter { it.covers(dayOf(at.day)) }.maxByOrNull { it.first } else null
    var kind by rememberSaveable { mutableStateOf(old?.kind) }
    var from by rememberSaveable { mutableStateOf(old?.first?.toEpochDay() ?: at.day) }; var until by rememberSaveable { mutableStateOf(if (old != null && old.until == null) a.today.toEpochDay() else old?.last?.toEpochDay() ?: at.until ?: at.day) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }; var own by rememberSaveable { mutableStateOf<String?>(null) }
    val now = a.today.toEpochDay(); val kinds = a.mine.allKinds()
    // It ends today unless the person says that it goes on.
    var on by rememberSaveable { mutableStateOf(old != null && old.until == null) }; val open = on && until == now
    fun save(m: Mine): Mine {
        val label = own?.trim().orEmpty(); val id = if (label.isNotEmpty()) kinds.firstOrNull { it.label.equals(label, true) }?.id ?: ("own-" + label.lowercase().filter { it.isLetterOrDigit() }.take(20)).let { base -> generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { x -> kinds.none { it.id == x } } } else kind!!
        val made = if (label.isNotEmpty() && kinds.none { it.id == id }) m.kinds + DayKind(id, label) else m.kinds
        val base = "m$from-$id"; val fresh = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { x -> m.marks.none { it.id == x } }
        return m.copy(kinds = made, marks = m.marks.filterNot { it.id == old?.id } + DayMark(old?.id ?: fresh, id, dayOf(from).toString(), if (open) null else dayOf(until).toString(), note.trim().ifEmpty { null }))
    }
    Page("What was it?", act::back, tip = "Trips, illness and days off are then compared only with each other.", foot = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Do("Save", { act.change("Saved", ::save); act.back() }, enabled = kind != null || !own.isNullOrBlank())
            if (old != null) { Spacer(Modifier.weight(1f)); Word("Remove", { act.change("Removed") { m -> m.copy(marks = m.marks.filterNot { it.id == old.id }) }; act.back() }, strong = false) }
        }
    }) {
        if (old != null && at.mark == null) Word("Name something else too", { also = true; kind = null; from = at.day; until = at.day; note = ""; on = false }, Modifier.flush(), strong = false)
        Words(kinds.map { it.label } + "New", if (own != null) kinds.size else kinds.indexOfFirst { it.id == kind }, { if (it == kinds.size) { own = ""; kind = null } else { own = null; kind = kinds[it].id } }, Modifier.padding(top = 8.dp))
        own?.let { Field(it, { v -> own = v.take(30) }, "Name", Modifier.padding(top = 14.dp)) }
        Part("Days")
        Stepper("From", Say.near(dayOf(from), a.today), { from--; }, { if (from < now) { from++; if (until < from) until = from } })
        Stepper("To", Say.near(dayOf(until), a.today), { if (until > from) until-- }, { if (until < now) until++ })
        if (until == now) Switch(on, "Still on", { on = it })
        Field(note, { note = it.take(60) }, "Note", Modifier.padding(top = 22.dp))
    }
}

@Composable
fun Stepper(label: String, value: String, less: () -> Unit, more: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Mid(label, Type.label, Modifier.weight(1f)); Icon(Mark.BACK, "$label, less", less); T(value, Type.label, Modifier.semantics { contentDescription = "$label $value" }); Icon(Mark.NEXT, "$label, more", more) }
}
