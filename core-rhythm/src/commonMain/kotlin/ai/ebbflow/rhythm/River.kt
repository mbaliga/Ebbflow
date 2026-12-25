package ai.ebbflow.rhythm

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Where a stream runs. In comes first, out follows, beside moves on the same day and nobody knows which leads. */
@Serializable enum class Run { IN, OUT, BESIDE }

/** What a stream is made of, so that its kind can be seen without a hue: hatch, dots, grain or lines. */
@Serializable enum class Grain { HATCH, DOTS, GRAIN, LINES }

/** Everything that joins two things, as one: its parts say much the same as the whole. What was found between the two themselves comes first, then the surest. */
@Serializable
data class Join(val a: String, val b: String, /** The first comes before the second. */ val directed: Boolean, /** 0 to 1. */ val strength: Float, val of: List<LifeEdge>) {
    /** What was found between these two and not between their parts: the only one whose number may stand for them. */
    val own: LifeEdge? get() = of.firstOrNull { it.a == a && it.b == b || it.a == b && it.b == a }
    fun other(id: String) = if (a == id) b else a
}

/**
 * One stream of the drawing. [left] and [right] are its banks, x at each of [River.steps] heights from [from] to [to]; all in
 * widths of the drawing. Its ink is full where it meets the band and gone [reach] of the way to its far end: the surer, the further.
 */
@Serializable
data class Stream(val id: String, val run: Run, val grain: Grain, val strength: Float, val join: Join?, /** Above 0: this stands for so many more, and a tap brings them. */ val more: Int, val from: Float, val to: Float, val left: List<Float>, val right: List<Float>, val reach: Float) {
    fun leftAt(y: Float) = at(left, y); fun rightAt(y: Float) = at(right, y)
    private fun at(l: List<Float>, y: Float): Float { val t = ((y - from) / (to - from)).coerceIn(0f, 1f) * (l.size - 1); val i = t.toInt().coerceAtMost(l.size - 2); return l[i] + (l[i + 1] - l[i]) * (t - i) }
    fun holds(x: Float, y: Float) = y in from..to && x in leftAt(y)..rightAt(y)

    /** How much ink there is at [y], 0 to 1. For a stream beside the band it is asked for by [across], 0 at the band and 1 at its edge. */
    fun ink(y: Float): Float = ramp(if (run == Run.IN) (to - y) / (to - from) else (y - from) / (to - from))
    fun ramp(across: Float): Float { if (reach <= 0f) return 0f; val s = across / reach; return when { s <= 0f -> 1f; s >= 1f -> 0f; s < .36f -> 1f - s / .36f * .48f; s < .7f -> .52f - (s - .36f) / .34f * .36f; else -> .16f * (1 - (s - .7f) / .3f) } }
}

/** One thing as a river: what comes first runs in from above, what follows runs out below, what goes along lies beside it. */
@Serializable
data class River(val main: String, val tall: Float, /** The band of the main thing, and its banks at each of [steps] heights from [top] to [bottom]. */ val top: Float, val bottom: Float, val left: List<Float>, val right: List<Float>, val streams: List<Stream>) {
    /** What a tap at [x], [y] means. */
    fun at(x: Float, y: Float): Stream? = streams.firstOrNull { it.holds(x, y) }
    companion object {
        const val steps = 49
        /** The water is never level: how far the edge of the band, and the ink with it, stands above its line at [x]. */
        fun swell(x: Float) = .024f * sin(x * 7.7f + .6f) + .013f * sin(x * 15.6f + 2f)
    }
}

object Rivers {
    /** What is a part of what: another count of the same thing, or a share of it. A part's links end at the whole. */
    private val WHOLE = mapOf(
        "sleep.deep.minutes" to "sleep.minutes", "sleep.rem.minutes" to "sleep.minutes", "sleep.awake.minutes" to "sleep.minutes",
        "app.sessions" to "phone.screen.minutes", "liftoff.launches" to "phone.screen.minutes", "liftoff.home.returns" to "phone.screen.minutes",
        "liftoff.searches" to "phone.screen.minutes", "phone.unlocks" to "phone.screen.minutes", "hr" to "hr.resting",
    )
    /** What leads while nothing is known yet to be joined. */
    private val FIRST = listOf("sleep.minutes", "steps", "hr.resting", "phone.screen.minutes", "exercise.minutes", "energy")
    private val AHEAD = setOf(Relation.EXPLAINS, Relation.TRUE_ON, Relation.CHANGES, Relation.MEASURES, Relation.DELIVERS)
    private fun directed(e: LifeEdge) = e.lag > 0 || e.relation in AHEAD
    private fun strength(e: LifeEdge) = when (e.relation) { Relation.LINK -> listOf(.2f, .35f, .5f, .7f, .85f, 1f)[(e.step?.ordinal ?: 0).coerceIn(0, 5)]; Relation.MEASURES -> .25f + .6f * e.effect; else -> .15f }

