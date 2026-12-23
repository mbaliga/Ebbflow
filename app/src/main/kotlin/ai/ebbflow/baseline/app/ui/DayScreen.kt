package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.ui.theme.Radium
import ai.ebbflow.rhythm.DayLines
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Span
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(CLOCK)

/**
 * One day across time. A line for each device shows when it was recording; under them the settled line
 * shows whose word was taken for each stretch, in that device's texture; under that, what the phone was
 * doing. Everything shares one clock, so the day reads from top to bottom. Tap a stretch for the reason.
 */
@Composable
fun DayScreen(state: RhythmState, repo: RhythmRepository, start: LocalDate, startKey: String?, onBack: () -> Unit, onSignal: (String) -> Unit) {
    val c = LocalHyleColors.current
    var day by remember { mutableStateOf(start) }
    var key by remember { mutableStateOf(startKey ?: SETTLED_FIRST.firstOrNull { it in state.resolved } ?: "steps") }
    var picked by remember { mutableStateOf<Resolved.Stretch?>(null) }
    var lines by remember { mutableStateOf<DayLines?>(null) }
    LaunchedEffect(day, key, state) { picked = null; lines = repo.lines(day, key) }
    val told = lines?.settled?.get(key)
    // The same texture for a device everywhere on the screen, whichever day is shown.
    val order = state.names.devices.sorted()
    fun texture(device: String) = Texture.of(order.indexOf(device).coerceAtLeast(0))

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Quiet("< Back", onBack, Modifier.padding(start = 12.dp, top = 12.dp))
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Quiet("<", { day = day.minusDays(1) }, spoken = "The day before")
                Text(dayTitle(day), style = MaterialTheme.typography.headlineSmall, color = c.textHigh)
                if (day.isBefore(LocalDate.now())) Quiet(">", { day = day.plusDays(1) }, spoken = "The day after") else Text("   ", Modifier.padding(12.dp))
            }
            val keys = (SETTLED_FIRST.filter { it in state.resolved } + state.resolved.keys.filterNot { it in SETTLED_FIRST }).distinct()
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                keys.forEachIndexed { i, k ->
                    if (i > 0) Text("/", style = MaterialTheme.typography.bodyMedium, color = c.outline, modifier = Modifier.padding(vertical = 10.dp))
                    Quiet(state.labelOf(k), { key = k }, on = k == key)
                }
            }
        }
        val l = lines ?: return@LazyColumn
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                if (l.devices.isEmpty() && told == null) Body("Nothing recorded ${state.labelOf(key).lowercase()} on this day.", mid = true)
                if (l.devices.isNotEmpty()) LaneTitle("Who was recording")
                l.devices.forEach { d ->
                    Lane(state.names.of(d.device), l.span, "${state.names.of(d.device)} recorded ${ranges(d.spans)}") {
                        d.spans.forEach { s -> texture(block(s, l.span), texture(d.device), c.textHigh.copy(alpha = 0.8f)) }
                    }
                }
                if (told != null) {
                    Spacer(Modifier.height(14.dp))
                    LaneTitle("Whose word was taken")
                    Lane("${state.labelOf(key)}  ${formatValue(told.value, told.unit)}", l.span,
                        told.stretches.joinToString("; ") { "${clock(it.at)} to ${clock(it.until)} from ${state.names.inline(it.device)}, ${it.why.says}" },
                        onTap = { ms -> picked = told.stretches.minByOrNull { s -> if (ms in s.at..s.until) 0L else minOf(kotlin.math.abs(ms - s.at), kotlin.math.abs(ms - s.until)) }.takeIf { it != picked } },
                    ) {
                        told.stretches.forEach { s ->
                            val r = block(Span(s.at, s.until), l.span)
                            texture(r, texture(s.device), Radium.copy(alpha = if (picked == null || picked == s) 0.95f else 0.35f))
                        }
                    }
                    told.hours.takeIf { it.isNotEmpty() }?.let { hours ->
                        val top = hours.filterNotNull().maxOrNull()?.takeIf { it > 0 } ?: 1.0
                        Canvas(Modifier.fillMaxWidth().height(44.dp).padding(top = 6.dp)) {
                            val w = size.width / 24
                            hours.forEachIndexed { h, v -> if (v != null && v > 0) {
                                val tall = (v / top * size.height).toFloat()
                                drawRect(c.textHigh.copy(alpha = 0.55f), Offset(h * w + 1.dp.toPx(), size.height - tall), Size(w - 2.dp.toPx(), tall))
                            } }
                        }
                    }
                }
                Hours()
                Reason(state, told, picked, key, day, repo, onSignal)
                if (l.phone.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    LaneTitle("The phone itself")
                    l.phone.forEach { p ->
                        Lane(state.labelOf(p.key) + if (p.looked) "  ~" else "", l.span, "${state.labelOf(p.key)} ${ranges(p.spans)}") {
                            p.spans.forEach { s -> texture(block(s, l.span), if (p.looked) Texture.LINES else Texture.SOLID, c.textHigh.copy(alpha = 0.65f)) }
                        }
                    }
                    Hours()
                    if (l.phone.any { it.looked }) Text("~ looked up about every 15 minutes, because Android keeps no log of it. Edges can be off by a few minutes.",
                        style = MaterialTheme.typography.bodySmall, color = c.textMid, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Spacer(Modifier.height(80.dp))
        }
    }
}

