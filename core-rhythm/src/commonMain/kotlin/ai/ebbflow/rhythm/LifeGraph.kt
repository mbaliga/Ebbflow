package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** The nine kinds of thing the graph holds. The ninth, a link, is a [LifeEdge] that carries its own proof. */
@Serializable
enum class Thing {
    @SerialName("behaviour") BEHAVIOUR, @SerialName("signal") SIGNAL, @SerialName("source") SOURCE, @SerialName("rule") RULE,
    @SerialName("state") STATE, @SerialName("event") EVENT, @SerialName("context") CONTEXT, @SerialName("test") TEST, @SerialName("link") LINK,
}

@Serializable
enum class Relation {
    /** The two moved together, or more: see [LifeEdge.step]. */
    @SerialName("link") LINK,
    @SerialName("measured_by") MEASURED_BY, @SerialName("delivers") DELIVERS, @SerialName("settles") SETTLES,
    @SerialName("explains") EXPLAINS, @SerialName("true_on") TRUE_ON, @SerialName("changes") CHANGES, @SerialName("measures") MEASURES, @SerialName("part_of") PART_OF,
}

@Serializable
data class LifeNode(val id: String, val kind: Thing, val label: String, val category: Category = Category.OTHER, /** 0 to 1: how much hangs on it. */ val weight: Float = 0.3f)

@Serializable
data class LifeEdge(val a: String, val b: String, val relation: Relation, val step: Step? = null, val effect: Float = 0f, val lag: Int = 0)

/** The graph as it stood at the end of a month: which things were there, and the links that held then. */
@Serializable
data class Frame(val label: String, val until: Long, val alive: List<String>, val links: List<LifeEdge>)

