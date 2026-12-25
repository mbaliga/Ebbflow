package ai.ebbflow.rhythm

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * One cell of the drawing. Everything is measured in widths of the drawing: x and the radius from 0 to 1, y from 0 to
 * [Web.tall], downwards. A cell that holds others ([parts]) stands for them: their links end at its wall.
 */
@Serializable
data class WebCell(
    val id: String, val x: Float, val y: Float, val r: Float,
    /** Its name shows without a tap. */
    val named: Boolean = false,
    /** Nothing is joined to it: a speck at the edge of things. */
    val loose: Boolean = false,
    val parts: List<WebCell> = emptyList(),
)

/** What joins two cells. Thick where it starts and thin where it ends; the same all along when neither comes first. */
@Serializable
data class WebStrand(val a: String, val b: String, /** The first comes before the second. */ val directed: Boolean, /** 0 to 1. */ val strength: Float, /** The joins it stands for, the surest first. */ val of: List<LifeEdge>)

/**
 * The graph as a drawing. What comes first stands above what follows, what is joined to more is larger, and what is
 * joined to nothing keeps out of the way. The same graph gives the same drawing on every platform.
 */
@Serializable
data class Web(val tall: Float, val cells: List<WebCell>, /** What is drawn at rest. */ val strands: List<WebStrand>, /** Every join, for when a cell is tapped. */ val all: List<WebStrand> = strands) {
    fun cell(id: String): WebCell? = cells.firstOrNull { it.id == id }
    /** The cell that shows [id]: its own, or the one it is part of. */
    fun home(id: String): WebCell? = cell(id) ?: cells.firstOrNull { c -> c.parts.any { it.id == id } }

    /** What a tap at [x], [y] means, with [reach] around small cells. */
    fun at(x: Float, y: Float, reach: Float): String? {
        val c = cells.minByOrNull { hypot(it.x - x, it.y - y) - it.r } ?: return null
        return c.id.takeIf { hypot(c.x - x, c.y - y) <= max(c.r, reach) }
    }
}

object Webs {
    /** What is a part of what: another count of the same thing, or a share of it. */
    private val WHOLE = mapOf(
        "sleep.deep.minutes" to "sleep.minutes", "sleep.rem.minutes" to "sleep.minutes", "sleep.awake.minutes" to "sleep.minutes",
        "app.sessions" to "phone.screen.minutes", "liftoff.launches" to "phone.screen.minutes", "liftoff.home.returns" to "phone.screen.minutes",
        "liftoff.searches" to "phone.screen.minutes", "phone.unlocks" to "phone.screen.minutes", "hr" to "hr.resting",
    )

    /** What leads while nothing is known yet to be joined. */
    private val FIRST = listOf("sleep.minutes", "steps", "hr.resting", "phone.screen.minutes", "exercise.minutes", "energy")
    private val AHEAD = setOf(Relation.EXPLAINS, Relation.TRUE_ON, Relation.CHANGES, Relation.MEASURES, Relation.DELIVERS, Relation.SETTLES)
    private fun directed(e: LifeEdge) = e.lag > 0 || e.relation in AHEAD
    private fun strength(e: LifeEdge) = when (e.relation) { Relation.LINK -> listOf(.2f, .3f, .45f, .65f, .8f, 1f)[(e.step?.ordinal ?: 0).coerceIn(0, 5)]; Relation.MEASURES -> .25f + .5f * e.effect; else -> .18f }

    private fun strands(joins: List<LifeEdge>, home: (String) -> String): List<WebStrand> = joins.map { Triple(home(it.a), home(it.b), it) }.filter { it.first != it.second }
        .groupBy { (a, b, _) -> if (a < b) a to b else b to a }.values.map { same ->
            val own = same.sortedWith(compareByDescending<Triple<String, String, LifeEdge>> { strength(it.third) }.thenByDescending { home(it.third.a) == it.third.a && home(it.third.b) == it.third.b }.thenByDescending { directed(it.third) }.thenByDescending { abs(it.third.effect) }.thenBy { it.third.a }.thenBy { it.third.b })
            val top = own.first(); WebStrand(top.first, top.second, directed(top.third), strength(top.third), own.map { it.third })
        }.sortedWith(compareBy({ it.strength }, { it.a }, { it.b }))

