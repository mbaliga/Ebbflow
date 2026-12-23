package ai.ebbflow.baseline.app.ui.kit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.theme.HyleColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

// Drawing with cells and textures. Nothing here rests on seeing a hue.

/** viz-kit's textures, in its order. */
enum class Texture { SOLID, HATCH, DOTS, CROSS, LINES, CHECKS;
    companion object { fun of(i: Int) = entries[i.mod(entries.size)] }
}

/** Corners as x, y, x, y…, rounded by [round] of the shorter side beside each: a cell wall, straight between its corners. */
fun cellPath(corners: FloatArray, round: Float = 0.34f, inset: Float = 0f): Path {
    val n = corners.size / 2; val p = Path(); if (n < 3) return p
    var cx = 0f; var cy = 0f; for (i in 0 until n) { cx += corners[2 * i]; cy += corners[2 * i + 1] }; cx /= n; cy /= n
    fun at(i: Int): Offset { val k = i.mod(n); val x = corners[2 * k]; val y = corners[2 * k + 1]; if (inset == 0f) return Offset(x, y); val d = hypot(x - cx, y - cy).coerceAtLeast(0.01f); val f = ((d - inset) / d).coerceAtLeast(0f); return Offset(cx + (x - cx) * f, cy + (y - cy) * f) }
    for (i in 0 until n) {
        val b = at(i); val a = at(i - 1); val c = at(i + 1)
        val cut = min((a - b).getDistance(), (c - b).getDistance()) * round.coerceAtMost(0.5f)
        val from = b + (a - b) * (cut / (a - b).getDistance().coerceAtLeast(0.01f)); val to = b + (c - b) * (cut / (c - b).getDistance().coerceAtLeast(0.01f))
        if (i == 0) p.moveTo(from.x, from.y) else p.lineTo(from.x, from.y)
        p.quadraticBezierTo(b.x, b.y, to.x, to.y)
    }
    p.close(); return p
}

/** A small cell standing for one day: six sides, a little taller than wide, always the same way up. */
fun cellAt(center: Offset, r: Float): Path = cellPath(FloatArray(12) { i -> val t = PI / 3 * (i / 2) + PI / 6 + 0.12; if (i % 2 == 0) center.x + r * 0.94f * cos(t).toFloat() else center.y + r * 1.06f * sin(t).toFloat() }, 0.3f)

fun DrawScope.cell(center: Offset, r: Float, color: Color) = drawPath(cellAt(center, r), color)

/** The day in hand: the one lit thing in a drawing. */
fun DrawScope.lit(center: Offset, r: Float, c: HyleColors) {
    drawPath(cellAt(center, r * 2.1f), Radium.copy(alpha = if (c.dark) 0.22f else 0.45f))
    drawPath(cellAt(center, r * 1.25f), c.ink)
    drawPath(cellAt(center, r), Radium)
    if (!c.dark) drawPath(cellAt(center, r), c.textHigh, style = Stroke(1.6.dp.toPx()))
}

val Radium = Color(com.asystemofcells.hyle.RadiantHues.RADIUM)
val HyleColors.dark: Boolean get() = ink.red < 0.5f

fun DrawScope.texture(path: Path, kind: Texture, color: Color, wash: Float = 0.14f) = clipPath(path) { fill(path.getBounds(), kind, color, wash) }
fun DrawScope.texture(rect: Rect, kind: Texture, color: Color, wash: Float = 0.14f) { if (rect.width > 0f && rect.height > 0f) texture(Path().apply { addRect(rect) }, kind, color, wash) }

private fun DrawScope.fill(r: Rect, kind: Texture, color: Color, wash: Float) {
    val gap = 5.dp.toPx(); val thin = 1.1.dp.toPx()
    if (kind != Texture.SOLID && wash > 0f) drawRect(color.copy(alpha = color.alpha * wash), r.topLeft, r.size)
    when (kind) {
        Texture.SOLID -> drawRect(color, r.topLeft, r.size)
        Texture.HATCH, Texture.CROSS -> {
            // Lines keep to one grid over the whole drawing, so neighbours read as one tissue.
            val lean = r.height * 0.55f; var x = ((r.left - lean) / gap).toInt() * gap - gap
            while (x < r.right + lean) {
                drawLine(color, Offset(x, r.bottom), Offset(x + lean, r.top), thin)
                if (kind == Texture.CROSS) drawLine(color, Offset(x, r.top), Offset(x + lean, r.bottom), thin)
                x += gap
            }
        }
        Texture.DOTS -> { var x = r.left + gap / 2; var odd = false; while (x < r.right) { var y = r.top + if (odd) gap else gap / 2; while (y < r.bottom) { drawCircle(color, 1.05.dp.toPx(), Offset(x, y)); y += gap }; x += gap * 0.7f; odd = !odd } }
        Texture.LINES -> { var y = r.top + gap / 3; while (y < r.bottom) { drawLine(color, Offset(r.left, y), Offset(r.right, y), thin); y += gap * 0.7f } }
        Texture.CHECKS -> { val s = gap * 0.7f; var x = r.left; var i = 0; while (x < r.right) { var y = r.top + if (i % 2 == 0) 0f else s; while (y < r.bottom) { drawRect(color, Offset(x, y), Size(s, s)); y += 2 * s }; x += s; i++ } }
    }
}

/** A stretch along a line of time: soft at its ends, never shorter than it can be seen. */
fun DrawScope.stretch(x0: Float, x1: Float, y: Float, h: Float, kind: Texture, color: Color, wash: Float = 0.14f) {
    val a = x0; val b = maxOf(x1, x0 + 2.dp.toPx()); val lean = min(h * 0.28f, (b - a) / 2)
    val p = cellPath(floatArrayOf(a + lean, y, b, y, b - lean, y + h, a, y + h), 0.22f)
    texture(p, kind, color, wash); if (kind != Texture.SOLID) drawPath(p, color.copy(alpha = color.alpha * 0.7f), style = Stroke(0.8.dp.toPx()))
}

fun DrawScope.hair(from: Offset, to: Offset, color: Color, width: Float = 1.2f) = drawLine(color, from, to, width.dp.toPx(), StrokeCap.Round)
