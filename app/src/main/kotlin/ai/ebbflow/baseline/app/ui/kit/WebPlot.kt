package ai.ebbflow.baseline.app.ui.kit

import ai.ebbflow.rhythm.Web
import ai.ebbflow.rhythm.WebCell
import ai.ebbflow.rhythm.WebStrand
import ai.ebbflow.rhythm.Webs
import ai.ebbflow.rhythm.cellOutline
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.theme.HyleColors
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** What a cell says: its name, a second line when it is beside the picked one, and whether today is out of the usual. */
class Said(val name: String, val more: String? = null, val lit: Boolean = false)

private class Body(val id: String, val at: Offset, val r: Float, val alpha: Float, val named: Boolean, val loose: Boolean, val parts: List<WebCell>, val own: WebCell)

/**
 * The graph as one living thing. Cells that are joined share a skin with the strands between them, so a join is
 * something you can follow with your eye. A strand is thick where it starts and thin where it ends.
 */
@Composable
fun WebMap(rest: Web, near: Web?, picked: String?, said: Map<String, Said>, onPick: (String?) -> Unit, aloud: String, modifier: Modifier = Modifier) {
    val c = hyle(); val m = rememberTextMeasurer(cacheSize = 96); val still = LocalStill.current
    val goal = near ?: rest
    var from by remember { mutableStateOf(goal) }; var to by remember { mutableStateOf(goal) }; val go = remember { Animatable(1f) }
    if (to !== goal) { from = to; to = goal }
    LaunchedEffect(goal) { if (from !== to) { go.snapTo(if (still) 1f else 0f); go.animateTo(1f, tween(if (still) 0 else 280, easing = FastOutSlowInEasing)) } }
    Canvas(modifier.fillMaxWidth().aspectRatio(1f / rest.tall).semantics { contentDescription = aloud; customActions = goal.cells.filter { it.named }.map { c -> CustomAccessibilityAction(said[c.id]?.name ?: c.id) { onPick(c.id.takeIf { it != picked }); true } } }.pointerInput(goal, picked) {
        detectTapGestures { p -> val s = size.width.toFloat(); val hit = goal.at(p.x / s, p.y / s, 26.dp.toPx() / s); onPick(if (hit == picked || hit == null) null else hit) }
    }) {
        val s = size.width; val k = if (from === to) 1f else go.value
        val a = from.cells.associateBy { it.id }; val b = to.cells.associateBy { it.id }
        val bodies = (a.keys + b.keys).mapNotNull { id ->
            val x = a[id]; val y = b[id]; val here = y ?: x ?: return@mapNotNull null
            fun mix(f: (WebCell) -> Float) = if (x != null && y != null) f(x) + (f(y) - f(x)) * k else f(here)
            val alpha = if (y == null) 1 - k else if (x == null) k else 1f
            if (alpha < .02f) null else Body(id, Offset(mix { it.x }, mix { it.y }) * s, mix { it.r } * s * (if (y == null) 1f - .4f * k else 1f), alpha, here.named, here.loose, here.parts, here)
        }.associateBy { it.id }
        val strands = (if (k < 1f) from.strands.filter { o -> to.strands.none { it.a == o.a && it.b == o.b } }.map { it to 1 - k } else emptyList()) + to.strands.map { o -> o to (if (k < 1f && from.strands.none { it.a == o.a && it.b == o.b }) k else 1f) }
        web(m, bodies, strands, said, near?.let { picked }, c)
    }
}

private fun DrawScope.web(m: TextMeasurer, bodies: Map<String, Body>, strands: List<Pair<WebStrand, Float>>, said: Map<String, Said>, picked: String?, c: HyleColors) {
    strands.forEach { (t, alpha) -> val a = bodies[t.a] ?: return@forEach; val b = bodies[t.b] ?: return@forEach; fibres(t, a, b, alpha * min(a.alpha, b.alpha), c) }
    bodies.values.filter { it.loose }.forEach { b -> drawPath(shape(b, b.r, 6), c.textHigh.copy(alpha = .3f * b.alpha), style = Stroke(1.dp.toPx())) }
    bodies.values.filter { !it.loose }.forEach { b -> body(b, said[b.id]?.lit == true, b.id == picked, c); names(m, b, said[b.id] ?: return@forEach, c) }
}

private fun shape(b: Body, r: Float, sides: Int = 0) = cellPath(cellOutline(b.id, sides).let { o -> FloatArray(o.size) { i -> (if (i % 2 == 0) b.at.x else b.at.y) + o[i] * r } }, .42f)

/**
 * A join is a bundle of fibres: the surer it is, the more there are. They leave the wall of what comes first side by
 * side and meet in one point on what follows, so the bundle itself shows the direction.
 */
