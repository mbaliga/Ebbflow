package ai.ebbflow.baseline.app.ui.kit

import ai.ebbflow.rhythm.BoxCol
import ai.ebbflow.rhythm.Cell
import ai.ebbflow.rhythm.CellMap
import ai.ebbflow.rhythm.CellShape
import ai.ebbflow.rhythm.Dot
import ai.ebbflow.rhythm.MarkSpan
import ai.ebbflow.rhythm.Span
import ai.ebbflow.rhythm.Strip
import ai.ebbflow.rhythm.Trace
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.theme.HyleColors
import kotlin.math.abs
import kotlin.math.max

/** Days like this one, a cell each; the box is the middle half; the lit cell is the day in hand. */
@Composable
fun StripPlot(s: Strip, modifier: Modifier = Modifier, tall: Dp = 30.dp) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(tall).clearAndSetSemantics {}) {
        val r = 3.1.dp.toPx(); val pad = 9.dp.toPx(); val y = size.height / 2
        fun x(v: Double) = pad + s.x(v) * (size.width - 2 * pad)
        s.box?.let { b ->
            val h = size.height * .56f; val k = h * .2f; val a = x(b.q1); val z = max(x(b.q3), a + 6.dp.toPx())
            hair(Offset(x(b.low), y), Offset(a, y), c.textMid); hair(Offset(z, y), Offset(x(b.high), y), c.textMid)
            val p = cellPath(floatArrayOf(a + k, y - h / 2, z + k, y - h / 2, z - k, y + h / 2, a - k, y + h / 2), .24f)
            texture(p, Texture.HATCH, c.textMid.copy(alpha = .5f), .22f)
            hair(Offset(x(b.mid) + k * .8f, y - h / 2), Offset(x(b.mid) - k * .8f, y + h / 2), c.textHigh, 2.2f)
        }
        // Days that fall on one spot step apart, so each stays a day.
        val rows = HashMap<Int, Int>(); val step = r * 1.9f; val most = ((size.height / 2 - r) / (step * .62f)).toInt().coerceAtLeast(1)
        s.dots.forEach { d ->
            val cx = x(d.v); val slot = (cx / step).toInt(); val n = rows.getOrElse(slot) { 0 }; rows[slot] = n + 1
            val off = ((n + 1) / 2).coerceAtMost(most) * (if (n % 2 == 0) 1 else -1) * step * .62f
            cell(Offset(cx, y + off), r, c.textHigh.copy(alpha = if (s.box == null) .8f else .42f))
        }
        s.at?.let { lit(Offset(x(it), y), 5.4.dp.toPx(), c) }
    }
}

/** A signal over weeks: a cell a day, the usual range as it was then, marked days behind, and changes as steps. */
@Composable
fun TracePlot(t: Trace, marks: List<MarkSpan>, from: Long, modifier: Modifier = Modifier, tall: Dp = 64.dp, picked: Long? = null) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(tall).semantics { contentDescription = t.aloud }) {
        val n = t.days.size; val w = size.width / n; val pad = 5.dp.toPx()
        fun x(i: Int) = (i + .5f) * w
        fun y(v: Double) = size.height - pad - ((v - t.lo) / (t.hi - t.lo)).coerceIn(0.0, 1.0).toFloat() * (size.height - 2 * pad)
        marks.forEach { m -> val a = (m.from - from).toInt().coerceAtLeast(0); val b = (m.until - from).toInt().coerceAtMost(n - 1); if (b >= a) texture(Rect(a * w, 0f, (b + 1) * w, size.height), Texture.HATCH, c.textMid.copy(alpha = .38f), .2f) }
        // The usual range, drawn as one soft body.
        var i = 0
        while (i < n) {
            if (t.low[i] == null) { i++; continue }
            var j = i; while (j + 1 < n && t.low[j + 1] != null) j++
            if (j > i) {
                val p = Path(); p.moveTo(x(i), y(t.high[i]!!)); for (k in i + 1..j) p.lineTo(x(k), y(t.high[k]!!)); for (k in j downTo i) p.lineTo(x(k), y(t.low[k]!!)); p.close()
                drawPath(p, c.textMid.copy(alpha = if (c.dark) .2f else .16f))
            }
            i = j + 1
        }
        val r = minOf(w * .46f, 2.7.dp.toPx())
        t.days.forEachIndexed { k, v -> if (v != null) { val lo = t.low[k]; val hi = t.high[k]; val out = lo != null && hi != null && (v < lo || v > hi); cell(Offset(x(k), y(v)), if (out) r * 1.15f else r, c.textHigh.copy(alpha = if (out) 1f else .5f)) } }
        t.changes.forEach { e ->
            val a = (e.from - from).toInt().coerceIn(0, n - 1); val b = (e.until - from).toInt().coerceIn(a, n - 1); val col = if (c.dark) Radium else c.textHigh
            hair(Offset(x(a), y(e.before)), Offset(x(a), y(e.after)), col, 1.6f); hair(Offset(x(a), y(e.after)), Offset(x(b) + w / 2, y(e.after)), col, 2.4f)
        }
        picked?.let { d -> val k = (d - from).toInt(); if (k in 0 until n) t.days[k]?.let { v -> lit(Offset(x(k), y(v)), 4.6.dp.toPx(), c) } }
    }
}

