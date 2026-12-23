package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.ui.theme.Radium
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.GraphEdge
import ai.ebbflow.rhythm.GraphNode
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.SourceGraph
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the unit sphere. */
private data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    fun scale(k: Float) = V3(x * k, y * k, z * k)
    fun norm(): V3 { val l = sqrt(x * x + y * y + z * z).takeIf { it > 0 } ?: 1f; return V3(x / l, y / l, z / l) }
    fun rotate(yaw: Float, pitch: Float): V3 {
        val cy = cos(yaw); val sy = sin(yaw)
        val x1 = x * cy + z * sy; val z1 = -x * sy + z * cy
        val cp = cos(pitch); val sp = sin(pitch)
        return V3(x1, y * cp - z1 * sp, y * sp + z1 * cp)
    }
}

/**
 * Fibonacci-sphere positions, in category order, so each category gathers into its own region of the
 * sphere and the ontology is visible as clusters before a single label is read.
 */
private fun layout(nodes: List<GraphNode>): Map<String, V3> {
    val ordered = nodes.sortedWith(compareBy({ it.category.ordinal }, { it.id }))
    val n = ordered.size.coerceAtLeast(1)
    val golden = PI * (3 - sqrt(5.0))
    return ordered.mapIndexed { i, node ->
        val y = 1 - (i + 0.5) / n * 2
        val r = sqrt(1 - y * y)
        val theta = golden * i
        node.id to V3((cos(theta) * r).toFloat(), y.toFloat(), (sin(theta) * r).toFloat())
    }.toMap()
}

/**
 * The constellation: every signal you have is a cell on a sphere, grouped by what kind of signal it is,
 * with a hub per kind (the ontology) and filaments between signals that move together (the graph).
 * Drag to turn it; tap a cell to light its links and read them in words below.
 */