private fun DrawScope.fibres(s: WebStrand, a: Body, b: Body, alpha: Float, c: HyleColors) {
    val v = b.at - a.at; val len = v.getDistance().coerceAtLeast(1f); val dir = v / len; val n = Offset(-dir.y, dir.x); val sure = s.strength
    val count = (2 + sure * sure * 15).toInt(); val spread = min(a.r * (.28f + .5f * sure), 26.dp.toPx()); val end = if (s.directed) 1.2.dp.toPx() * sure else min(b.r * (.28f + .5f * sure), 26.dp.toPx())
    val bend = len * .09f * (if ((s.a + s.b).hashCode() % 2 == 0) 1 else -1)
    val p0 = a.at; val p1 = b.at - dir * b.r * .92f
    val ink = Brush.linearGradient(0f to c.textHigh.copy(alpha = alpha * (.20f + .35f * sure)), 1f to c.textHigh.copy(alpha = alpha * (.42f + .58f * sure)), start = a.at, end = p1)
    val w = (.8f + .35f * sure).dp.toPx(); val rnd = kotlin.random.Random((s.a + s.b).hashCode())
    for (i in 0 until count) {
        val u = if (count == 1) 0f else i / (count - 1f) * 2 - 1; val wob = (rnd.nextFloat() - .5f) * .16f
        val from = p0 + n * (spread * (u + wob)); val to = p1 + n * (end * (u + if (s.directed) 0f else wob)) + (if (s.directed) Offset.Zero else dir * (b.r * .5f))
        val c1 = p0 + dir * (len * .42f) + n * (spread * u * .86f + bend); val c2 = p1 - dir * (len * (if (s.directed) .22f else .3f)) + n * ((if (s.directed) spread * u * .12f else end * u * .86f) + bend * .7f)
        drawPath(Path().apply { moveTo(from.x, from.y); cubicTo(c1.x, c1.y, c2.x, c2.y, to.x, to.y) }, ink, style = Stroke(w, cap = StrokeCap.Round))
    }
    if (s.directed) drawCircle(c.textHigh.copy(alpha = alpha * (.5f + .5f * sure)), (1.6f + 1.8f * sure).dp.toPx(), p1)
}

/** A cell: a firm wall that catches the light from the upper left, a clear middle for its name, grain gathering on the far side. */
private fun DrawScope.body(b: Body, lit: Boolean, on: Boolean, c: HyleColors) {
    val p = shape(b, b.r); val hi = c.textHigh; val nw = b.at - Offset(b.r * .7f, b.r * .75f); val se = b.at + Offset(b.r * .7f, b.r * .75f)
    if (lit) drawCircle(Brush.radialGradient(0f to Radium.copy(alpha = (if (c.dark) .30f else .6f) * b.alpha), 1f to Radium.copy(alpha = 0f), center = b.at, radius = b.r * 1.75f), b.r * 1.75f, b.at)
    drawPath(p, c.ink.copy(alpha = b.alpha))
    drawPath(p, Brush.linearGradient(0f to hi.copy(alpha = (if (c.dark) .13f else .01f) * b.alpha), 1f to hi.copy(alpha = (if (c.dark) .02f else .07f) * b.alpha), start = nw, end = se))
    clipPath(p) {
        if (lit) drawCircle(Brush.radialGradient(.35f to Radium.copy(alpha = 0f), 1f to Radium.copy(alpha = (if (c.dark) .55f else .8f) * b.alpha), center = b.at, radius = b.r * 1.08f), b.r * 1.3f, b.at)
        val rnd = kotlin.random.Random(b.id.hashCode()); val dots = ArrayList<Offset>(); val gap = 1.7.dp.toPx(); val n = (b.r * b.r * 4 / (gap * gap)).toInt()
        repeat(n) { val u = rnd.nextFloat() * 2.2f - 1.1f; val v = rnd.nextFloat() * 2.2f - 1.1f; val d = sqrt(u * u + v * v); val side = (u * .62f + v * .78f + 1) / 2; val t = ((d - .55f) / .5f).coerceIn(0f, 1f); if (rnd.nextFloat() < t * t * side * side * 2.6f) dots += b.at + Offset(u, v) * b.r }
        drawPoints(dots, PointMode.Points, hi.copy(alpha = (if (c.dark) .55f else .6f) * b.alpha), 1.dp.toPx(), StrokeCap.Round)
    }
    drawPath(p, Brush.linearGradient(0f to hi.copy(alpha = (if (c.dark) .95f else .85f) * b.alpha), 1f to hi.copy(alpha = (if (c.dark) .34f else .45f) * b.alpha), start = nw, end = se), style = Stroke((if (on) 2f else 1.25f).dp.toPx()))
    b.parts.forEach { o -> val at = b.at + Offset(o.x - b.own.x, o.y - b.own.y) * (b.r / b.own.r); drawPath(cellAt(at, o.r / b.own.r * b.r), hi.copy(alpha = .5f * b.alpha), style = Stroke(1.dp.toPx())) }
}

/** A name inside its cell, broken where it fits best, in the largest size that has room. */
private fun DrawScope.names(m: TextMeasurer, b: Body, said: Said, c: HyleColors) {
    val up = if (b.parts.isNotEmpty()) b.r * .14f else 0f
    for (size in floatArrayOf(17f, 15.5f, 14f, 13f, 12f, 11f)) {
        val type = size * min(fontScale, 1.5f) / fontScale
        val style = Type.small.copy(color = c.textHigh.copy(alpha = b.alpha), textAlign = TextAlign.Center, fontSize = type.sp, lineHeight = (type * 1.16f).sp, fontWeight = if (size > 13f) FontWeight.Medium else FontWeight.Normal)
        for (lines in 1..4) {
            val l = m.measure(Webs.wrap(said.name, lines).joinToString("\n"), style, constraints = Constraints()); val mo = said.more?.let { m.measure(it, style.copy(color = c.textHigh.copy(alpha = .72f * b.alpha), fontWeight = FontWeight.Normal, fontSize = (min(type, 13f * min(fontScale, 1.5f) / fontScale)).sp)) }
            val h = l.size.height + (mo?.size?.height ?: 0); val w = maxOf(l.size.width, mo?.size?.width ?: 0)
            if (hypot(w / 2f, h * .42f + up) > b.r * .9f && !(size == 11f && lines == 4)) continue
            val y = b.at.y - h / 2f - up; drawText(l, topLeft = Offset(b.at.x - l.size.width / 2f, y)); if (mo != null) drawText(mo, topLeft = Offset(b.at.x - mo.size.width / 2f, y + l.size.height)); return
        }
    }
}