/** Upright boxes beside each other: months, or the days of the week. */
@Composable
fun BoxColumns(cols: List<BoxCol>, lo: Double, hi: Double, aloud: String, modifier: Modifier = Modifier, at: Double? = null, atIn: Int? = null, tall: Dp = 168.dp) {
    val c = hyle(); val m = rememberTextMeasurer(); val style = Type.small.copy(color = c.textMid)
    Canvas(modifier.fillMaxWidth().height(tall).semantics { contentDescription = aloud }) {
        val foot = m.measure("Mon", style).size.height + 6.dp.toPx(); val body = size.height - foot; val w = size.width / cols.size; val pad = 8.dp.toPx(); val short = m.measure("Mon", style).size.width > w * .96f
        fun y(v: Double) = body - pad - ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat() * (body - 2 * pad)
        cols.forEachIndexed { i, g ->
            val cx = w * (i + .5f); val half = minOf(w * .3f, 15.dp.toPx()); val now = atIn == null || i == atIn; val ink = if (now) c.textHigh else c.textMid
            g.box?.let { b ->
                hair(Offset(cx, y(b.low)), Offset(cx, y(b.q1)), ink); hair(Offset(cx, y(b.q3)), Offset(cx, y(b.high)), ink)
                val top = y(b.q3); val low = max(y(b.q1), top + 5.dp.toPx()); val k = minOf((low - top) * .12f, 3.dp.toPx())
                texture(cellPath(floatArrayOf(cx - half, top + k, cx + half, top - k, cx + half, low - k, cx - half, low + k), .22f), if (now) Texture.HATCH else Texture.DOTS, ink.copy(alpha = .5f), .22f)
                hair(Offset(cx - half, y(b.mid)), Offset(cx + half, y(b.mid)), ink, 2.4f)
            }
            val r = 2.3.dp.toPx(); val seen = HashMap<Int, Int>()
            g.dots.forEach { d -> val yy = y(d.v); val slot = (yy / (r * 1.8f)).toInt(); val n = seen.getOrElse(slot) { 0 }; seen[slot] = n + 1; cell(Offset(cx + ((n + 1) / 2) * (if (n % 2 == 0) 1 else -1) * r * 1.7f, yy), r, ink.copy(alpha = if (g.box == null) .85f else .4f)) }
            if (at != null && i == atIn) lit(Offset(cx, y(at)), 5.dp.toPx(), c)
            label(m, if (short) g.label.take(1) else g.label, Offset(cx, size.height - foot + 6.dp.toPx()), style.copy(color = if (atIn == i) c.textHigh else c.textMid), w)
        }
    }
}