/** What the settled value rests on, and the way from here to the rule and to the graph. */
@Composable
private fun Reason(state: RhythmState, told: Resolved?, picked: Resolved.Stretch?, key: String, day: LocalDate, repo: RhythmRepository, onSignal: (String) -> Unit) {
    val c = LocalHyleColors.current
    if (told == null) return
    Column(Modifier.padding(top = 12.dp)) {
        if (picked != null) Body("${clock(picked.at)} to ${clock(picked.until)}: ${state.names.inline(picked.device)}, because ${picked.why.says}.")
        else told.explain(state.names::inline) { formatValue(it, told.unit) }.forEach { Body(it, Modifier.padding(bottom = 2.dp)) }
        Text(certainty(told), style = MaterialTheme.typography.bodySmall, color = c.textMid, modifier = Modifier.padding(top = 4.dp))
        if (key == "steps") {
            var own by remember(day) { mutableStateOf<Long?>(null) }
            LaunchedEffect(day) { own = repo.healthConnectSteps(day) }
            own?.let { Text("Health Connect's own total for the day: ${"%,d".format(it)}.", style = MaterialTheme.typography.bodySmall, color = c.textMid) }
        }
        Quiet("How ${state.labelOf(key).lowercase()} is settled >", { onSignal(key) }, Modifier.padding(top = 2.dp), inset = false)
    }
}

fun certainty(r: Resolved): String = when (r.certainty) {
    ai.ebbflow.rhythm.Certainty.AGREED -> "Two devices recorded the same time and agree."
    ai.ebbflow.rhythm.Certainty.ONE_SOURCE -> "Only one device recorded each stretch, so nothing could be checked against another."
    ai.ebbflow.rhythm.Certainty.ESTIMATED -> "Less certain: part of it is worked out from a longer total."
    ai.ebbflow.rhythm.Certainty.DISPUTED -> "Less certain: devices that recorded the same time differ by a lot."
}

private val SETTLED_FIRST = listOf("steps", "hr", "sleep.minutes", "exercise.minutes")

private fun dayTitle(day: LocalDate): String = when (day) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${day.dayOfMonth} ${day.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"
}

private fun ranges(spans: List<Span>): String = spans.joinToString(", ") { "${clock(it.start)} to ${clock(it.end)}" }

@Composable
private fun LaneTitle(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = LocalHyleColors.current.textMid, modifier = Modifier.padding(bottom = 4.dp))

/** One line across the day: its name above, a hairline for the whole day, and what happened on it. */
@Composable
private fun Lane(name: String, day: Span, spoken: String, onTap: ((Long) -> Unit)? = null, draw: LaneScope.() -> Unit) {
    val c = LocalHyleColors.current
    Text(name, style = MaterialTheme.typography.bodySmall, color = c.textHigh, modifier = Modifier.padding(top = 8.dp))
    Canvas(
        Modifier.fillMaxWidth().height(20.dp).semantics { contentDescription = spoken }
            .then(if (onTap == null) Modifier else Modifier.pointerInput(day, spoken) { detectTapGestures { p -> onTap(day.start + (p.x / size.width * day.length).toLong()) } }),
    ) {
        drawLine(c.outline, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        LaneScope(this).draw()
    }
}

private class LaneScope(private val on: androidx.compose.ui.graphics.drawscope.DrawScope) {
    fun block(s: Span, day: Span): Rect = with(on) {
        val a = (s.start - day.start).toFloat() / day.length * size.width
        val b = (s.end - day.start).toFloat() / day.length * size.width
        Rect(a, 3.dp.toPx(), maxOf(b, a + 2.dp.toPx()), size.height - 3.dp.toPx())
    }
    fun texture(r: Rect, t: Texture, color: androidx.compose.ui.graphics.Color) = with(on) { texture(r, t, color) }
}

@Composable
private fun Hours() = Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
    listOf("0", "6", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = LocalHyleColors.current.textMid) }
}

/** A word that can be tapped. The one that is on is underlined, so it does not rest on colour. */
@Composable
fun Quiet(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, inset: Boolean = true, spoken: String? = null) {
    val c = LocalHyleColors.current
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = if (on) c.textHigh else c.violet,
        textDecoration = if (on) TextDecoration.Underline else null,
        modifier = modifier.clickable(onClickLabel = spoken, onClick = onClick).then(if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken })
            .padding(horizontal = if (inset) 8.dp else 0.dp, vertical = 10.dp),
    )
}
