package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.MeasureRule
import ai.ebbflow.rhythm.Overlap
import ai.ebbflow.rhythm.Perspective
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.RulesPreview
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceGraph
import ai.ebbflow.rhythm.SourceRules
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * One signal: how its days are spread by weekday and by month with today on it, which devices it comes
 * from, and the rules that choose between them. A new rule shows what it would do to the last three
 * months before it is kept, and the way back to the default is always there.
 */
@Composable
fun SignalScreen(state: RhythmState, repo: RhythmRepository, key: String, onBack: () -> Unit, onDay: (LocalDate) -> Unit, onKeep: (SourceRules) -> Unit) {
    val c = LocalHyleColors.current
    val today = LocalDate.now()
    val unit = state.days.unit(key).let { u -> Signals.kindOf(key, u).unit.takeIf { it != "value" } ?: u }
    val dow = today.dayOfWeek
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Quiet("< Back", onBack, Modifier.padding(start = 12.dp, top = 12.dp))
            HyleTitle(state.labelOf(key))
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                val here = state.perspectives[key]
                here?.reading()?.let { Body(it + (here.upToHour?.let { h -> " by $h:00" } ?: "")) }
                Label("By weekday, last ${Perspective.WEEKS} weeks")
                val week = remember(state, key) { Perspective.byWeekday(state.days, key, today.minusDays(1)) }
                SpreadColumns(week, null, dow.value - 1, "Each weekday's days. " + week.joinToString { g -> g.label + " " + (g.spread?.let { "middle ${formatValue(it.median, unit)}" } ?: "${g.days.size} days") })
                Names(week.map { it.label }, dow.value - 1)
                val name = dow.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + "s"
                val months = remember(state, key) { Perspective.byMonth(state.days, key, today.minusDays(1), only = dow) }
                if (months.size > 1) {
                    Label("$name, month by month")
                    SpreadColumns(months, null, null, "$name in each month. " + months.joinToString { g -> "${g.label} ${g.days.size} days" })
                    Names(months.map { it.label }, null)
                }
                Text("Each dot is a day. The box holds the middle half of them, the thick line is the middle day.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (Resolver.settles(key)) item { Settling(state, repo, key, unit, onDay, onKeep) }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun Settling(state: RhythmState, repo: RhythmRepository, key: String, unit: String, onDay: (LocalDate) -> Unit, onKeep: (SourceRules) -> Unit) {
    val c = LocalHyleColors.current
    val group = Resolver.groupKey(key)
    var draft by remember(state.rules, key) { mutableStateOf(state.rules) }
    var preview by remember(state.rules, key) { mutableStateOf<List<RulesPreview>?>(null) }
    LaunchedEffect(draft) { preview = if (draft == state.rules) null else repo.preview(draft) }
    val measure = draft.measure(key)
    fun set(m: MeasureRule) { draft = draft.copy(measures = if (m == MeasureRule()) draft.measures - group else draft.measures + (group to m)) }

    val behind = state.sourceGraph.behind(key)
    // The order as it stands: what the person put first, then by kind, then the main device, then the one worn on more days.
    val devices = behind.map { it.from }.sortedWith(compareBy({ d -> measure.first.indexOf(d).let { if (it < 0) Int.MAX_VALUE else it } },
        { draft.order.indexOf(state.names.kindOf(it)) }, { if (it == draft.main) 0 else 1 }, { d -> -behind.first { it.from == d }.days }, { it }))

    Column(Modifier.padding(horizontal = 20.dp)) {
        Label("Where it comes from")
        SourceTree(state, key, behind)
        Text(Resolver.ruleOf(key).says, style = MaterialTheme.typography.bodySmall, color = c.textMid, modifier = Modifier.padding(top = 8.dp))
        Quiet("See it across a day >", { onDay(LocalDate.now().minusDays(1)) }, inset = false)

        if (devices.size > 1 || draft != state.rules || !state.rules.isDefaultFor(key)) {
            Label("Who is believed first")
            devices.filterNot { it in measure.leftOut }.forEachIndexed { i, d ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = MaterialTheme.typography.bodyMedium, color = c.textMid, modifier = Modifier.width(22.dp))
                    Text(state.names.of(d), style = MaterialTheme.typography.bodyLarge, color = c.textHigh, modifier = Modifier.weight(1f))
                    if (i > 0) Quiet("Move up", { val l = devices.filterNot { it in measure.leftOut }.toMutableList(); l.add(i - 1, l.removeAt(i)); set(measure.copy(first = l)) }, spoken = "Move ${state.names.of(d)} up")
                    Quiet("Leave out", { set(measure.copy(first = measure.first - d, leftOut = measure.leftOut + d)) }, spoken = "Leave out ${state.names.of(d)}")
                }
            }
            measure.leftOut.forEach { d ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${state.names.of(d)}, left out", style = MaterialTheme.typography.bodyMedium, color = c.textMid, modifier = Modifier.weight(1f).padding(start = 22.dp))
                    Quiet("Use again", { set(measure.copy(leftOut = measure.leftOut - d)) })
                }
            }
            Label("When two record at once")
            Row {
                Quiet("The first leads", { set(measure.copy(overlap = Overlap.LEAD)) }, on = measure.overlap == Overlap.LEAD, inset = false)
                // An average only means something for a level, such as heart rate.
                if (Signals.kindOf(group).rollup != DailyRollup.SUM) { Slash(); Quiet("Average", { set(measure.copy(overlap = Overlap.AVERAGE)) }, on = measure.overlap == Overlap.AVERAGE, inset = false) }
                Slash()
                Quiet("Show both", { set(measure.copy(overlap = Overlap.BOTH)) }, on = measure.overlap == Overlap.BOTH, inset = false)
            }
            if (draft != state.rules) {
                val p = preview
                Body(when {
                    p == null -> "Working out what this would change…"
                    p.none { it.changed > 0 } -> "This changes none of the last three months."
                    else -> p.filter { it.changed > 0 }.joinToString("\n") { "${state.labelOf(it.key)}: ${plural(it.changed, "day")} of ${it.days} would change. The middle day goes from ${formatValue(it.before, unitOf(state, it.key))} to ${formatValue(it.after, unitOf(state, it.key))}." }
                }, Modifier.padding(top = 10.dp, bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HyleButton("Keep this", { onKeep(draft) })
                    HyleButton("Undo", { draft = state.rules }, secondary = true)
                }
            } else if (!state.rules.isDefaultFor(key)) Quiet("Back to the default", { draft = state.rules.copy(measures = state.rules.measures - group) }, inset = false)
        }
    }
}