/** Text in a drawing, centred on a spot and never wider than its room. */
fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, style: TextStyle, room: Float, lines: Int = 1, middle: Boolean = false): Float {
    val l = m.measure(text, style.copy(textAlign = TextAlign.Center), overflow = TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(1)))
    drawText(l, topLeft = Offset(at.x - l.size.width / 2f, if (middle) at.y - l.size.height / 2f else at.y)); return l.size.height.toFloat()
}

/** Hour by hour: this day in front of the usual one. */
@Composable
fun HoursPlot(here: List<Float?>, usual: List<Float?>, level: Boolean, aloud: String, modifier: Modifier = Modifier) {
    val c = hyle(); val m = rememberTextMeasurer(); val style = Type.small.copy(color = c.textMid)
    Canvas(modifier.fillMaxWidth().height(104.dp).semantics { contentDescription = aloud }) {
        val foot = m.measure("0", style).size.height + 6.dp.toPx(); val body = size.height - foot; val w = size.width / 24
        fun y(v: Float) = body - 4.dp.toPx() - v * (body - 8.dp.toPx())
        if (level) {
            fun line(l: List<Float?>): Path { val p = Path(); var pen = false; l.forEachIndexed { i, v -> if (v == null) pen = false else { if (pen) p.lineTo((i + .5f) * w, y(v)) else p.moveTo((i + .5f) * w, y(v)); pen = true } }; return p }
            drawPath(line(usual), c.textMid.copy(alpha = .5f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)); drawPath(line(here), c.textHigh, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        } else for (i in 0 until 24) {
            usual.getOrNull(i)?.takeIf { it > 0.01f }?.let { texture(Rect(i * w + w * .08f, y(it), (i + 1) * w - w * .08f, body), Texture.HATCH, c.textMid.copy(alpha = .55f), .2f) }
            here.getOrNull(i)?.takeIf { it > 0.01f }?.let { drawRect(c.textHigh, Offset(i * w + w * .3f, y(it)), androidx.compose.ui.geometry.Size(w * .4f, body - y(it))) }
        }
        listOf(0, 6, 12, 18).forEach { h -> val l = m.measure(ai.ebbflow.rhythm.Say.clock(h * 60), style); drawText(l, topLeft = Offset(h * w, size.height - foot + 6.dp.toPx())) }
    }
}

/** Seven cells that share walls: a week of a habit. Full: it happened. Empty: it did not. Faint: not yet, or nobody knows. */
@Composable
fun WeekCells(cells: List<Cell>, today: Int, label: String, texts: List<String?>, enabled: Boolean, onTap: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = hyle(); val names = remember7()
    Box(modifier.fillMaxWidth().height(48.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width / 7; val top = 5.dp.toPx(); val low = size.height - 5.dp.toPx(); val lean = w * .13f; val gap = 1.6.dp.toPx()
            for (i in 0..6) {
                // Walls lean one way and then the other, like cells in a leaf.
                val a = i * w + if (i == 0) 0f else (if (i % 2 == 0) lean else -lean); val z = (i + 1) * w + if (i == 6) 0f else (if (i % 2 == 0) -lean else lean)
                val a2 = i * w - if (i == 0) 0f else (if (i % 2 == 0) lean else -lean); val z2 = (i + 1) * w - if (i == 6) 0f else (if (i % 2 == 0) -lean else lean)
                val p = cellPath(floatArrayOf(a + gap, top, z - gap, top, z2 - gap, low, a2 + gap, low), .26f)
                when (cells[i]) {
                    Cell.DONE -> { texture(p, Texture.SOLID, if (i == today && c.dark) Radium else c.textHigh.copy(alpha = .88f)) }
                    Cell.MISSED -> drawPath(p, c.textMid.copy(alpha = .9f), style = Stroke(1.2.dp.toPx()))
                    Cell.UNKNOWN -> { texture(p, Texture.DOTS, c.textMid.copy(alpha = .35f), 0f); drawPath(p, (if (i == today) c.textHigh else c.textMid).copy(alpha = if (i == today) 1f else .5f), style = Stroke((if (i == today) 1.8f else 1f).dp.toPx())) }
                    Cell.AHEAD -> drawPath(p, c.textMid.copy(alpha = .3f), style = Stroke(1.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxSize()) {
            for (i in 0..6) {
                val word = when (cells[i]) { Cell.DONE -> texts[i] ?: "done"; Cell.MISSED -> "not done"; Cell.UNKNOWN -> "nothing yet"; Cell.AHEAD -> "ahead" }
                Box(Modifier.weight(1f).fillMaxSize().then(if (enabled && cells[i] != Cell.AHEAD) Modifier.clickable(role = Role.Button) { onTap(i) } else Modifier).semantics { contentDescription = "$label, ${names[i]}, $word" })
            }
        }
    }
}

@Composable private fun remember7(): List<String> = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/** One device's line across a day, or a state of the phone. */
@Composable
fun Lane(day: Span, spans: List<Span>, kind: Texture, aloud: String, modifier: Modifier = Modifier, tall: Dp = 18.dp, faint: Boolean = false) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(tall).semantics { contentDescription = aloud }) {
        fun x(t: Long) = ((t - day.start).toFloat() / (day.end - day.start)) * size.width
        hair(Offset(0f, size.height / 2), Offset(size.width, size.height / 2), c.textMid.copy(alpha = .25f), 1f)
        spans.forEach { stretch(x(it.start), x(it.end), 2.dp.toPx(), size.height - 4.dp.toPx(), kind, (if (faint) c.textMid else c.textHigh).copy(alpha = .9f)) }
    }
}

/** Hours under the lanes. */
@Composable
fun Clock(modifier: Modifier = Modifier) {
    val c = hyle(); val m = rememberTextMeasurer(); val style = Type.small.copy(color = c.textMid)
    Canvas(modifier.fillMaxWidth().height(22.dp).clearAndSetSemantics {}) {
        val wide = m.measure(ai.ebbflow.rhythm.Say.clock(0), style).size.width
        (if (wide * 5.6f < size.width) listOf(0, 6, 12, 18, 24) else listOf(0, 12, 24)).forEach { h -> val l = m.measure(ai.ebbflow.rhythm.Say.clock(h * 60), style); drawText(l, topLeft = Offset((h / 24f * size.width - l.size.width / 2f).coerceIn(0f, size.width - l.size.width), 2.dp.toPx())) }
    }
}

/** A thing on the map, as it is to be drawn. */
class Tissue(val id: String, val label: String, val kind: Texture, /** 0 to 1. */ val strength: Float, val alive: Boolean, val aloud: String)
class Thread(val a: String, val b: String, /** 1 to 5: how sure. */ val weight: Int, val up: Boolean)

/** The living map: cells that share walls. What is picked lights up with everything joined to it. */
@Composable
fun TissueMap(map: CellMap, things: Map<String, Tissue>, threads: List<Thread>, picked: String?, onPick: (String?) -> Unit, aloud: String, modifier: Modifier = Modifier) {
    val c = hyle(); val m = rememberTextMeasurer(cacheSize = 64)
    val near = threads.filter { it.a == picked || it.b == picked }.associateBy { if (it.a == picked) it.b else it.a }
    Canvas(modifier.fillMaxWidth().aspectRatio(1f / map.tall).semantics { contentDescription = aloud }.pointerInput(map, picked) { detectTapGestures { p -> val hit = map.at(p.x / size.width, p.y / size.width); onPick(if (hit == picked) null else hit) } }) {
        val s = size.width
        map.cells.forEach { cell ->
            val t = things[cell.id] ?: return@forEach
            val p = cellPath(FloatArray(cell.corners.size) { cell.corners[it] * s }, .3f, inset = 1.7.dp.toPx())
            val on = cell.id == picked; val joined = near[cell.id]; val dim = !t.alive || (picked != null && !on && joined == null)
            val ink = c.textHigh.copy(alpha = if (dim) .16f else .34f + .3f * t.strength)
            when {
                on -> { drawPath(p, if (c.dark) Radium else c.textHigh) }
                else -> { if (t.alive) texture(p, t.kind, ink, .28f); drawPath(p, (if (joined != null) (if (c.dark) Radium else c.textHigh) else c.textHigh).copy(alpha = if (dim) .22f else if (joined != null) 1f else .55f), style = Stroke((if (joined != null) 1f + joined.weight * .55f else 1f).dp.toPx())) }
            }
            if (!t.alive && !on) return@forEach
            // Texture keeps to the wall, as in a plant cell; the clear middle holds the name.
            if (!on) drawPath(cellPath(FloatArray(cell.corners.size) { k -> val mid = if (k % 2 == 0) cell.x else cell.y; (mid + (cell.corners[k] - mid) * .8f) * s }, .42f), c.ink.copy(alpha = .92f))
            name(m, t.label, cell, s, if (on) c.ink else if (dim) c.textMid.copy(alpha = .7f) else c.textHigh)
        }
    }
}

/** A name inside its cell, in the largest size that fits without breaking a word. The list under the map has every name in full. */
private fun DrawScope.name(m: TextMeasurer, text: String, cell: CellShape, s: Float, color: Color) {
    val n = cell.corners.size / 2
    fun side(y: Float): Pair<Float, Float>? {
        var l = Float.MAX_VALUE; var r = -Float.MAX_VALUE
        for (i in 0 until n) { val x0 = cell.corners[2 * i]; val y0 = cell.corners[2 * i + 1]; val k = (i + 1) % n; val x1 = cell.corners[2 * k]; val y1 = cell.corners[2 * k + 1]; if ((y0 <= y) != (y1 <= y)) { val x = x0 + (x1 - x0) * (y - y0) / (y1 - y0); l = minOf(l, x); r = maxOf(r, x) } }
        return if (r > l) l * s to r * s else null
    }
    val pad = 5.dp.toPx(); val calm = minOf(fontScale, 1.3f) / fontScale; val ys = (0 until n).map { cell.corners[2 * it + 1] }; val tall = ys.max() - ys.min()
    for (size in floatArrayOf(13f, 12f, 11f, 10f)) {
        val style = Type.small.copy(color = color, textAlign = TextAlign.Center, fontSize = (size * calm).sp, lineHeight = (size * 1.2f * calm).sp)
        val word = text.split(' ').maxOf { m.measure(it, style).size.width }
        for (shift in floatArrayOf(0f, -.1f, .1f, -.2f, .2f)) {
            val y0 = cell.y + shift * tall; val (left, right) = side(y0) ?: continue; val cx = (left + right) / 2; val cy = y0 * s; val most = right - left - 2 * pad
            if (word > most) continue
            for (wide in listOf(word.toFloat(), (word + most) / 2, most)) {
                val l = m.measure(text, style, constraints = Constraints(maxWidth = kotlin.math.ceil(wide).toInt() + 1)); val w = l.size.width / 2f; val h = l.size.height / 2f
                val fits = listOf(cy - h, cy + h).all { y -> side(y / s)?.let { cx - w >= it.first + pad * .4f && cx + w <= it.second - pad * .4f } == true }
                if (fits) { drawText(l, topLeft = Offset(cx - w, cy - h)); return }
            }
        }
    }
}

/** The months of the graph, one cell each. */
@Composable
fun MonthSlider(labels: List<String>, at: Int, onMove: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (labels.size < 2) return
    val c = hyle(); val m = rememberTextMeasurer(); val style = Type.small.copy(color = c.textMid)
    Box(modifier.fillMaxWidth().height(52.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width / labels.size
            labels.forEachIndexed { i, l ->
                val on = i == at; val cx = (i + .5f) * w
                if (on) lit(Offset(cx, 14.dp.toPx()), 5.dp.toPx(), c) else cell(Offset(cx, 14.dp.toPx()), 3.4.dp.toPx(), c.textMid)
                if (on || labels.size <= 7 || i % 2 == labels.size % 2) label(m, l.take(3), Offset(cx, 28.dp.toPx()), style.copy(color = if (on) c.textHigh else c.textMid), w)
            }
        }
        Row(Modifier.fillMaxSize()) { labels.forEachIndexed { i, l -> Box(Modifier.weight(1f).fillMaxSize().clickable(role = Role.Tab) { onMove(i) }.semantics { contentDescription = l + if (i == at) ", shown" else "" }) } }
    }
}

/** How often a habit happened in each of the last weeks: a column of cells a week. */
@Composable
fun Steady(weeks: List<Int>, goal: Int?, aloud: String, modifier: Modifier = Modifier) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(74.dp).semantics { contentDescription = aloud }) {
        val w = size.width / weeks.size; val h = size.height / 7; val r = minOf(w, h) * .4f
        weeks.forEachIndexed { i, n -> for (k in 0 until 7) { val at = Offset((i + .5f) * w, size.height - (k + .5f) * h); if (k < n) cell(at, r, c.textHigh.copy(alpha = if (goal != null && k >= goal) .5f else .9f)) else if (goal == null || k < goal) drawPath(cellAt(at, r * .8f), c.textMid.copy(alpha = .35f), style = Stroke(.8.dp.toPx())) } }
    }
}

/** How sure, as cells filled from the left. The word stands beside it. */
@Composable
fun Sureness(step: Int, modifier: Modifier = Modifier) {
    val c = hyle()
    Canvas(modifier.height(12.dp).then(Modifier.aspectRatio(4.4f)).clearAndSetSemantics {}) {
        for (i in 0 until 4) { val at = Offset(size.width * (i + .5f) / 4, size.height / 2); if (i < step) cell(at, size.height * .4f, c.textHigh) else drawPath(cellAt(at, size.height * .36f), c.textMid.copy(alpha = .7f), style = Stroke(1.dp.toPx())) }
    }
}

/** An effect and its likely range, around nothing. */
@Composable
fun EffectPlot(effect: Double, low: Double, high: Double, aloud: String, modifier: Modifier = Modifier) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = aloud }) {
        val reach = max(abs(low), abs(high)) * 1.15; val y = size.height / 2
        fun x(v: Double) = ((v / reach + 1) / 2).toFloat() * size.width
        hair(Offset(x(0.0), 4.dp.toPx()), Offset(x(0.0), size.height - 4.dp.toPx()), c.textMid)
        stretch(minOf(x(low), x(high)), maxOf(x(low), x(high)), y - 8.dp.toPx(), 16.dp.toPx(), Texture.HATCH, c.textMid, .2f); lit(Offset(x(effect), y), 5.4.dp.toPx(), c)
    }
}