@Serializable
data class LifeGraph(val nodes: List<LifeNode>, /** Everything that is not a link: it does not change from month to month. */ val edges: List<LifeEdge>, /** Oldest first; the last is now. */ val frames: List<Frame>, val map: CellMap,
    /** How it is drawn. [map] is the first drawing, kept until every app has this one. */
    val web: Web) {
    fun node(id: String) = nodes.firstOrNull { it.id == id }

    companion object {
        /** Second counts of something already on the map. */
        private val SECOND = setOf("runout.sessions", "bocal.sessions", "eeg.usable")
        private val STATES = setOf("mood", "energy.felt", "stress.felt")

        /** The person's life as a map: [months] back, one frame a month. */
        /** [type] is above 1 when the person reads large text. */
        fun of(a: Analysis, months: Int = 12, type: Float = 1f): LifeGraph {
            val keys = a.selected.filter { it !in a.mine.hidden && it !in a.twice && a.days.days(it).size >= 7 && !it.startsWith(Signals.APP_MINUTES_PREFIX) && it !in SECOND }.sorted()
            val nodes = LinkedHashMap<String, LifeNode>(); val edges = mutableListOf<LifeEdge>()
            val born = HashMap<String, LocalDate>(); val gone = HashMap<String, LocalDate>()
            for (k in keys) {
                val kind = if (k in STATES) Thing.STATE else if (k.startsWith(Habits.PREFIX)) Thing.BEHAVIOUR else Thing.SIGNAL
                nodes[k] = LifeNode(k, kind, a.labelOf(k), Signals.kindOf(k).category); born[k] = a.days.days(k).firstKey().plusDays(13)
            }
            for (h in a.mine.habits) if (h.key in nodes && !h.key.startsWith(Habits.PREFIX) && h.at != null) {
                val id = "habit:${h.id}"; nodes[id] = LifeNode(id, Thing.BEHAVIOUR, h.label, Category.PRACTICE)
                edges += LifeEdge(id, h.key, Relation.MEASURED_BY); born[id] = LocalDate.parse(h.since); h.ended?.let { gone[id] = LocalDate.parse(it) }
            }
            val changes = a.snapshot?.changes.orEmpty()
            for (m in a.mine.marks) {
                val touched = changes.filter { it.key in keys && LocalDate.parse(it.from) <= (m.last ?: a.today) && LocalDate.parse(it.until) >= m.first }.map { it.key }.distinct()
                if (touched.isEmpty()) continue
                val id = "mark:${m.id}"; nodes[id] = LifeNode(id, Thing.EVENT, m.note?.takeIf(String::isNotBlank) ?: a.mine.kind(m.kind).label, Category.CONTEXT); born[id] = m.first
                touched.forEach { edges += LifeEdge(id, it, Relation.EXPLAINS) }
            }
            val weekend = keys.filter { k -> weekendMoves(a.days.comparable(k).tailMap(a.today.minusDays(89))) }
            if (weekend.isNotEmpty()) { nodes[WEEKEND] = LifeNode(WEEKEND, Thing.CONTEXT, "Weekend", Category.CONTEXT); weekend.forEach { edges += LifeEdge(WEEKEND, it, Relation.TRUE_ON) } }
            for (t in a.mine.tests) if (t.result in nodes) {
                val id = "test:${t.id}"; nodes[id] = LifeNode(id, Thing.TEST, t.change, Category.CONTEXT); born[id] = t.first
                edges += LifeEdge(id, t.result, Relation.MEASURES); if (t.from in nodes) edges += LifeEdge(id, t.from!!, Relation.CHANGES)
            }

            val first = keys.mapNotNull { a.days.days(it).takeIf { d -> d.isNotEmpty() }?.firstKey() }.minOrNull() ?: a.today
            val now = YearMonth.from(a.today)
            val ends = (months - 1 downTo 1).map { now.minusMonths(it.toLong()).atEndOfMonth() }.filter { it >= first.plusDays(27) } + a.today.minusDays(1)
            val builder = GraphBuilder(); val table = a.days.only(keys)
            val said = a.mine.words
            val frames = ends.map { end ->
                val found = if (end == ends.last()) a.links.filter { it.explainedBy == null }.map { LifeEdge(it.a, it.b, Relation.LINK, a.stepOf(it), it.effect.toFloat(), it.lag) }
                    else builder.build(table, end.minusDays(89), end).edges.map { LifeEdge(it.a, it.b, Relation.LINK, Step.E1, it.effect.toFloat(), it.lag) }
                Frame("${DayNames.month(end.monthNumber)}${if (end.year != a.today.year) " ${end.year}" else ""}", end.toEpochDay(),
                    nodes.keys.filter { (end == ends.last() || (born[it]?.let { b -> b <= end } ?: true)) && (gone[it]?.let { g -> g > end } ?: true) },
                    found.filter { e -> e.a in nodes && e.b in nodes && said.none { it.say != LinkWord.Say.REASON && it.about(e.a, e.b) } })
            }
            val joins = HashMap<String, Int>(); (edges + frames.last().links).forEach { e -> joins[e.a] = (joins[e.a] ?: 0) + 1; joins[e.b] = (joins[e.b] ?: 0) + 1 }
            val most = (joins.values.maxOrNull() ?: 1).toFloat()
            val weighted = nodes.values.map { it.copy(weight = 0.25f + 0.75f * sqrt((joins[it.id] ?: 0) / most)) }
            return LifeGraph(weighted, edges, frames, Cells.map(weighted, edges + frames.last().links), Webs.of(weighted, edges + frames.last().links, type))
        }

        const val WEEKEND = "context:weekend"

        private fun weekendMoves(d: DayValues): Boolean {
            val (off, on) = d.entries.partition { Perspective.isWeekend(it.key) }
            if (off.size < 8 || on.size < 20) return false
            val spread = Stats.robustSpread(on.map { it.value }, 1e-6)
            return abs(Stats.median(off.map { it.value }) - Stats.median(on.map { it.value })) > spread
        }

        /** The sources of the numbers as the same kind of map: apps, devices, the rule that settles, and what they measure. */
        fun sources(a: Analysis, type: Float = 1f, nameOf: (String) -> String): LifeGraph {
            val keep = a.sources.nodes.filter { n -> n.kind != SourceGraph.Kind.SIGNAL || (n.id in a.selected && n.id !in a.mine.hidden && n.id !in SECOND) }
            val signals = keep.filter { it.kind == SourceGraph.Kind.SIGNAL }.map { it.id }.toSet()
            // A decider with nothing to decide is not drawn: its one device goes straight to the measure.
            val deciders = keep.filter { it.kind == SourceGraph.Kind.DECIDER && it.id.removePrefix("decider:") in signals }.associate { n -> n.id to a.sources.edges.count { it.to == n.id } }
            val edges = mutableListOf<LifeEdge>()
            for (e in a.sources.edges) when {
                e.to in deciders -> { val s = e.to.removePrefix("decider:"); edges += LifeEdge(e.from, if (deciders.getValue(e.to) > 1) e.to else s, Relation.MEASURES, effect = (e.led ?: 1.0).toFloat()) }
                e.from in deciders -> if (deciders.getValue(e.from) > 1) edges += LifeEdge(e.from, e.to, Relation.SETTLES)
                e.relation == SourceGraph.Relation.DELIVERS -> edges += LifeEdge(e.from, e.to, Relation.DELIVERS)
                e.to in signals -> edges += LifeEdge(e.from, e.to, Relation.MEASURES, effect = 1f)
            }
            val used = edges.flatMap { listOf(it.a, it.b) }.toSet()
            val nodes = keep.filter { it.id in used }.map { n ->
                LifeNode(n.id, when (n.kind) { SourceGraph.Kind.SIGNAL -> Thing.SIGNAL; SourceGraph.Kind.DECIDER -> Thing.RULE; else -> Thing.SOURCE },
                    when (n.kind) { SourceGraph.Kind.SIGNAL -> a.labelOf(n.id); SourceGraph.Kind.DECIDER -> "${a.labelOf(n.id.removePrefix("decider:"))} rule"; else -> nameOf(n.id) },
                    if (n.kind == SourceGraph.Kind.SIGNAL) Signals.kindOf(n.id).category else Category.DEVICE, if (n.kind == SourceGraph.Kind.DEVICE) 1f else if (n.kind == SourceGraph.Kind.DECIDER) 0.4f else 0.5f)
            }
            return LifeGraph(nodes, edges, listOf(Frame("Now", a.today.toEpochDay(), nodes.map { it.id }, emptyList())), Cells.map(nodes, edges), Webs.sources(nodes, edges, type))
        }
    }
}