private fun unitOf(state: RhythmState, key: String) = Signals.kindOf(key, state.days.unit(key)).unit

/**
 * The part of the graph behind one number: apps pass on what devices measure, and the decider under them
 * settles which one is believed. The thicker the line, the more often that device was used.
 */
@Composable
fun SourceTree(state: RhythmState, key: String, behind: List<SourceGraph.Edge>) {
    val c = LocalHyleColors.current
    val apps = state.sourceGraph.edges.filter { it.relation == SourceGraph.Relation.DELIVERS }
    Column {
        behind.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(26.dp, 20.dp)) {
                    val led = share(e)
                    drawLine(c.textHigh.copy(alpha = 0.35f + 0.6f * led), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), (1f + 5f * led).dp.toPx())
                }
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(state.names.of(e.from), style = MaterialTheme.typography.bodyLarge, color = c.textHigh)
                    Text(buildString {
                        append("Recorded on ${plural(e.days, "day")}, used on ${e.used ?: e.days}")
                        val via = apps.filter { it.to == e.from }.map { state.names.of(it.from) }.filter { it != state.names.of(e.from) }
                        if (via.isNotEmpty()) append(", through ${via.joinToString(" and ")}")
                    }, style = MaterialTheme.typography.bodySmall, color = c.textMid)
                }
            }
        }
        val decider = state.sourceGraph.nodes.firstOrNull { it.id == SourceGraph.deciderOf(key) }
        if (decider?.rule != null) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(26.dp, 20.dp)) { deciderMark(Offset(size.width / 2, size.height / 2), 7.dp.toPx(), c.violet) }
            Text("Settled by: ${decider.rule!!.title.lowercase()}", style = MaterialTheme.typography.bodyMedium, color = c.textHigh, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/** How often a device was used, of the days it recorded. */
fun share(e: SourceGraph.Edge): Float = ((e.used ?: e.days).toFloat() / e.days.coerceAtLeast(1)).coerceIn(0f, 1f)

/** The decider's mark: two lines going in and one coming out. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.deciderMark(p: Offset, r: Float, color: androidx.compose.ui.graphics.Color) {
    val w = r * 0.28f
    drawLine(color, Offset(p.x - r, p.y - r), p, w); drawLine(color, Offset(p.x + r, p.y - r), p, w); drawLine(color, p, Offset(p.x, p.y + r), w)
    drawCircle(color, r * 0.36f, p)
}

@Composable
private fun Slash() = Text("/", style = MaterialTheme.typography.bodyMedium, color = LocalHyleColors.current.outline, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp))

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = LocalHyleColors.current.textMid, modifier = Modifier.padding(top = 22.dp, bottom = 6.dp))

@Composable
private fun Names(names: List<String>, on: Int?) = Row(Modifier.fillMaxWidth()) {
    val c = LocalHyleColors.current
    names.forEachIndexed { i, n -> Text(n, style = MaterialTheme.typography.labelSmall, color = if (on == null || on == i) c.textHigh else c.textMid,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f)) }
}