/** Every day of a test on two lines: with the change, and without. */
@Composable
fun TestPlot(with: List<Dot>, without: List<Dot>, s: Strip, modifier: Modifier = Modifier) {
    val c = hyle()
    Canvas(modifier.fillMaxWidth().height(76.dp).clearAndSetSemantics {}) {
        val pad = 8.dp.toPx(); fun x(v: Double) = pad + s.x(v) * (size.width - 2 * pad)
        listOf(with to 20.dp.toPx(), without to 56.dp.toPx()).forEachIndexed { k, (d, y) ->
            val seen = HashMap<Int, Int>(); val r = 3.4.dp.toPx()
            d.forEach { val cx = x(it.v); val slot = (cx / (r * 1.9f)).toInt(); val n = seen.getOrElse(slot) { 0 }; seen[slot] = n + 1; val at = Offset(cx, y + ((n + 1) / 2) * (if (n % 2 == 0) 1 else -1) * r * 1.3f); if (k == 0) cell(at, r, c.textHigh.copy(alpha = .8f)) else drawPath(cellAt(at, r), c.textHigh.copy(alpha = .8f), style = Stroke(1.2.dp.toPx())) }
            if (d.isNotEmpty()) { val mid = x(d.map { it.v }.average()); hair(Offset(mid, y - 15.dp.toPx()), Offset(mid, y + 15.dp.toPx()), if (k == 0 && c.dark) Radium else c.textHigh, 2.4f) }
        }
    }
}
