package ai.ebbflow.baseline.app.ui.kit

import ai.ebbflow.rhythm.Grain
import ai.ebbflow.rhythm.River
import ai.ebbflow.rhythm.Run
import ai.ebbflow.rhythm.Stream
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.theme.HyleColors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** What stands in a stream or the band: its name, and what it does, once asked for. */
class Said(val name: String, val more: String? = null, val aloud: String = name)

/**
 * One thing as a river. What comes first runs into it from above, what follows runs out below, what goes along lies beside it. The
 * ink of a stream thickens towards the band: the surer the link, the further it reaches. A tap on a stream goes there.
 */
@Composable
fun RiverMap(river: River, lit: Boolean, said: (String) -> Said, onStream: (Stream) -> Unit, onBand: () -> Unit, onSwipe: (Int) -> Unit, modifier: Modifier = Modifier) {
    val still = LocalStill.current; var last by remember { mutableStateOf(river) }; var way by remember { mutableStateOf(IntOffset(0, 0)) }
    // The picture moves the way the water does: upstream comes from above, what follows from below.
    if (last !== river) { if (last.main != river.main) way = when (last.streams.firstOrNull { it.id == river.main }?.run) { Run.IN -> IntOffset(0, -1); Run.OUT -> IntOffset(0, 1); Run.BESIDE -> IntOffset(1, 0); null -> way.takeIf { it.x != 0 && it.y == 0 } ?: IntOffset(0, 0) } else way = IntOffset(0, 0); last = river }
    val swipe by rememberUpdatedState(onSwipe)
    AnimatedContent(river to lit, modifier.fillMaxWidth().pointerInput(Unit) {
        var far = 0f; detectHorizontalDragGestures({ far = 0f }, { if (abs(far) > 48.dp.toPx()) { way = IntOffset(if (far < 0) 1 else -1, 0); swipe(if (far < 0) 1 else -1) } }, { far = 0f }) { e, d -> far += d; e.consume() }
    }, transitionSpec = {
        if (still) EnterTransition.None togetherWith ExitTransition.None
        else { val go = tween<IntOffset>(340, easing = FastOutSlowInEasing); val w = way
            (fadeIn(tween(300)) + slideIn(go) { IntOffset(w.x * it.width / 3, w.y * it.height / 3) }) togetherWith (fadeOut(tween(200)) + slideOut(go) { IntOffset(-w.x * it.width / 3, -w.y * it.height / 3) }) }
    }, label = "river") { (r, on) -> Drawn(r, on, said, onStream, onBand) }
}

@Composable
private fun Drawn(r: River, lit: Boolean, said: (String) -> Said, onStream: (Stream) -> Unit, onBand: () -> Unit) {
    val c = hyle(); val m = rememberTextMeasurer(cacheSize = 64); val names = remember(r, lit, said) { (r.streams.map { it.id } + r.main).associateWith(said) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(w * r.tall).drawWithCache { val art = Art(r, size.width, this); onDrawBehind { art.draw(this, lit, c); words(r, m, names, lit, c) } }) {
            // Every stream is a button of its own, so that each can be found by touch and by ear.
            r.streams.sortedBy { it.run }.forEach { s ->
                val ys = if (s.run == Run.IN) s.from to r.top else if (s.run == Run.OUT) r.bottom to s.to else s.from to s.to
                val a = max(s.leftAt(if (s.run == Run.OUT) s.to else s.from), 0f); val b = s.rightAt(if (s.run == Run.OUT) s.to else s.from); val mid = (ys.first + ys.second) / 2
                val x0 = if (s.run == Run.BESIDE) s.leftAt(mid) else a; val x1 = if (s.run == Run.BESIDE) s.rightAt(mid) else b
                Box(Modifier.offset(w * x0, w * ys.first).size(w * (x1 - x0), w * (ys.second - ys.first)).tap(names[s.id].takeIf { s.more == 0 }?.aloud ?: "${s.more} more") { onStream(s) })
            }
            Box(Modifier.offset(w * r.left.min(), w * r.top).size(w * (r.right.max() - r.left.min()), w * (r.bottom - r.top)).tap(names.getValue(r.main).aloud) { onBand() })
        }
    }
}

@Composable private fun Modifier.tap(aloud: String, go: () -> Unit) = this.semantics { contentDescription = aloud; role = Role.Button }.clickable(remember { MutableInteractionSource() }, null, onClick = go)

