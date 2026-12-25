package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.ChangeMark
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.Like
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.localTime
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber

/** One measure on its own. */
@Composable
fun MeasurePage(s: Scene, act: Acts, key: String, day: Long) {
    val a = s.a ?: return
    val date = dayOf(day); var like by remember { mutableStateOf<Like?>(null) }; var by by rememberSaveable { mutableIntStateOf(0) }
    val m = remember(a, key, day, like) { a.views.measure(key, date, like) }
    val choices = remember(a, day) { a.views.likeness.choices(date) }
    Page(m.row.label, act::back) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) { T(m.row.text, Type.number); m.row.tag?.let { T(it, Type.label, Modifier.padding(start = 16.dp, bottom = 10.dp)) } }
        Mid(listOfNotNull(Say.near(date, a.today), m.usual?.let { "usually $it" }).joinToString(", "), Type.label)
        Words(choices.map { a.views.likeness.label(date, it) }, choices.indexOfFirst { a.views.likeness.label(date, it) == m.like }, { like = choices[it] }, Modifier.padding(top = 10.dp))
        StripPlot(m.row.strip, Modifier.padding(top = 4.dp).semantics { contentDescription = m.row.aloud }, tall = 44.dp)

        if (m.hours.any { it != null } || m.usualHours.any { it != null }) {
            Part("Hours", tip = "Solid is this day. Hatched is your usual.")
            HoursPlot(m.hours, m.usualHours, Signals.kindOf(key).rollup != DailyRollup.SUM, "Hour by hour" + if (m.hours.any { it != null } && Signals.kindOf(key).rollup == DailyRollup.SUM) ", busiest at ${Say.clock((m.hours.withIndex().maxByOrNull { it.value ?: 0f }?.index ?: 0) * 60)}" else "")
        }
        Words(listOf("Weekdays", "Months"), by, { by = it }, Modifier.padding(top = 24.dp))
        val y = m.year
        if (by == 0) BoxColumns(y.week, y.lo, y.hi, y.weekAloud, at = m.row.strip.at.takeIf { m.row.strip.at == m.row.value }, atIn = date.dayOfWeek.isoDayNumber - 1) else BoxColumns(y.months, y.lo, y.hi, y.aloud)

        if (m.changes.isNotEmpty()) { Part("Changes"); m.changes.take(4).forEach { ChangeLine(it, act, named = false) } }
        val links = remember(a) { a.linkViews.filter { (it.a == key || it.b == key) && it.explainedBy == null && !it.aside } }
        if (links.isNotEmpty()) { var every by remember(key) { mutableStateOf(false) }; Part("Links"); (if (every) links else links.take(5)).forEach { LinkLine(it, act) }; if (links.size > 5) Word(if (every) "Fewer" else "All ${links.size}", { every = !every }, Modifier.flush(), strong = false) }

        if (Resolver.settles(key)) {
            val told by produceState<ai.ebbflow.rhythm.DayLines?>(null, a, day) { value = act.lines(date, key) }
            told?.let { d -> if (d.devices.isNotEmpty()) {
                Part("Devices", tip = Say.rule(Resolver.ruleOf(key))) { if (d.devices.size > 1) Word("Rule", { act.go(Place.Rule(key)) }) }
                DeviceLanes(s, d, key)
            } }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** A line for each device, and under them the one whose word was taken. */
@Composable
fun DeviceLanes(s: Scene, d: ai.ebbflow.rhythm.DayLines, key: String?) {
    val zone = TimeZone.currentSystemDefault(); val c = hyle()
    fun clock(t: Long) = localTime(t, zone).let { Say.clock(it.hour * 60 + it.minute) }
    val kind = d.devices.withIndex().associate { it.value.device to Texture.of(it.index + 1) }
    Column {
        d.devices.forEach { l -> Mid(s.nameOf(l.device), modifier = Modifier.padding(top = 6.dp), lines = 1); Lane(d.span, l.spans, kind.getValue(l.device), "${s.nameOf(l.device)}, ${Say.kind(l.kind)}, ${l.spans.joinToString(", ") { "${clock(it.start)} to ${clock(it.end)}" }}") }
        val settled = key?.let { d.settled[it] }
        if (settled != null && d.devices.size > 1) {
            T("Counted", Type.small, Modifier.padding(top = 12.dp))
            androidx.compose.foundation.Canvas(Modifier.semantics { contentDescription = "Counted: " + settled.stretches.joinToString(", ") { "${clock(it.at)} to ${clock(it.until)} ${s.nameOf(it.device)}" } }.padding(top = 2.dp).fillMaxWidth().height(24.dp)) {
                fun x(t: Long) = ((t - d.span.start).toFloat() / (d.span.end - d.span.start)).coerceIn(0f, 1f) * size.width
                settled.stretches.forEach { stretch(x(it.at), x(it.until), 0f, size.height, kind[it.device] ?: Texture.SOLID, c.textHigh) }
            }
            settled.stretches.groupBy { it.why }.entries.sortedByDescending { it.value.sumOf { x -> x.until - x.at } }.map { Say.why(it.key) }.let { Mid(it.joinToString(" > "), modifier = Modifier.padding(top = 4.dp)) }
        }
        Clock(Modifier.padding(top = 4.dp))
    }
}


/** What moved, from what to what, since when. A tap says why. */
@Composable
fun ChangeLine(e: ChangeMark, act: Acts, named: Boolean = true) =
    Line(if (named) e.label else e.text, { act.go(Place.Days(e.from, e.until, e.mark)) }, hint = (if (named) e.text + "   " else "") + e.dates, value = e.reason ?: "Why?", go = false)

@Composable
fun LinkLine(l: ai.ebbflow.rhythm.LinkView, act: Acts) = Line(l.title, { act.go(Place.Link(l.a, l.b, l.lag)) }, hint = listOfNotNull(l.word, l.effect?.let { "$it per ${l.per}" }).joinToString("   "), lead = { Sureness(minOf(l.step.ordinal, 4)) }, go = false)