/** A cell of the map: its corners as x, y, x, y… and its middle. All between 0 and 1; y runs down. */
@Serializable
data class CellShape(val id: String, val x: Float, val y: Float, val corners: List<Float>)

@Serializable
data class CellMap(/** Height over width. */ val tall: Float, val cells: List<CellShape>) {
    fun at(x: Float, y: Float): String? = cells.firstOrNull { inside(it.corners, x, y) }?.id
    private fun inside(p: List<Float>, x: Float, y: Float): Boolean {
        var hit = false; var j = p.size - 2
        for (i in p.indices step 2) { if ((p[i + 1] > y) != (p[j + 1] > y) && x < (p[j] - p[i]) * (y - p[i + 1]) / (p[j + 1] - p[i + 1]) + p[i]) hit = !hit; j = i }
        return hit
    }
}

/**
 * Lays things out as living cells that share walls, like tissue: what is joined sits side by side, what
 * matters more gets more room, and nothing is left over between them. The same graph always gives the
 * same map, on every platform.
 */
object Cells {
    /** Every cell keeps enough room for its name; what is joined to more gets a little more. */
    private const val EVEN = 0.7
    fun map(nodes: List<LifeNode>, edges: List<LifeEdge>, tall: Double = (0.85 + nodes.size * 0.015).coerceAtMost(1.45)): CellMap {
        val n = nodes.size; if (n == 0) return CellMap(tall.toFloat(), emptyList())
        val at = nodes.withIndex().associate { it.value.id to it.index }
        val x = DoubleArray(n); val y = DoubleArray(n)
        // Start on a sunflower, like with like, so the first guess is even.
        val order = nodes.indices.sortedWith(compareBy({ nodes[it].kind.ordinal.coerceAtMost(1) }, { nodes[it].category.ordinal }, { nodes[it].id }))
        val groups = order.groupBy { nodes[it].category }.values.toList()
        groups.forEachIndexed { g, own ->
            val turn = 2 * PI * g / groups.size - PI / 2
            own.forEachIndexed { i, node -> val r = 0.22 + 0.2 * ((i * 0.618) % 1.0); val t = turn + (i - own.size / 2.0) * 0.35 / sqrt(own.size.toDouble()); x[node] = 0.5 + r * cos(t); y[node] = tall / 2 + r * tall * sin(t) }
        }
        val pull = edges.mapNotNull { e -> val i = at[e.a]; val j = at[e.b]; if (i != null && j != null && i != j) Triple(i, j, if (e.relation == Relation.LINK) 0.5 + abs(e.effect) else 0.8) else null }
        val room = sqrt(tall / n); val goal = room * 0.9
        repeat(260) { step ->
            val heat = 0.06 * (1 - step / 260.0); val dx = DoubleArray(n); val dy = DoubleArray(n)
            for (i in 0 until n) for (j in i + 1 until n) {
                val ax = x[i] - x[j]; val ay = y[i] - y[j]; val d = max(sqrt(ax * ax + ay * ay), 1e-4); val f = goal * goal / d * 0.9
                dx[i] += ax / d * f; dy[i] += ay / d * f; dx[j] -= ax / d * f; dy[j] -= ay / d * f
            }
            for ((i, j, w) in pull) { val ax = x[i] - x[j]; val ay = y[i] - y[j]; val d = max(sqrt(ax * ax + ay * ay), 1e-4); val f = d * d / goal * w * 0.5; dx[i] -= ax / d * f; dy[i] -= ay / d * f; dx[j] += ax / d * f; dy[j] += ay / d * f }
            for (i in 0 until n) {
                dx[i] += (0.5 - x[i]) * 0.4; dy[i] += (tall / 2 - y[i]) * 0.4
                val d = max(sqrt(dx[i] * dx[i] + dy[i] * dy[i]), 1e-9); val m = minOf(d, heat); x[i] = (x[i] + dx[i] / d * m).coerceIn(0.03, 0.97); y[i] = (y[i] + dy[i] / d * m).coerceIn(0.03, tall - 0.03)
            }
        }
        val outline = outline(tall)
        val total = nodes.sumOf { it.weight.toDouble() + EVEN }; val area = area(outline)
        val want = DoubleArray(n) { (nodes[it].weight + EVEN) / total * area }; val w = DoubleArray(n)
        var shapes = Array(n) { DoubleArray(0) }
        // Move each site to the middle of its cell and grow or shrink it towards its share, until the tissue is settled.
        repeat(90) { round ->
            shapes = Array(n) { i -> cell(i, x, y, w, outline) }
            if (round < 89) for (i in 0 until n) {
                val s = shapes[i]
                if (s.size < 6) { w[i] += room * room * 0.15; x[i] += (0.5 - x[i]) * 0.05; y[i] += (tall / 2 - y[i]) * 0.05; continue }
                val c = middle(s); val k = if (round < 60) 0.5 else 0.15; x[i] += (c.first - x[i]) * k; y[i] += (c.second - y[i]) * k
                w[i] = (w[i] + (want[i] - area(s)) * 0.35).coerceIn(-room * room, room * room)
            }
        }
        return CellMap(tall.toFloat(), nodes.indices.filter { shapes[it].size >= 6 }.map { i ->
            val c = middle(shapes[i]); CellShape(nodes[i].id, c.first.toFloat(), c.second.toFloat(), shapes[i].map { it.toFloat() })
        })
    }