/** The river in shapes, worked out once for a size. */
private class Art(val r: River, val w: Float, d: Density) {
    private val px = d.density
    private val bodies = r.streams.map { it to outline(it) }
    private val band = band(0f)
    private val inks = r.streams.map { ink(it) }

    /** Through the middles between the points, so that a bank bends and never breaks. */
    private fun Path.curve(p: List<Offset>, start: Boolean) { if (start) moveTo(p[0].x, p[0].y) else lineTo(p[0].x, p[0].y); for (i in 1 until p.size - 1) { val m = (p[i] + p[i + 1]) / 2f; quadraticBezierTo(p[i].x, p[i].y, m.x, m.y) }; lineTo(p.last().x, p.last().y) }

    private fun outline(s: Stream) = Path().apply {
        val n = s.left.size
        fun y(i: Int) = (s.from + (s.to - s.from) * i / (n - 1)) * w
        curve(List(n) { Offset(s.left[it] * w, y(it)) }, true); curve(List(n) { Offset(s.right[n - 1 - it] * w, y(n - 1 - it)) }, false); close()
    }

    /** The band, [grow] larger above and below. Its open edges swell, its closed ones are round. */
    private fun band(grow: Float) = Path().apply {
        val up = r.streams.any { it.run == Run.IN }; val down = r.streams.any { it.run == Run.OUT }; val n = r.left.size; val h = 40
        fun y(i: Int) = r.top + (r.bottom - r.top) * i / (n - 1)
        val l0 = r.left.first(); val r0 = r.right.first(); val l1 = r.left.last(); val r1 = r.right.last()
        moveTo(l0 * w, (r.top - (if (up) River.swell(l0) else 0f)) * w)
        if (up) for (i in 1..h) { val x = l0 + (r0 - l0) * i / h; lineTo(x * w, (r.top - River.swell(x) - grow) * w) }
        curve(List(n) { Offset(r.right[it] * w, y(it) * w) }, false)
        if (down) for (i in h downTo 0) { val x = l1 + (r1 - l1) * i / h; lineTo(x * w, (r.bottom - River.swell(x) + grow) * w) }
        curve(List(n) { Offset(r.left[n - 1 - it] * w, y(n - 1 - it) * w) }, false)
        close()
    }

    /** How much ink there is at a point of the stream, in pixels. */
    private fun much(s: Stream, x: Float, y: Float): Float {
        val u = x / w; val v = y / w
        if (s.run != Run.BESIDE) return s.ink(v + River.swell(u))
        val a = s.leftAt(v); val b = s.rightAt(v); if (b - a < .004f) return 0f; val right = a > .5f
        val mid = (r.top + r.bottom) / 2; val far = max(mid - s.from, s.to - mid); val off = (v - mid) / far
        // Towards its tips a leaf holds no ink.
        return s.ramp(((if (right) u - a else b - u) / .3f + River.swell(v) * .8f).coerceAtLeast(0f) + off * off * .5f)
    }

    private class Ink(val shape: Path? = null, val dots: List<Pair<Float, List<Offset>>> = emptyList())

    private fun ink(s: Stream): Ink {
        val x0 = s.left.min() * w; val x1 = s.right.max() * w; val y0 = s.from * w; val y1 = s.to * w
        return when (s.grain) {
            Grain.HATCH -> { val gap = 5.4f * px; val k = .70710677f; Ink(Path().apply { var c = floor((x0 + y0) * k / gap) * gap; while (c < (x1 + y1) * k) { strip(s, gap, { t -> Offset(t, c / k - t) }, max(x0, c / k - y1), min(x1, c / k - y0), Offset(k, k)); c += gap } }) }
            Grain.LINES -> { val gap = 5.6f * px; Ink(Path().apply { var y = floor(y0 / gap) * gap; while (y < y1) { strip(s, gap, { t -> Offset(t, y) }, x0, x1, Offset(0f, 1f)); y += gap } }) }
            Grain.DOTS -> { val p = 6.6f * px; val rows = HashMap<Int, MutableList<Offset>>(); var row = floor(y0 / (p * .866f)).toInt()
                while (row * p * .866f < y1) { val y = row * p * .866f; var x = floor(x0 / p) * p + if (row % 2 == 0) 0f else p / 2; while (x < x1) { val d = much(s, x, y); if (d > .004f) rows.getOrPut((sqrt(d) * 16).toInt().coerceIn(1, 16)) { mutableListOf() } += Offset(x, y); x += p }; row++ }
                Ink(dots = rows.map { (n, l) -> p * .65f * 2 * n / 16 to l }) }
            Grain.GRAIN -> { val p = 2.3f * px; val rnd = kotlin.random.Random(s.id.length * 31 + 5); val rows = Array(4) { mutableListOf<Offset>() }
                var y = y0; while (y < y1) { var x = x0; while (x < x1) { val d = much(s, x, y); val a = rnd.nextFloat(); val jx = rnd.nextFloat(); val jy = rnd.nextFloat(); if (a < d) rows[((d - .4f) / .6f * 4).toInt().coerceIn(0, 3)] += Offset(x + (.25f + .5f * jx) * p, y + (.25f + .5f * jy) * p); x += p }; y += p }
                Ink(dots = rows.mapIndexed { i, l -> (1.6f + i * .75f) * px to l }) }
        }
    }