    /**
     * At rest it shows what leads: the [LEAD] cells with the surest links, each with its name inside, and only the strands
     * between those. Everything else is a speck until it is tapped or found. [type] is how large the person's text is.
     */
    fun of(nodes: List<LifeNode>, joins: List<LifeEdge>, type: Float = 1f): Web {
        val tall = 1.3f * type
        val ids = nodes.map { it.id }.toSet(); val homes = ids.associateWith { id -> WHOLE[id]?.takeIf { it in ids } ?: id }
        val all = strands(joins.filter { it.a in ids && it.b in ids }) { homes.getValue(it) }
        val whole = nodes.filter { homes[it.id] == it.id }; val parts = nodes.filter { homes[it.id] != it.id }.groupBy { homes.getValue(it.id) }
        // What was found in the days leads. What is merely known joins in only when little has been found.
        val found = all.filter { it.of.first().relation == Relation.LINK }; val pool = if (found.flatMap { listOf(it.a, it.b) }.toSet().size >= 6) found else all
        val hold = HashMap<String, Float>(); pool.forEach { s -> hold[s.a] = (hold[s.a] ?: 0f) + s.strength; hold[s.b] = (hold[s.b] ?: 0f) + s.strength }
        val lead = whole.filter { it.id in hold }.sortedWith(compareByDescending<LifeNode> { hold.getValue(it.id) }.thenBy { it.id }).take(LEAD)
        val most = max(1.8f, lead.firstOrNull()?.let { hold.getValue(it.id) } ?: 0f); val led = lead.map { it.id }.toSet()
        val spots = (lead + if (lead.size >= 6) emptyList() else whole.filter { it.id !in led }.sortedWith(compareBy<LifeNode> { n -> FIRST.indexOf(n.id).let { if (it < 0) FIRST.size else it } }.thenByDescending { it.weight }.thenBy { it.id }).take(6 - lead.size))
            .map { n -> Spot(n.id, max(room(n.label, type), .07f + .095f * (hold[n.id] ?: 0f) / most)) }
        val shown = thin(pool.filter { it.a in led && it.b in led }, lead.size)
        place(spots, shown, tall)
        val named = spots.map { it.id }.toSet()
        val cells = spots.map { s -> WebCell(s.id, s.x, s.y, s.r, named = true, parts = inside(parts[s.id].orEmpty(), s.x, s.y, s.r)) }
        return Web(tall, cells + specks(whole.filter { it.id !in named }.sortedBy { it.id }, spots, shown, tall, parts), shown, all)
    }

    /**
     * Where the numbers come from. A measure told by several devices stands between them; one that a single device tells is a
     * bud on that device. The rule that settles a measure is part of the measure.
     */
    fun sources(nodes: List<LifeNode>, joins: List<LifeEdge>, type: Float = 1f): Web {
        val tall = 1.3f * type
        val told = joins.filter { it.relation == Relation.SETTLES }.associate { it.a to it.b }
        val all = strands(joins.filter { it.relation != Relation.SETTLES }.map { e -> told[e.b]?.let { e.copy(b = it) } ?: e }) { it }
        val measures = all.filter { it.of.first().relation == Relation.MEASURES }; val by = measures.groupBy { it.b }.mapValues { (_, l) -> l.map { it.a }.distinct() }
        val devices = nodes.filter { n -> measures.any { it.a == n.id } }; val shared = nodes.filter { (by[it.id]?.size ?: 0) > 1 }
        val buds = devices.associate { d -> d.id to nodes.filter { by[it.id] == listOf(d.id) }.map { it.id }.sorted() }
        val spots = devices.map { d -> val n = buds.getValue(d.id).size; Spot(d.id, max(max(room(d.label, type), .092f), n * BUD * 2.5f / (2 * PI.toFloat()) - BUD), if (n > 0) BUD * 2.2f else 0f) }.sortedByDescending { it.r } + shared.map { it.id }.let { own -> val r = max(shared.maxOfOrNull { room(it.label, type) } ?: 0f, .082f); own.map { Spot(it, min(r, .11f * type)) } }
        val shown = measures.filter { by.getValue(it.b).size > 1 }
        place(spots, shown, tall)
        val named = spots.map { it.id }.toSet(); val on = buds.values.flatten().toSet()
        val cells = spots.map { s -> WebCell(s.id, s.x, s.y, s.r, named = true) }
        return Web(tall, cells + cells.flatMap { c -> budding(buds[c.id].orEmpty(), c) } + specks(nodes.filter { it.id !in named && it.id !in on && it.kind != Thing.RULE }.sortedBy { it.id }, spots, shown, tall, emptyMap()), shown, all)
    }

