package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.ui.theme.Radium
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceGraph
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.theme.LocalHyleColors

/** One line of the map: a signal several devices can tell, or everything only one source can. */
data class MapRow(val id: String, val label: String, val signals: List<String>, /** Source to how often it was used, 0 to 1. */ val from: Map<String, Float>, val settled: Boolean)

/** Who counts a signal that nothing else can: one of the person's apps, the headphones, or Ebbflow. */
private fun counter(key: String): String = when (key.substringBefore('.')) {
    "liftoff" -> "Liftoff"; "runout" -> "Runout"; "bocal" -> "Bocal"; "eeg" -> "MW75"; else -> "Ebbflow itself"
}

fun mapRows(state: RhythmState): List<MapRow> {
    val g = state.sourceGraph
    val settled = g.edges.filter { it.relation == SourceGraph.Relation.SETTLES }.map { it.to }
        .sortedWith(compareBy({ Signals.kindOf(it).category.ordinal }, { it }))
        .map { s -> MapRow(s, state.labelOf(s), listOf(s), g.behind(s).associate { it.from to share(it) }, true) }
    val plain = g.edges.filter { it.relation == SourceGraph.Relation.MEASURES && it.from.startsWith("via:") }.map { it.to }.distinct().sorted().groupBy(::counter)
        .toSortedMap().map { (who, keys) ->
            val names = keys.map(state::labelOf)
            MapRow("by:$who", if (names.size <= 2) names.joinToString(" and ") else "${names[0]}, ${names[1]} and ${names.size - 2} more", keys, mapOf("by:$who" to 1f), false)
        }
    return settled + plain
}

fun sourceName(state: RhythmState, id: String) = if (id.startsWith("by:")) id.removePrefix("by:") else state.names.of(id)

/**
 * Where the numbers come from: devices on the left, what they measure on the right, and before each signal
 * that more than one device records, the decider that settles which is believed. The thicker a line, the more
 * of the device's days were used. Touch either end to follow it.
 */
@Composable
fun SourceMap(state: RhythmState, focus: String?, onFocus: (String?) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalHyleColors.current
    val measurer = rememberTextMeasurer()
    val rows = remember(state) { mapRows(state) }
    // Each source sits level with the middle of what it feeds, which keeps lines from crossing more than they must.
    val sources = remember(rows) {
        rows.flatMap { it.from.keys }.distinct().sortedBy { s -> rows.withIndex().filter { s in it.value.from }.map { it.index }.average() }
    }
    val devices = remember(state) { state.names.devices.sorted() }
    if (rows.isEmpty()) return
    val rowDp = 38.dp
    fun follows(row: MapRow, source: String) = focus == null || focus == source || focus == row.id
    fun levels(rowH: Float): List<Float> {
        val want = sources.map { s -> rows.withIndex().filter { s in it.value.from }.map { (it.index + 0.5f) * rowH }.average().toFloat() }
        val gap = rowH * 1.15f; val out = want.toMutableList()
        for (i in 1 until out.size) out[i] = maxOf(out[i], out[i - 1] + gap)
        val over = (out.last() - (rows.size - 0.5f) * rowH).coerceAtLeast(0f)
        if (over > 0) { out[out.lastIndex] -= over; for (i in out.lastIndex - 1 downTo 0) out[i] = minOf(out[i], out[i + 1] - gap) }
        return out
    }

    Canvas(
        modifier.fillMaxWidth().height(rowDp * maxOf(rows.size.toFloat(), sources.size * 1.15f)).padding(horizontal = 20.dp)
            .semantics { contentDescription = rows.joinToString(". ") { r -> "${r.label} from ${r.from.keys.joinToString(" and ") { sourceName(state, it) }}" } }
            .pointerInput(rows, focus) {
                detectTapGestures { tap ->
                    val rowH = rowDp.toPx()
                    val hit = if (tap.x < size.width * 0.45f) levels(rowH).withIndex().minByOrNull { kotlin.math.abs(it.value - tap.y) }?.let { sources[it.index] }
                    else rows.getOrNull((tap.y / rowH).toInt())?.id
                    onFocus(hit?.takeIf { it != focus })
                }
            },
    ) {
        val rowH = rowDp.toPx(); val ys = levels(rowH)
        val swatch = 18.dp.toPx(); val nameAt = swatch + 8.dp.toPx(); val nameWidth = (size.width * 0.37f - nameAt).toInt()
        val mark = size.width * 0.6f; val r = 5.dp.toPx(); val labelAt = mark + 16.dp.toPx(); val labelWidth = (size.width - labelAt).toInt()

        sources.forEachIndexed { i, s ->
            val on = focus == null || focus == s || rows.any { it.id == focus && s in it.from }
            val ink = c.textHigh.copy(alpha = if (on) 0.95f else 0.3f)
            val name = measurer.measure(sourceName(state, s), TextStyle(fontSize = 13.sp, color = ink), maxLines = 2, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = nameWidth))
            val box = Rect(0f, ys[i] - 6.dp.toPx(), swatch, ys[i] + 6.dp.toPx())
            if (s in devices) texture(box, Texture.of(devices.indexOf(s)), ink.copy(alpha = ink.alpha * 0.85f))
            else drawRect(ink.copy(alpha = ink.alpha * 0.6f), box.topLeft, box.size, style = Stroke(1.dp.toPx()))
            drawText(name, topLeft = Offset(nameAt, ys[i] - name.size.height / 2f))
            val from = Offset(nameAt + name.size.width + 6.dp.toPx(), ys[i])
            rows.forEachIndexed { n, row ->
                val used = row.from[s] ?: return@forEachIndexed
                val to = Offset(if (row.from.size > 1) mark - r else labelAt - 6.dp.toPx(), (n + 0.5f) * rowH); val bend = (to.x - from.x) * 0.5f
                val path = Path().apply { moveTo(from.x, from.y); cubicTo(from.x + bend, from.y, to.x - bend, to.y, to.x, to.y) }
                val lit = follows(row, s)
                drawPath(path, (if (focus != null && lit) Radium else c.textHigh).copy(alpha = if (lit) 0.3f + 0.45f * used else 0.07f), style = Stroke((0.8f + 3.2f * used).dp.toPx(), cap = StrokeCap.Round))
            }
        }
        rows.forEachIndexed { n, row ->
            val on = focus == null || focus == row.id || focus in row.from.keys
            val at = Offset(mark, (n + 0.5f) * rowH)
            if (row.from.size > 1) {
                val tint = (if (focus != null && on) Radium else c.violet).copy(alpha = if (on) 1f else 0.25f); val w = 1.6.dp.toPx()
                drawLine(tint, Offset(at.x - r, at.y - r), at, w); drawLine(tint, Offset(at.x - r, at.y + r), at, w)
                drawLine(tint, at, Offset(labelAt - 5.dp.toPx(), at.y), w); drawCircle(tint, 2.6.dp.toPx(), at)
            }
            val label = measurer.measure(row.label, TextStyle(fontSize = 13.sp, color = c.textHigh.copy(alpha = if (on) 0.95f else 0.3f)), maxLines = 2, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = labelWidth))
            drawText(label, topLeft = Offset(labelAt, at.y - label.size.height / 2f))
        }
    }
}