    /** One line of a pattern as thick as the ink is dense. */
    private fun Path.strip(s: Stream, gap: Float, at: (Float) -> Offset, from: Float, to: Float, across: Offset) {
        if (to <= from) return; val n = ((to - from) / (9 * px)).toInt().coerceIn(2, 60); val on = ArrayList<Offset>(); val off = ArrayList<Offset>()
        fun flush() { if (on.size > 1) { moveTo(on[0].x, on[0].y); for (i in 1 until on.size) lineTo(on[i].x, on[i].y); for (i in off.indices.reversed()) lineTo(off[i].x, off[i].y); close() }; on.clear(); off.clear() }
        for (i in 0..n) { val p = at(from + (to - from) * i / n); val d = much(s, p.x, p.y); if (d <= 0f && on.isEmpty()) continue; val h = gap * d / 2 * 1.04f; on += p - across * h; off += p + across * h; if (d <= 0f) flush() }
        flush()
    }

    fun draw(on: DrawScope, lit: Boolean, c: HyleColors) = with(on) {
        val full = r.tall * w; val soft = .05f * w / full
        bodies.forEachIndexed { i, (s, p) ->
            // The far ends run off the picture.
            val body = c.textHigh.copy(alpha = if (c.dark) .062f else .055f)
            drawPath(p, if (s.run == Run.BESIDE) Brush.verticalGradient(listOf(body, body)) else Brush.verticalGradient(0f to body.copy(alpha = 0f), soft to body, 1 - soft to body, 1f to body.copy(alpha = 0f), startY = 0f, endY = full))
            clipPath(p) { val k = inks[i]; k.shape?.let { drawPath(it, c.textHigh) }; k.dots.forEach { (d, l) -> drawPoints(l, PointMode.Points, c.textHigh, d, StrokeCap.Round) } }
        }
        drawPath(band, c.textHigh)
        if (lit) {
            val up = r.streams.any { it.run == Run.IN }; val down = r.streams.any { it.run == Run.OUT }; val a = (r.top - .035f) * w; val b = (r.bottom + .035f) * w; val clear = Radium.copy(alpha = 0f)
            // On dark the light runs out into the white of the band; on light it keeps a clean rim.
            if (c.dark) drawPath(band, Brush.verticalGradient(0f to (if (up) clear else Radium), .24f to Radium, .78f to Radium, 1f to (if (down) clear else Radium), startY = a, endY = b))
            else { val rim = 5.dp.toPx(); translate(0f, if (up) rim else 0f) { clipPath(band) { translate(0f, (if (down) -rim else 0f) - (if (up) rim else 0f)) { drawPath(band, Radium) } } } }
        }
    }
}