    /** The organism: a rounded shape that fills the space, with no straight side and no wobble. */
    private fun outline(tall: Double): DoubleArray {
        val m = 56; val out = DoubleArray(m * 2)
        for (i in 0 until m) {
            val t = 2 * PI * i / m; val c = cos(t); val s = sin(t); val p = 2.0 / 3.4
            out[2 * i] = 0.5 + 0.495 * (if (c < 0) -1 else 1) * pow(abs(c), p); out[2 * i + 1] = tall / 2 + 0.495 * tall * (if (s < 0) -1 else 1) * pow(abs(s), p)
        }
        return out
    }
    private fun pow(b: Double, e: Double) = if (b == 0.0) 0.0 else kotlin.math.exp(e * kotlin.math.ln(b))

    /** The outline cut back by every neighbour: closer to this site than to any other, weights counted. */
    private fun cell(i: Int, x: DoubleArray, y: DoubleArray, w: DoubleArray, outline: DoubleArray): DoubleArray {
        var p = outline
        for (j in x.indices) if (j != i && p.isNotEmpty()) {
            val a = 2 * (x[j] - x[i]); val b = 2 * (y[j] - y[i])
            if (abs(a) + abs(b) < 1e-12) continue
            val c = x[j] * x[j] + y[j] * y[j] - w[j] - x[i] * x[i] - y[i] * y[i] + w[i]
            p = cut(p, a, b, c)
        }
        return p
    }

    /** Keeps the part of [p] where a·x + b·y ≤ c. */
    private fun cut(p: DoubleArray, a: Double, b: Double, c: Double): DoubleArray {
        val out = DoubleArray(p.size + 4); var n = 0; val m = p.size / 2
        for (i in 0 until m) {
            val x0 = p[2 * i]; val y0 = p[2 * i + 1]; val k = (i + 1) % m; val x1 = p[2 * k]; val y1 = p[2 * k + 1]
            val d0 = a * x0 + b * y0 - c; val d1 = a * x1 + b * y1 - c
            if (d0 <= 0) { out[n++] = x0; out[n++] = y0 }
            if ((d0 < 0 && d1 > 0) || (d0 > 0 && d1 < 0)) { val t = d0 / (d0 - d1); out[n++] = x0 + (x1 - x0) * t; out[n++] = y0 + (y1 - y0) * t }
        }
        return out.copyOf(n)
    }

    private fun area(p: DoubleArray): Double { var s = 0.0; val m = p.size / 2; for (i in 0 until m) { val k = (i + 1) % m; s += p[2 * i] * p[2 * k + 1] - p[2 * k] * p[2 * i + 1] }; return abs(s) / 2 }
    private fun middle(p: DoubleArray): Pair<Double, Double> {
        var s = 0.0; var cx = 0.0; var cy = 0.0; val m = p.size / 2
        for (i in 0 until m) { val k = (i + 1) % m; val f = p[2 * i] * p[2 * k + 1] - p[2 * k] * p[2 * i + 1]; s += f; cx += (p[2 * i] + p[2 * k]) * f; cy += (p[2 * i + 1] + p[2 * k + 1]) * f }
        return if (abs(s) < 1e-12) p[0] to p[1] else cx / (3 * s) to cy / (3 * s)
    }
}