@Composable
fun GraphScreen(state: RhythmState, onDay: (String) -> Unit, onSignal: (String) -> Unit) {
    val c = LocalHyleColors.current
    val graph = state.snapshot?.graph
    var yaw by remember { mutableFloatStateOf(0.6f) }
    var pitch by remember { mutableFloatStateOf(-0.35f) }
    var focus by remember { mutableStateOf<String?>(null) }
    var sources by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            HyleTitle(if (sources) "Your sources" else "Constellation")
            Text(
                if (sources) "Devices on the left, what they tell on the right. Where lines meet, a rule settles which one is believed. A thicker line was used more often. Tap either side to follow it."
                else "Each cell is one of your signals, gathered by kind. A filament joins two that rise and fall together. Drag to turn it, tap a cell to read its links.",
                style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            )
        }
        item {
            Row(Modifier.padding(horizontal = 12.dp)) {
                Quiet("What moves together", { sources = false; focus = null }, on = !sources)
                Text("/", style = MaterialTheme.typography.bodyMedium, color = c.outline, modifier = Modifier.padding(vertical = 10.dp))
                Quiet("Where it comes from", { sources = true; focus = null }, on = sources)
            }
        }
        if (sources) { sourceItems(state, focus, { focus = it }, onDay, onSignal); return@LazyColumn }
        if (graph == null || graph.nodes.isEmpty()) {
            item {
                HyleCard(Modifier.padding(16.dp)) {
                    Body("The constellation forms once two signals each have two weeks of days.", mid = true)
                }
            }
            return@LazyColumn
        }

        val positions = layout(graph.nodes)
        val hubs: Map<Category, V3> = graph.nodes.groupBy { it.category }
            .mapValues { (_, ns) -> ns.map { positions.getValue(it.id) }.reduce(V3::plus).norm() }

        item {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .padding(8.dp)
                    .semantics {
                        contentDescription = "Constellation of ${graph.nodes.size} signals and ${graph.edges.size} links. " +
                            "Each link is written out below."
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { _, drag ->
                            yaw += drag.x / 300f
                            pitch = (pitch + drag.y / 300f).coerceIn(-1.4f, 1.4f)
                        }
                    }
                    .pointerInput(graph) {
                        detectTapGestures { tap ->
                            val r = size.width * 0.38f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val hit = positions.map { (id, at) ->
                                val p = at.rotate(yaw, pitch)
                                val s = 2.2f / (2.2f - p.z)
                                id to hypot(center.x + p.x * r * s - tap.x, center.y + p.y * r * s - tap.y)
                            }.minByOrNull { it.second }
                            focus = hit?.takeIf { it.second < 36.dp.toPx() }?.first?.takeIf { it != focus }
                        }
                    },
            ) {
                val r = size.minDimension * 0.38f
                val center = Offset(size.width / 2, size.height / 2)
                fun project(v: V3): Triple<Offset, Float, Float> {
                    val p = v.rotate(yaw, pitch)
                    val s = 2.2f / (2.2f - p.z)
                    return Triple(Offset(center.x + p.x * r * s, center.y + p.y * r * s), s, p.z)
                }

                // The sphere's rim: a faint horizon that gives the cells a place to sit.
                drawCircle(c.hairline, radius = r * 1.05f, center = center, style = Stroke(1.dp.toPx()))
                drawCircle(
                    Brush.radialGradient(listOf(c.violetDim.copy(alpha = 0.35f), Color.Transparent), center, r * 1.1f),
                    radius = r * 1.1f, center = center,
                )

                // Ontology: each signal tied to its kind's hub.
                graph.nodes.forEach { node ->
                    val (a, _, za) = project(positions.getValue(node.id))
                    val (b, _, _) = project(hubs.getValue(node.category))
                    drawLine(c.textMid.copy(alpha = 0.10f + 0.10f * (za + 1) / 2), a, b, strokeWidth = 1f)
                }
                hubs.forEach { (cat, v) ->
                    val (p, s, z) = project(v)
                    categoryMark(cat, p, 5.dp.toPx() * s, c.textMid.copy(alpha = 0.35f + 0.35f * (z + 1) / 2), filled = false)
                }

                // Graph: filaments between signals that move together.
                graph.edges.forEach { edge -> drawFilament(edge, positions, ::project, center, focus, c.violet) }

                // Cells, back to front.
                val cells = graph.nodes.map { it to project(positions.getValue(it.id)) }.sortedBy { it.second.third }
                fun lit(node: GraphNode) = focus == null || focus == node.id || graph.edges.any { (it.a == node.id || it.b == node.id) && (it.a == focus || it.b == focus) }
                fun alpha(node: GraphNode, z: Float) = (0.35f + 0.65f * (z + 1) / 2) * if (lit(node)) 1f else 0.3f
                fun radius(node: GraphNode, s: Float) = (4f + 2.2f * ln(node.n.toFloat().coerceAtLeast(1f))).dp.toPx() * s
                cells.forEach { (node, proj) ->
                    val (p, s, z) = proj; val cell = radius(node, s)
                    drawCircle(Brush.radialGradient(listOf(Radium.copy(alpha = 0.45f * alpha(node, z)), Color.Transparent), p, cell * 2.6f), radius = cell * 2.6f, center = p)
                    categoryMark(node.category, p, cell, c.textHigh.copy(alpha = alpha(node, z)))
                    if (focus == node.id) drawCircle(Radium, cell * 1.7f, p, style = Stroke(1.5.dp.toPx()))
                }
                // Names go on last, the nearest first, and one that would lie over another is left off until the sphere turns.
                val taken = mutableListOf<Rect>()
                cells.sortedWith(compareBy({ it.first.id != focus }, { !lit(it.first) }, { -it.second.third })).forEach { (node, proj) ->
                    val (p, s, z) = proj; val cell = radius(node, s)
                    if ((z + 1) / 2 <= 0.45f && focus != node.id) return@forEach
                    val text = measurer.measure(state.labelOf(node.id), TextStyle(fontSize = 11.sp, color = c.textHigh.copy(alpha = alpha(node, z))))
                    // Names sit right of their cell, or left of it near the right edge, so none is cut off.
                    val w = text.size.width.toFloat()
                    val x = if (p.x + cell * 1.4f + w <= size.width) p.x + cell * 1.4f else (p.x - cell * 1.4f - w).coerceAtLeast(0f)
                    val box = Rect(x, p.y - text.size.height / 2f, x + w, p.y + text.size.height / 2f)
                    if (taken.any { it.overlaps(box) }) return@forEach
                    taken += box
                    drawText(text, topLeft = box.topLeft)
                }
            }
        }

        val near = focus
        if (near != null && Resolver.settles(near)) item { Behind(state, near, onDay, onSignal) }
        val shown = graph.edges.filter { focus == null || it.a == focus || it.b == focus }
        item {
            Text(
                "Tested ${graph.tested} pairs over ${graph.window.days} days; ${graph.edges.size} links held up. " +
                    "A link means two signals moved together, the same day or the next. It never means one caused the other.",
                style = MaterialTheme.typography.bodySmall, color = c.textMid,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        items(shown, key = { "${it.a}>${it.b}@${it.lag}" }) { edge ->
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Body(edge.sentence(state::labelOf))
                Text(
                    "Strength ${"%.2f".format(edge.effect)} (likely between ${"%.2f".format(edge.ci[0])} and ${"%.2f".format(edge.ci[1])})",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                )
            }
        }

        item { SectionLabel("Your ontology") }
        val byCategory = graph.nodes.groupBy { it.category }.toSortedMap()
        items(byCategory.keys.toList(), key = { it.name }) { cat ->
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(cat.title(), style = MaterialTheme.typography.titleSmall, color = c.textHigh)
                Body(byCategory.getValue(cat).joinToString(", ") { "${state.labelOf(it.id)} (${it.n} days)" }, mid = true)
            }
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}