/** Names in the largest size their stream has room for, and under them what they do. */
private fun DrawScope.words(r: River, m: TextMeasurer, names: Map<String, Said>, lit: Boolean, c: HyleColors) {
    val w = size.width; val k = min(fontScale, 1.5f) / fontScale; val pad = 10.dp.toPx()
    fun fit(text: String, room: Float, sizes: FloatArray, lines: Int, style: TextStyle): TextLayoutResult {
        // Two lines in a smaller size read better than three in a larger one.
        for (most in listOf(min(lines, 2), lines)) for (z in sizes) { if (most < lines && z < 14f) continue; val st = style.copy(fontSize = (z * k).sp, lineHeight = (z * k * 1.12f).sp)
            if (text.split(' ').any { m.measure(it, st).size.width > room }) continue
            val l = m.measure(text, st, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(1))); if (l.lineCount <= most) return l }
        return m.measure(text, style.copy(fontSize = (sizes.last() * k).sp, lineHeight = (sizes.last() * k * 1.12f).sp), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(1)))
    }
    val base = TextStyle(color = c.textHigh, fontWeight = FontWeight.Medium, fontFamily = Type.label.fontFamily)
    for (s in r.streams) {
        val said = names[s.id]; val far = r.tall * .05f
        // The narrowest its bed gets where the words stand.
        val zone = when (s.run) { Run.IN -> listOf(far, far + .06f, far + .12f, far + .18f); Run.OUT -> listOf(s.to - far, s.to - far - .06f, s.to - far - .12f, s.to - far - .18f); Run.BESIDE -> (if (s.more > 0) s.from + .05f else min((r.top + r.bottom) / 2, s.to - .1f)).let { listOf(it - .04f, it, it + .04f) } }
        val right = s.run == Run.BESIDE && s.leftAt(zone[1]) > .5f
        val a0 = zone.maxOf { s.leftAt(it) } * w; val b0 = zone.minOf { s.rightAt(it) } * w; val a = a0 + if (right) (b0 - a0) * .36f else pad; val b = b0 - if (s.run == Run.BESIDE && !right) (b0 - a0) * .36f else pad * .5f
        if (s.more > 0) { val l = m.measure("+${s.more}", base.copy(fontSize = (17 * k).sp)); drawText(l, topLeft = Offset((a0 + b0 - l.size.width) / 2, when (s.run) { Run.IN -> far * w; Run.OUT -> (s.to - far) * w - l.size.height; Run.BESIDE -> (s.from + .012f) * w })); continue }
        if (said == null) continue
        val room = b - a; val number = said.more?.takeIf { lit }
        val name = fit(said.name, room, if (number != null || s.run == Run.BESIDE) floatArrayOf(15f, 14f, 13f, 12f, 11f) else if (s.strength > .8f) floatArrayOf(21f, 18f, 16f, 14.5f, 13f, 12f, 11f) else floatArrayOf(17f, 15.5f, 14f, 13f, 12f, 11f), 3, base)
        val (v, u) = number?.let { it.substringBefore(' ') to it.substringAfter(' ', "") } ?: (null to "")
        val value = v?.let { var l = m.measure(it, base.copy(fontSize = (27 * k).sp, fontWeight = FontWeight.Normal)); for (z in listOf(23, 20, 17, 15)) if (l.size.width + (if (u.isEmpty()) 0 else m.measure(u, base.copy(fontSize = (12 * k).sp)).size.width + 3.dp.roundToPx()) > room) l = m.measure(it, base.copy(fontSize = (z * k).sp, fontWeight = FontWeight.Normal)); l }
        val unit = if (value == null || u.isEmpty()) null else m.measure(u, base.copy(fontSize = (12 * k).sp, fontWeight = FontWeight.Normal))
        val under = unit != null && value != null && value.size.width + 3.dp.toPx() + unit.size.width > room
        val h = name.size.height + (value?.size?.height ?: 0) + (if (under) unit!!.size.height else 0)
        val y = when (s.run) { Run.IN -> far * w; Run.OUT -> (s.to - far) * w - h; Run.BESIDE -> min((r.top + r.bottom) / 2, s.to - .1f) * w - h / 2 }
        drawText(name, topLeft = Offset(a, y))
        if (value != null) { val at = y + name.size.height; drawText(value, topLeft = Offset(a - 1, at)); if (unit != null) drawText(unit, topLeft = if (under) Offset(a, at + value.size.height) else Offset(a + value.size.width + 3.dp.toPx(), at + value.firstBaseline - unit.firstBaseline)) }
    }
    val said = names.getValue(r.main); val a = r.left[r.left.size / 2] * w + 18.dp.toPx(); val room = r.right[r.right.size / 2] * w - a - 10.dp.toPx()
    val l = fit(said.name, room, floatArrayOf(40f, 36f, 32f, 28f, 25f, 22f, 19f, 17f, 15f, 13f, 12f), 2, base.copy(color = if (lit) Color(0xFF0E0F13) else c.ink, letterSpacing = (-.5).sp))
    drawText(l, topLeft = Offset(a, (r.top + r.bottom) / 2 * w - l.size.height / 2))
}