    private const val BUD = .0125f
    private fun budding(own: List<String>, on: WebCell): List<WebCell> = own.mapIndexed { i, id -> val n = max(own.size, 8); val t = -PI / 2 + 2 * PI * (i - (own.size - 1) / 2.0) / n; val r = on.r * 1.03f + BUD * 1.25f; WebCell(id, on.x + (r * cos(t)).toFloat(), on.y + (r * sin(t)).toFloat(), BUD, loose = true) }

    private const val LEAD = 11

    /** The surest strands, and enough of the others that nothing falls apart. */
    private fun thin(s: List<WebStrand>, n: Int): List<WebStrand> {
        val group = HashMap<String, String>(); fun top(x: String): String { var g = x; while (true) { val up = group[g] ?: return g; g = up } }
        var kept = 0
        return s.sortedByDescending { it.strength }.filter { t -> val a = top(t.a); val b = top(t.b); if (a != b) group[a] = b; (a != b || kept < n + 2).also { if (it) kept++ } }.sortedWith(compareBy({ it.strength }, { it.a }, { it.b }))
    }

    /** The least radius that holds [words], broken into lines where it fits best. */
    fun room(words: String, type: Float = 1f): Float {
        val w = .0172f * type; val h = .041f * type; val fixed = words.split('\n')
        val options = (1..4).map { most -> fixed.flatMap { wrap(it, most) } }
        return options.minOf { l -> hypot(l.maxOf { it.length } * w / 2, l.size * h / 2) } * .95f + .018f
    }

    /** [text] in at most [lines] lines, as even as its words allow. */
    fun wrap(text: String, lines: Int): List<String> {
        val words = text.split(' '); if (lines <= 1 || words.size == 1) return listOf(text)
        var best = listOf(text)
        fun go(from: Int, left: Int, own: List<String>) {
            if (from == words.size) { if (own.maxOf { it.length } < best.maxOf { it.length }) best = own; return }
            if (left == 0) return
            for (k in from + 1..words.size) go(k, left - 1, own + words.subList(from, k).joinToString(" "))
        }
        go(0, lines, emptyList()); return best
    }

    /** The parts of a cell, in the lower half of it, under its name. */
    private fun inside(own: List<LifeNode>, x: Float, y: Float, r: Float): List<WebCell> {
        val n = own.size; if (n == 0) return emptyList()
        val small = min(r * .17f, r * .8f / n)
        return own.sortedBy { it.id }.mapIndexed { i, p -> val t = PI / 2 + (i - (n - 1) / 2.0) * 2.7 * small / (r * .62); WebCell(p.id, x + (r * .62 * cos(t)).toFloat(), y + (r * .62 * sin(t)).toFloat(), small) }
    }

    private class Spot(val id: String, val r: Float, /** Room kept free around it. */ val rim: Float = 0f) { var x = 0f; var y = 0f }