    /** Every join of the graph, parts folded into their wholes, the surest first. [keep] is a part that is looked at by itself. */
    fun joins(g: LifeGraph, f: Frame = g.frames.last(), keep: String? = null): List<Join> {
        val ids = g.nodes.map { it.id }.toSet(); val rule = g.edges.filter { it.relation == Relation.SETTLES }.associate { it.a to it.b }
        fun home(id: String): String { val m = rule[id] ?: id; return if (m == keep) m else WHOLE[m]?.takeIf { it in ids } ?: m }
        // What holds on weekends is worked out from the last three months, so it is only told of now.
        val now = f === g.frames.last()
        return (f.links + g.edges.filter { (now || it.relation != Relation.TRUE_ON) &&  it.relation != Relation.SETTLES && it.a in f.alive && it.b in f.alive }).filter { it.a in ids && it.b in ids }
            .map { Triple(home(it.a), home(it.b), it) }.filter { it.first != it.second && (keep == null || WHOLE[keep] !in listOf(it.first, it.second) || it.third.a == keep || it.third.b == keep) }
            .groupBy { (a, b, _) -> if (a < b) a to b else b to a }.values.map { same ->
                val own = same.sortedWith(compareByDescending<Triple<String, String, LifeEdge>> { it.first == it.third.a && it.second == it.third.b }.thenByDescending { strength(it.third) }.thenByDescending { directed(it.third) }.thenByDescending { abs(it.third.effect) }.thenBy { it.third.a }.thenBy { it.third.b })
                val top = own.first(); Join(top.first, top.second, directed(top.third), strength(top.third), own.map { it.third })
            }.sortedWith(compareByDescending<Join> { it.strength }.thenByDescending { abs(it.of.first().effect) }.thenBy { it.a }.thenBy { it.b })
    }

    /** The things a river can be drawn for: what is joined to most first. Where nothing is joined yet, what matters to most people. */
    fun mains(g: LifeGraph, f: Frame = g.frames.last()): List<String> {
        val all = joins(g, f); val alive = f.alive.toSet()
        fun rank(own: List<Join>): List<String> { val hold = HashMap<String, Float>(); own.forEach { j -> hold[j.a] = (hold[j.a] ?: 0f) + j.strength; hold[j.b] = (hold[j.b] ?: 0f) + j.strength }; return hold.entries.sortedWith(compareByDescending<Map.Entry<String, Float>> { it.value }.thenBy { it.key }).map { it.key } }
        val measures = all.any { it.of.first().relation == Relation.MEASURES && g.node(it.a)?.kind == Thing.SOURCE }
        // Of the sources: what several devices tell comes first, because there somebody has to lead.
        if (measures) { val told = all.filter { it.of.first().relation == Relation.MEASURES }.groupBy { it.b }.filterValues { it.size > 1 }.keys; return told.sortedWith(compareBy<String> { FIRST.indexOf(it).let { i -> if (i < 0) FIRST.size else i } }.thenBy { it }) + g.nodes.filter { n -> n.kind == Thing.SOURCE && all.any { it.a == n.id && it.of.first().relation == Relation.MEASURES } }.sortedWith(compareByDescending<LifeNode> { n -> all.count { it.a == n.id } }.thenBy { it.id }).map { it.id } }
        val found = rank(all.filter { it.of.first().relation == Relation.LINK }); if (found.isNotEmpty()) return found + rank(all).filter { it !in found && g.node(it)?.kind !in setOf(Thing.CONTEXT, Thing.EVENT, Thing.TEST) }
        val whole = g.nodes.filter { it.id in alive && (WHOLE[it.id]?.let { w -> g.node(w) } == null) && it.kind !in setOf(Thing.CONTEXT, Thing.EVENT, Thing.TEST) }
        return whole.sortedWith(compareBy<LifeNode> { n -> FIRST.indexOf(n.id).let { if (it < 0) FIRST.size else it } }.thenBy { it.id }).map { it.id }.take(6)
    }

