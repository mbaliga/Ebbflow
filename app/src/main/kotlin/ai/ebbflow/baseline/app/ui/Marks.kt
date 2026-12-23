package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ui.theme.Radium
import ai.ebbflow.rhythm.DayGroup
import ai.ebbflow.rhythm.Spread
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.theme.LocalHyleColors

/** viz-kit's textures, in its order. Sources are told apart by these, so nothing rests on seeing a hue. */
enum class Texture { SOLID, HATCH, DOTS, CROSS, LINES, CHECKS;
    companion object { fun of(i: Int) = entries[i.mod(entries.size)] }
}

fun DrawScope.texture(rect: Rect, kind: Texture, color: Color) {
    if (rect.width <= 0f || rect.height <= 0f) return
    val gap = 5.dp.toPx(); val thin = 1.2.dp.toPx()
    clipRect(rect.left, rect.top, rect.right, rect.bottom) {
        if (kind != Texture.SOLID) drawRect(color.copy(alpha = color.alpha * 0.16f), rect.topLeft, rect.size)
        when (kind) {
            Texture.SOLID -> drawRect(color, rect.topLeft, rect.size)
            Texture.HATCH, Texture.CROSS -> {
                var x = rect.left - rect.height
                while (x < rect.right) {
                    drawLine(color, Offset(x, rect.bottom), Offset(x + rect.height, rect.top), thin)
                    if (kind == Texture.CROSS) drawLine(color, Offset(x, rect.top), Offset(x + rect.height, rect.bottom), thin)
                    x += gap
                }
            }
            Texture.DOTS -> {
                var x = rect.left + gap / 2; var odd = false
                while (x < rect.right) {
                    var y = rect.top + if (odd) gap else gap / 2
                    while (y < rect.bottom) { drawCircle(color, 1.1.dp.toPx(), Offset(x, y)); y += gap }
                    x += gap * 0.7f; odd = !odd
                }
            }
            Texture.LINES -> { var y = rect.top + gap / 3; while (y < rect.bottom) { drawLine(color, Offset(rect.left, y), Offset(rect.right, y), thin); y += gap * 0.7f } }
            Texture.CHECKS -> {
                val c = gap * 0.7f; var x = rect.left; var i = 0
                while (x < rect.right) { var y = rect.top + if (i % 2 == 0) 0f else c; while (y < rect.bottom) { drawRect(color, Offset(x, y), Size(c, c)); y += 2 * c }; x += c; i++ }
            }
        }
    }
}

/**
 * How a set of days is spread out, with [today] on it: the box is the middle half of the days, the line in
 * it the middle day, the whiskers the usual reach, and days beyond them stand alone. With few days there is
 * no box, only the days themselves.
 */
@Composable
fun SpreadBar(days: DayGroup, today: Double?, describe: String, modifier: Modifier = Modifier, low: Double? = null, high: Double? = null) {
    val c = LocalHyleColors.current
    Canvas(modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = describe }) {
        val values = days.days.map { it.second }
        val all = values + listOfNotNull(today, low, high)
        if (all.isEmpty()) return@Canvas
        val lo = all.min(); val hi = all.max(); val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 8.dp.toPx()
        fun x(v: Double) = pad + ((v - lo) / span * (size.width - 2 * pad)).toFloat()
        val mid = size.height / 2
        days.spread?.let { spread(it, mid, 9.dp.toPx(), ::x, c.textHigh.copy(alpha = 0.75f)) }
        val faint = if (days.spread == null) 0.8f else 0.28f
        values.forEach { drawCircle(c.textHigh.copy(alpha = faint), 2.dp.toPx(), Offset(x(it), mid)) }
        if (today != null) {
            drawCircle(Radium.copy(alpha = 0.25f), 10.dp.toPx(), Offset(x(today), mid))
            drawCircle(c.ink, 6.dp.toPx(), Offset(x(today), mid)); drawCircle(Radium, 5.dp.toPx(), Offset(x(today), mid))
        }
    }
}

private fun DrawScope.spread(s: Spread, mid: Float, half: Float, x: (Double) -> Float, color: Color) {
    val line = 1.3.dp.toPx()
    drawLine(color, Offset(x(s.whiskerLow), mid), Offset(x(s.q1), mid), line)
    drawLine(color, Offset(x(s.q3), mid), Offset(x(s.whiskerHigh), mid), line)
    listOf(s.whiskerLow, s.whiskerHigh).forEach { drawLine(color, Offset(x(it), mid - half / 2), Offset(x(it), mid + half / 2), line) }
    val box = Rect(x(s.q1), mid - half, maxOf(x(s.q3), x(s.q1) + line), mid + half)
    texture(box, Texture.HATCH, color.copy(alpha = color.alpha * 0.45f))
    drawRect(color, box.topLeft, box.size, style = Stroke(line))
    drawLine(color, Offset(x(s.median), mid - half), Offset(x(s.median), mid + half), 2.6.dp.toPx())
}

/** Upright boxes side by side, for the seven weekdays or the months. Every day is a dot; a box appears once there are enough. */
@Composable
fun SpreadColumns(groups: List<DayGroup>, today: Double?, todayIn: Int?, describe: String, modifier: Modifier = Modifier) {
    val c = LocalHyleColors.current
    Canvas(modifier.fillMaxWidth().height(132.dp).semantics { contentDescription = describe }) {
        val all = groups.flatMap { g -> g.days.map { it.second } } + listOfNotNull(today)
        if (all.isEmpty()) return@Canvas
        val lo = all.min(); val hi = all.max(); val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 8.dp.toPx(); val w = size.width / groups.size
        fun y(v: Double) = size.height - pad - ((v - lo) / span * (size.height - 2 * pad)).toFloat()
        groups.forEachIndexed { i, g ->
            val cx = w * (i + 0.5f); val half = minOf(w * 0.28f, 13.dp.toPx())
            val ink = c.textHigh.copy(alpha = if (todayIn == null || todayIn == i) 0.85f else 0.5f); val line = 1.3.dp.toPx()
            g.spread?.let { s ->
                drawLine(ink, Offset(cx, y(s.whiskerLow)), Offset(cx, y(s.q1)), line); drawLine(ink, Offset(cx, y(s.q3)), Offset(cx, y(s.whiskerHigh)), line)
                val box = Rect(cx - half, y(s.q3), cx + half, maxOf(y(s.q1), y(s.q3) + line))
                texture(box, if (todayIn == i) Texture.HATCH else Texture.DOTS, ink.copy(alpha = ink.alpha * 0.45f))
                drawRect(ink, box.topLeft, box.size, style = Stroke(line))
                drawLine(ink, Offset(cx - half, y(s.median)), Offset(cx + half, y(s.median)), 2.6.dp.toPx())
            }
            g.days.forEach { (_, v) -> drawCircle(ink.copy(alpha = if (g.spread == null) 0.8f else 0.3f), 1.8.dp.toPx(), Offset(cx, y(v))) }
            if (today != null && todayIn == i) { drawCircle(c.ink, 6.dp.toPx(), Offset(cx, y(today))); drawCircle(Radium, 5.dp.toPx(), Offset(cx, y(today))) }
        }
    }
}