    private fun place(s: List<Spot>, strands: List<WebStrand>, tall: Float) {
        val n = s.size; if (n == 0) return
        val at = s.withIndex().associate { it.value.id to it.index }
        class Pull(val a: Int, val b: Int, val directed: Boolean, val w: Float)
        val pulls = strands.map { Pull(at.getValue(it.a), at.getValue(it.b), it.directed, .5f + it.strength) }
        // How far down each stands: below everything that comes before it.
        val rank = FloatArray(n); repeat(n) { for (p in pulls) if (p.directed && rank[p.b] < rank[p.a] + 1 && rank[p.a] < 4) rank[p.b] = rank[p.a] + 1 }
        for (p in pulls) if (!p.directed) { if (rank[p.a] == 0f) rank[p.a] = rank[p.b] else if (rank[p.b] == 0f) rank[p.b] = rank[p.a] }
        val low = max(1f, rank.maxOrNull() ?: 1f)
        val air = if (pulls.isEmpty()) .12f else .06f
        val free = BooleanArray(n) { i -> pulls.none { it.a == i || it.b == i } }
        /** How unclear the drawing is. Stops counting once it is over [limit]. */
        fun cost(limit: Float): Float {
            var l = 1f; var r = 0f; var t = tall; var u = 0f
            for (c in s) { l = min(l, c.x - c.r); r = max(r, c.x + c.r); t = min(t, c.y - c.r); u = max(u, c.y + c.r) }
            // Fill the space: a drawing bunched in one corner is worse. With nothing joined, gather instead.
            var cost = if (pulls.isEmpty()) 0f else -2.6f * (r - l + (u - t) / tall)
            for (i in 0 until n) if (free[i]) cost += hypot(s[i].x - .5f, s[i].y - tall / 2) * 1.4f
            for (p in pulls) {
                val a = s[p.a]; val b = s[p.b]; val gap = hypot(a.x - b.x, a.y - b.y) - a.r - b.r - a.rim - b.rim; cost += (if (gap < .17f) (.17f - gap) * 9 else (gap - .17f) * 1.1f) * p.w
                if (p.directed) { val short = a.r + b.r * .4f - (b.y - a.y); if (short > 0) cost += .3f + 4 * short }
                // A strand that runs behind a third cell would say something that isn't so.
                for (k in 0 until n) if (k != p.a && k != p.b) { val g = gap(a, b, s[k]) - s[k].r - s[k].rim; if (g < .03f) cost += (if (g < 0) 4f else 0f) + (.03f - g) * 25 }
                if (cost > limit) return cost
            }
            for (i in pulls.indices) for (j in i + 1 until pulls.size) if (cross(s, pulls[i].a, pulls[i].b, pulls[j].a, pulls[j].b)) cost += 1.1f
            for (i in 0 until n) for (j in i + 1 until n) { val gap = hypot(s[i].x - s[j].x, s[i].y - s[j].y) - s[i].r - s[j].r - s[i].rim - s[j].rim; if (gap < air) cost += (if (gap < .012f) 3f else 0f) + (air - gap) * 22 }
            return cost
        }
        fun held(c: Spot) { c.x = c.x.coerceIn(c.r + c.rim + .025f, .975f - c.r - c.rim); c.y = c.y.coerceIn(c.r + c.rim + .025f, tall - c.r - c.rim - .025f) }
        var best = Float.MAX_VALUE; var kept: List<Pair<Float, Float>> = emptyList()
        for (seed in 0 until 16) {
            val rnd = Random(seed * 7919 + n); s.forEachIndexed { i, c -> c.x = .15f + .7f * rnd.nextFloat(); c.y = tall * (.12f + .76f * rank[i] / low) + .1f * (rnd.nextFloat() - .5f) }
            if (seed % 2 == 0) s[0].x = .5f
            repeat(120) { step ->
                val heat = 1f - step / 120f; val dx = FloatArray(n); val dy = FloatArray(n)
                for (p in pulls) {
                    val a = s[p.a]; val b = s[p.b]; val vx = b.x - a.x; val vy = b.y - a.y; val d = hypot(vx, vy).coerceAtLeast(.001f); val f = (d - (a.r + b.r + .17f)) * .09f * p.w
                    dx[p.a] += vx / d * f; dy[p.a] += vy / d * f; dx[p.b] -= vx / d * f; dy[p.b] -= vy / d * f
                    if (p.directed) { val short = a.r + b.r + .04f - vy; if (short > 0) { dy[p.a] -= short * .12f; dy[p.b] += short * .12f } }
                }
                for (i in 0 until n) for (j in i + 1 until n) {
                    val a = s[i]; val b = s[j]; val vx = b.x - a.x; val vy = b.y - a.y; val d = hypot(vx, vy).coerceAtLeast(.001f)
                    val f = .0011f / (d * d + .01f) * (1 + 6 * (a.r + b.r)); dx[i] -= vx / d * f; dy[i] -= vy / d * f; dx[j] += vx / d * f; dy[j] += vy / d * f
                    val over = a.r + b.r + a.rim + b.rim + .045f - d; if (over > 0) { val g = over * .45f; dx[i] -= vx / d * g; dy[i] -= vy / d * g; dx[j] += vx / d * g; dy[j] += vy / d * g }
                }
                for (p in pulls) for (k in 0 until n) if (k != p.a && k != p.b) {
                    val (gap, nx, ny) = off(s[p.a], s[p.b], s[k]); val need = s[k].r + s[k].rim + .035f
                    if (gap < need) { val f = (need - gap) * .34f; dx[k] += nx * f; dy[k] += ny * f; dx[p.a] -= nx * f * .3f; dx[p.b] -= nx * f * .3f }
                }
                dx[0] += (.5f - s[0].x) * .06f; dy[0] += (tall * .5f - s[0].y) * .04f
                for (i in 0 until n) {
                    dx[i] += (.5f - s[i].x) * .006f; dy[i] += (tall / 2 - s[i].y) * .004f; val m = hypot(dx[i], dy[i]); val cap = .012f + .05f * heat; val k = if (m > cap) cap / m else 1f
                    s[i].x = (s[i].x + dx[i] * k).coerceIn(s[i].r + s[i].rim + .025f, .975f - s[i].r - s[i].rim); s[i].y = (s[i].y + dy[i] * k).coerceIn(s[i].r + s[i].rim + .025f, tall - s[i].r - s[i].rim - .025f)
                }
            }
            val cost = cost(best)
            if (cost < best - 1e-4f) { best = cost; kept = s.map { it.x to it.y } }
        }
        s.forEachIndexed { i, c -> c.x = kept[i].first; c.y = kept[i].second }
        // Then small moves and swaps, kept when they make the drawing clearer.
        val rnd = Random(n * 31 + pulls.size)
        repeat(4000) { step ->
            val i = rnd.nextInt(n); val j = if (n > 1 && rnd.nextInt(5) == 0) rnd.nextInt(n) else i; val a = s[i]; val b = s[j]; val ax = a.x; val ay = a.y; val bx = b.x; val by = b.y
            if (i != j) { a.x = bx; a.y = by; b.x = ax; b.y = ay; held(a); held(b) }
            else if (rnd.nextInt(8) == 0) { a.x = rnd.nextFloat(); a.y = rnd.nextFloat() * tall; held(a) }
            else { val far = .16f * (1 - step / 4200f); a.x += (rnd.nextFloat() - .5f) * 2 * far; a.y += (rnd.nextFloat() - .5f) * 2 * far; held(a) }
            val now = cost(best); if (now < best - 1e-5f) best = now else { b.x = bx; b.y = by; a.x = ax; a.y = ay }
        }
        // Centred, with the same air on both sides.
        val sx = (1 - s.minOf { it.x - it.r - it.rim } - s.maxOf { it.x + it.r + it.rim }) / 2; val sy = (tall - s.minOf { it.y - it.r - it.rim } - s.maxOf { it.y + it.r + it.rim }) / 2
        for (c in s) { c.x += sx; c.y += sy }
    }