    /**
     * The river of [id]. [label] is what will stand in a stream, so it gets the room; [type] is above 1 for large text. What does not fit
     * is one narrow stream more, and [page] turns it: the next ones take the place of the first.
     */
    fun of(g: LifeGraph, id: String, f: Frame = g.frames.last(), type: Float = 1f, page: Map<Run, Int> = emptyMap(), label: (String) -> String = { g.node(it)?.label ?: it }): River {
        val own = joins(g, f, id).filter { it.a == id || it.b == id }
        // What was found in the days comes first; what is merely known joins in while there is room for it.
        fun side(l: List<Join>): List<Join> { val (found, known) = l.partition { it.of.first().relation == Relation.LINK || it.of.first().relation == Relation.MEASURES && g.node(it.a)?.kind == Thing.SOURCE }; return found + known }
        val before = side(own.filter { it.directed && it.b == id }); val after = side(own.filter { it.directed && it.a == id }); val along = own.filter { !it.directed }
        fun grain(other: String) = when (g.node(other)?.category) { Category.DEVICE -> Grain.HATCH; Category.MIND, Category.PRACTICE -> Grain.GRAIN; Category.CONTEXT -> Grain.LINES; else -> if (other.startsWith("caffeine") || other.startsWith("water") || other.startsWith("alcohol")) Grain.LINES else Grain.DOTS }
        fun need(s: String) = max(.2f, s.split(' ', '\n').maxOf { it.length } * .0225f * type + .075f)
        /** The ones shown now, and how many are not. */
        fun pick(l: List<Join>, run: Run, most: Int, room: Float): Pair<List<Join>, Int> {
            if (l.isEmpty()) return l to 0
            fun fit(from: Int, room: Float): Int { var used = 0f; var n = 0; while (from + n < l.size && n < most) { used += need(label(l[from + n].other(id))); if (n > 0 && used > room) break; n++ }; return n }
            if (fit(0, room) >= l.size) return l to 0
            val pages = mutableListOf<IntRange>(); var at = 0; while (at < l.size) { val n = fit(at, room - MORE); pages += at until at + n; at += n }
            val r = pages[(page[run] ?: 0).mod(pages.size)]; return l.slice(r) to l.size - r.count()
        }
        val up = before.isNotEmpty(); val down = after.isNotEmpty()
        val tall = (if (up && down) 1.44f else if (up || down) 1.24f else .5f) * sqrt(type * sqrt(type))
        // Two may lie beside it, one on each hand, where its own name still has room between them. The rest wait behind a small one more.
        val leaf = along.map { min(.4f, max(.3f, need(label(it.other(id))) + .07f)) }; val own0 = max(.36f, need(label(id)) * 1.35f)
        val most = if (along.size == 2 && 1 - 2 * (EDGE + GAP) - leaf.take(2).sum() >= own0) 2 else 1
        val turn = if (along.isEmpty()) 0 else (page[Run.BESIDE] ?: 0).mod(along.size); val shownBeside = if (along.size <= most) along else listOf(along[turn]); val moreBeside = along.size - shownBeside.size
        val seed = id.fold(7) { h, c -> h * 31 + c.code }; fun wave(y: Float, k: Int) = .009f * sin(y * (4.1f + k % 3) + (seed % 100) * .7f + k * 1.9f)
        val top = if (up && down) tall * .455f else if (up) tall * .62f else if (down) .02f else .02f; val bottom = if (up && down) tall * .665f else if (up) tall - .02f else if (down) tall * .38f else tall - .02f
        // The band gives way to what lies beside it.
        val beside = shownBeside.map { leaf[along.indexOf(it)] }
        val bandL = EDGE + (beside.getOrNull(1)?.plus(GAP) ?: 0f); val bandR = 1 - EDGE - (beside.getOrNull(0)?.plus(GAP) ?: 0f)
        val bend = .3f * sqrt(type); val mid = (top + bottom) / 2; val half = (bottom - top) / 2
        fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        fun bank(y: Float, inner: Float, outer: Float): Float = inner + (outer - inner) * ease((abs(y - mid) - half * .45f) / bend)
        fun left(y: Float) = bank(y, bandL, EDGE) + wave(y, 1)
        fun right(y: Float) = bank(y, bandR, 1 - EDGE) + wave(y, 2)
        val out = mutableListOf<Stream>()
        fun fan(shown: List<Join>, more: Int, run: Run) {
            if (shown.isEmpty()) return
            val far = if (run == Run.IN) 0f else tall; val near = if (run == Run.IN) top + LAP else bottom - LAP
            val least = shown.map { need(label(it.other(id))) } + if (more > 0) listOf(MORE) else emptyList(); val room = 1 - 2 * EDGE
            val spare = max(0f, room - least.sum()); val sure = shown.map { .25f + it.strength } + if (more > 0) listOf(0f) else emptyList()
            val scale = min(1f, room / least.sum()); val wide = least.mapIndexed { i, w -> (w * scale + spare * sure[i] / sure.sum()) / room }
            // At the band the surest take more of it than their names need.
            val keep = 1 - if (more > 0) wide.last() else 0f
            val meet = shown.map { it.strength + .37f }.let { l -> l.mapIndexed { i, m -> m / l.sum() * .55f + wide[i] / keep * .45f } } + if (more > 0) listOf(0f) else emptyList()
            val from = min(far, near); val to = max(far, near); val a = wide.runningFold(0f, Float::plus); val b = meet.runningFold(0f, Float::plus)
            fun slit(k: Int, y: Float): Float { val t = ease(abs(y - near) / abs(far - near)); return (b[k] + (a[k] - b[k]) * t) * (right(y) - left(y)) + left(y) + if (k == 0 || k == wide.size) 0f else wave(y, 3 + k) }
            /** Half the gap between two streams: closed where they meet the band. */
            fun half(y: Float): Float { val t = (abs(y - near) / abs(far - near)).coerceIn(0f, 1f); return .0185f * sqrt(t) * (.3f + .7f * t) - .004f }
            for (k in wide.indices) {
                val ys = List(River.steps) { from + (to - from) * it / (River.steps - 1) }
                val j = shown.getOrNull(k)
                out += Stream(j?.other(id) ?: "", run, j?.let { grain(it.other(id)) } ?: Grain.LINES, j?.strength ?: 0f, j, if (j == null) more else 0, from, to,
                    ys.map { slit(k, it) + if (k == 0) 0f else half(it) }, ys.map { slit(k + 1, it) - if (k == wide.lastIndex) 0f else half(it) }, if (j == null) 0f else .37f + .26f * j.strength)
            }
        }
        val a = pick(before, Run.IN, 4, 1 - 2 * EDGE); val b = pick(after, Run.OUT, 4, 1 - 2 * EDGE)
        fan(a.first, a.second, Run.IN); fan(b.first, b.second, Run.OUT)
        // Beside: a leaf between the river's bank and the edge, pointed where the two meet again.
        shownBeside.forEachIndexed { i, j ->
            val far = half * .45f + bend * .8f; val from = max(.012f, mid - far); val to = min(tall - .012f, mid + far)
            fun part(a: Float, b: Float, ra: Float, rb: Float, j: Join?) {
                val ys = List(River.steps) { a + (b - a) * it / (River.steps - 1) }
                fun tip(y: Float): Float { val t = max(1 - (y - a) / ra, 1 - (b - y) / rb).coerceIn(0f, 1f); return sqrt(max(0f, 1 - t * t)) }
                val inner = ys.map { y -> if (i == 0) min(right(y) + GAP, 1 - EDGE) else max(left(y) - GAP, EDGE) }
                val outer = ys.mapIndexed { n, y -> val edge = if (i == 0) 1 - EDGE + wave(y, 6) else EDGE + wave(y, 7); inner[n] + (edge - inner[n]) * tip(y) }
                out += Stream(j?.other(id) ?: "", Run.BESIDE, j?.let { grain(it.other(id)) } ?: Grain.LINES, j?.strength ?: 0f, j, if (j == null) moreBeside else 0, a, b, if (i == 0) inner else outer, if (i == 0) outer else inner, if (j == null) 0f else .24f + .2f * j.strength)
            }
            if (moreBeside == 0) part(from, to, .11f, .11f, j) else { val cut = mid + half * .62f; part(from, cut, .11f, .03f, j); part(cut + .014f, to, .03f, .11f, null) }
        }
        // Where nothing runs in or out the band closes, round as a pool.
        val r = .11f; fun round(y: Float): Float { val d = if (!up && y - top < r) r - (y - top) else if (!down && bottom - y < r) r - (bottom - y) else return 0f; return r - sqrt(max(0f, r * r - d * d)) }
        val ys = List(River.steps) { top + (bottom - top) * it / (River.steps - 1) }
        return River(id, tall, top, bottom, ys.map { left(it) + round(it) }, ys.map { right(it) - round(it) }, out)
    }

    private const val EDGE = .02f
    private const val GAP = .022f
    /** The narrow stream that stands for the rest. */
    private const val MORE = .13f
    /** How far a stream runs under the band. */
    private const val LAP = .05f
}