/** The map of sources, and in words what the one touched does. */
private fun LazyListScope.sourceItems(state: RhythmState, focus: String?, onFocus: (String?) -> Unit, onDay: (String) -> Unit, onSignal: (String) -> Unit) {
    val rows = mapRows(state)
    if (rows.isEmpty()) {
        item { HyleCard(Modifier.padding(16.dp)) { Body("Nothing is recorded yet. Once a device or this phone records something, it shows here.", mid = true) } }
        return
    }
    item { Spacer(Modifier.padding(6.dp)); SourceMap(state, focus, onFocus) }
    val row = rows.firstOrNull { it.id == focus }
    when {
        row != null && row.settled -> item { Behind(state, row.id, onDay, onSignal) }
        focus != null -> item {
            val c = LocalHyleColors.current
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(sourceName(state, focus), style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                if (focus.startsWith("by:")) Body(rows.filter { focus in it.from }.flatMap { it.signals }.joinToString(", ") { state.labelOf(it) } + ". Nothing else can tell these, so there is nothing to settle.", Modifier.padding(top = 4.dp))
                else state.sourceGraph.edges.filter { it.from == focus && it.relation == SourceGraph.Relation.MEASURES }.sortedByDescending { it.used ?: 0 }.forEach { e ->
                    Body("${state.labelOf(e.to.removePrefix(SourceGraph.deciderOf("")))}: recorded on ${plural(e.days, "day")}, used on ${e.used ?: e.days}", Modifier.padding(top = 4.dp))
                }
            }
        }
    }
    item {
        Text("Every reading keeps its source. Settling chooses between them and never deletes one, so a rule can be changed and the past worked out again.",
            style = MaterialTheme.typography.bodySmall, color = LocalHyleColors.current.textMid, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        Spacer(Modifier.padding(bottom = 80.dp))
    }
}

/** What stands behind one signal, and the ways on from it. */
@Composable
private fun Behind(state: RhythmState, key: String, onDay: (String) -> Unit, onSignal: (String) -> Unit) {
    val c = LocalHyleColors.current
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(state.labelOf(key), style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        SourceTree(state, key, state.sourceGraph.behind(key))
        Row {
            Quiet("See it across a day >", { onDay(key) }, inset = false)
            Text("/", style = MaterialTheme.typography.bodyMedium, color = c.outline, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp))
            Quiet("How it is settled >", { onSignal(key) }, inset = false)
        }
    }
}

/**
 * A link drawn as a filament bowing toward the sphere's heart. Width and brightness follow strength;
 * a link that goes the opposite way (one up, the other down) is dashed; a next-day link carries a
 * bead near the later signal. No hue is needed to read any of it.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFilament(
    edge: GraphEdge,
    positions: Map<String, V3>,
    project: (V3) -> Triple<Offset, Float, Float>,
    center: Offset,
    focus: String?,
    tint: Color,
) {
    val (a, _, za) = project(positions[edge.a] ?: return)
    val (b, _, zb) = project(positions[edge.b] ?: return)
    val lit = focus == null || edge.a == focus || edge.b == focus
    val depth = ((za + zb) / 2 + 1) / 2
    val strength = abs(edge.effect).toFloat()
    val mid = Offset((a.x + b.x) / 2, (a.y + b.y) / 2)
    val control = Offset(mid.x + (center.x - mid.x) * 0.35f, mid.y + (center.y - mid.y) * 0.35f)
    val path = Path().apply { moveTo(a.x, a.y); quadraticTo(control.x, control.y, b.x, b.y) }
    val alpha = (0.2f + 0.7f * strength) * (0.4f + 0.6f * depth) * if (lit) 1f else 0.15f
    drawPath(
        path, (if (focus != null && lit) Radium else tint).copy(alpha = alpha),
        style = Stroke(
            width = (1f + 3f * strength).dp.toPx(),
            pathEffect = if (edge.effect < 0) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null,
        ),
    )
    if (edge.lag == 1) {
        // Bead at 80% of the way: the later of the two days sits at b.
        val t = 0.8f
        val bead = Offset(
            (1 - t) * (1 - t) * a.x + 2 * (1 - t) * t * control.x + t * t * b.x,
            (1 - t) * (1 - t) * a.y + 2 * (1 - t) * t * control.y + t * t * b.y,
        )
        drawCircle(Radium.copy(alpha = alpha), 2.5.dp.toPx(), bead)
    }
}