    /** How far [k] is from the line between two cells, and which way out. */
    private fun gap(a: Spot, b: Spot, k: Spot): Float {
        val vx = b.x - a.x; val vy = b.y - a.y; val t = (((k.x - a.x) * vx + (k.y - a.y) * vy) / (vx * vx + vy * vy).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        return hypot(k.x - a.x - vx * t, k.y - a.y - vy * t)
    }

    private fun off(a: Spot, b: Spot, k: Spot): Triple<Float, Float, Float> {
        val ky = k.y; val vx = b.x - a.x; val vy = b.y - a.y; val l = (vx * vx + vy * vy).coerceAtLeast(1e-6f); val t = (((k.x - a.x) * vx + (ky - a.y) * vy) / l).coerceIn(0f, 1f)
        val nx = k.x - (a.x + vx * t); val ny = ky - (a.y + vy * t); val d = hypot(nx, ny)
        return if (d < 1e-4f) Triple(0f, -vy / sqrt(l), vx / sqrt(l)) else Triple(d, nx / d, ny / d)
    }

    private fun cross(s: List<Spot>, a: Int, b: Int, c: Int, d: Int): Boolean {
        if (a == c || a == d || b == c || b == d) return false
        fun side(p: Spot, q: Spot, r: Spot) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
        return side(s[a], s[b], s[c]) * side(s[a], s[b], s[d]) < 0 && side(s[c], s[d], s[a]) * side(s[c], s[d], s[b]) < 0
    }

    /** What is joined to nothing, spread over the space that is left, away from cells, names and strands. */
    private fun specks(own: List<LifeNode>, s: List<Spot>, strands: List<WebStrand>, tall: Float, parts: Map<String, List<LifeNode>>): List<WebCell> {
        val at = s.associateBy { it.id }; val out = mutableListOf<WebCell>()
        for (node in own) {
            var bx = .5f; var by = tall / 2; var far = -1f
            for (gy in 1 until (tall * 40).toInt()) for (gx in 1 until 40) {
                val x = gx / 40f + (if (gy % 2 == 0) .0125f else 0f); val y = gy / 40f
                var d = min(min(x, 1 - x), min(y, tall - y)) * 1.6f
                for (c in s) { d = min(d, hypot(x - c.x, y - c.y) - c.r - c.rim); if (d < far) break }
                for (o in out) d = min(d, hypot(o.x - x, o.y - y) * .62f)
                if (d > far) for (t in strands) { val a = at.getValue(t.a); val b = at.getValue(t.b); val vx = b.x - a.x; val vy = b.y - a.y; val k = (((x - a.x) * vx + (y - a.y) * vy) / (vx * vx + vy * vy).coerceAtLeast(1e-6f)).coerceIn(0f, 1f); d = min(d, hypot(x - a.x - vx * k, y - a.y - vy * k) * .9f) }
                if (d > far) { far = d; bx = x; by = y }
            }
            out += WebCell(node.id, bx, by, .008f + .0025f * (node.id.length % 3), loose = true, parts = parts[node.id].orEmpty().map { WebCell(it.id, bx, by, .004f) })
        }
        return out
    }

    /** The same cells with the joins of another month. */
    fun then(web: Web, joins: List<LifeEdge>): Web {
        val home = HashMap<String, String>(); web.cells.forEach { c -> home[c.id] = c.id; c.parts.forEach { home[it.id] = c.id } }
        val all = strands(joins.filter { it.a in home && it.b in home }) { home.getValue(it) }; val led = web.cells.filter { it.named }.map { it.id }.toSet()
        return web.copy(strands = thin(all.filter { it.a in led && it.b in led && it.of.first().relation == Relation.LINK }, led.size), all = all)
    }

    /**
     * [id] in the middle with what is joined to it: what comes first above, what follows below, what goes along beside it.
     * [words] is all that will stand in a cell, so it gets the room.
     */
    fun around(web: Web, id: String, type: Float = 1f, words: (String) -> String): Web? {
        val me = web.home(id) ?: return null; val part = me.id != id
        val own = web.all.filter { it.a == me.id || it.b == me.id }.mapNotNull { s -> if (!part) s else s.of.filter { it.a == id || it.b == id }.takeIf { it.isNotEmpty() }?.let { s.copy(of = it, strength = strength(it.first()), directed = directed(it.first())) } }.sortedWith(compareByDescending<WebStrand> { it.strength }.thenBy { it.a }.thenBy { it.b })
        fun other(s: WebStrand) = if (s.a == me.id) s.b else s.a
        val before = own.filter { it.directed && it.b == me.id }.toMutableList(); val after = own.filter { it.directed && it.a == me.id }.toMutableList(); val along = own.filter { !it.directed }.toMutableList()
        while (along.size > 2) { val s = along.removeAt(2); if (before.size <= after.size) before += s else after += s }
        val big = max(.15f, room(words(id), type)); val sizes = own.associate { other(it) to max(room(words(other(it)), type), .07f + .03f * it.strength) }
        // More below than above: the middle one moves up, and the other way round.
        fun rows(l: List<WebStrand>) = if (l.isEmpty()) 0 else if (l.size <= 3) 1 else 2
        val mid = web.tall * (.5f + .09f * (rows(before) - rows(after))).coerceIn(.3f, .7f)
        val cells = mutableListOf(WebCell(me.id, .5f, mid, big, named = true, parts = inside(me.parts.map { LifeNode(it.id, Thing.SIGNAL, "") }, .5f, mid, big)))
        val drawn = mutableListOf<WebStrand>()
        fun fan(l: List<WebStrand>, up: Boolean) {
            val shown = l.take(5); if (shown.isEmpty()) return; val sign = if (up) -1 else 1; val near = shown.take(3); val far = shown.drop(3)
            val room = (if (up) mid else web.tall - mid) - big
            fun row(own: List<WebStrand>, at: Float) { own.forEachIndexed { i, s -> val r = sizes.getValue(other(s)); val x = when (own.size) { 1 -> if (at > .7f) .27f else .5f; 2 -> if (at > .7f) (if (i == 0) .27f else .73f) else (if (i == 0) .24f else .76f); else -> listOf(.5f, .17f, .83f)[i] }; val lift = if (own.size == 3 && i > 0) -.09f else 0f
                cells += WebCell(other(s), x.coerceIn(r + .02f, .98f - r), (mid + sign * (big + room * at + lift)).coerceIn(r + .02f, web.tall - r - .02f), r, named = true); drawn += s } }
            if (far.isEmpty()) row(near, .62f) else { row(near, .3f); row(far, .84f) }
        }
        fan(before, true); fan(after, false)
        along.forEachIndexed { i, s -> val r = sizes.getValue(other(s)); cells += WebCell(other(s), if (i == 0) r + .03f else .97f - r, mid, r, named = true); drawn += s }
        val left = own.map(::other).filter { o -> cells.none { it.id == o } }.sorted()
        return Web(web.tall, cells + budding(left.take(40), cells[0]), drawn.reversed(), own)
    }
}

/** The outline of a cell round 0, 0 with a radius of about 1: five to eight firm sides, never the same twice, always the same for the same [id]. */
fun cellOutline(id: String, sides: Int = 0): FloatArray {
    var h = 17; for (c in id) h = h * 31 + c.code
    val rnd = Random(h); val n = if (sides > 0) sides else 6 + rnd.nextInt(2); val turn = rnd.nextDouble() * 2 * PI
    return FloatArray(2 * n).also { out -> for (i in 0 until n) { val t = turn + 2 * PI * (i + 0.3 * (rnd.nextDouble() - .5)) / n; val r = 1.06 + .07 * (rnd.nextDouble() - .5); out[2 * i] = (r * cos(t)).toFloat(); out[2 * i + 1] = (r * sin(t)).toFloat() } }
}
