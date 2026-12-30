package ai.ebbflow.eeg

import kotlin.math.abs
import kotlin.math.roundToInt

/** What the person was asked to do. */
enum class Asked { REST, CONCENTRATE }

/**
 * What the person's own rest and own concentrating look like in this signal, learnt from six minutes of each other in turn.
 *
 * Which way a band moves with effort differs between tasks and between people: around the ear, alpha fell in one lab task
 * and rose in the other ("Assessing focus through ear-EEG", 2023, PMC10565859). So no direction is assumed. The two examples decide it, and
 * [told] says how often they could be told apart on stretches that were left out of the learning.
 */
class OwnRest(
    private val weights: DoubleArray, private val rest: DoubleArray, /** From rest to concentrating along [weights]. */ private val apart: Double,
    /** Share of the left-out stretches that were told apart. Half is chance. */ val told: Double,
    val stretches: Int, val madeAt: Long,
) {
    /** 0 where the person's rest was, 1 where their concentrating was. [shift] is how far today's rest lies from the learnt one. */
    fun place(s: Shape, shift: DoubleArray = NONE): Double { val v = s.values; return (0..2).sumOf { weights[it] * (v[it] - rest[it] - shift[it]) } / apart }

    /** Where rest lies today, against where it lay when it was learnt. */
    fun shift(today: List<Shape>): DoubleArray = DoubleArray(3) { k -> today.map { it.values[k] }.average() - rest[k] }

    fun write(): String = (listOf(ALGO) + (weights + rest + doubleArrayOf(apart, told)).map { it.toString() } + listOf("$stretches", "$madeAt")).joinToString(" ")

    companion object {
        const val ALGO = "own-rest/1"
        val NONE = DoubleArray(3)
        /** Under this the two examples count as alike, and there is no reading. A coin reaches it on 24 stretches about once in ninety tries. */
        const val ENOUGH = 0.75

        fun read(text: String?): OwnRest? {
            val p = text?.split(' ') ?: return null; if (p.size != 11 || p[0] != ALGO) return null
            val n = p.subList(1, 9).map { it.toDoubleOrNull()?.takeIf { d -> d.isFinite() } ?: return null }
            return OwnRest(n.subList(0, 3).toDoubleArray(), n.subList(3, 6).toDoubleArray(), n[6].takeIf { it > 0 } ?: return null, n[7], p[9].toIntOrNull() ?: return null, p[10].toLongOrNull() ?: return null)
        }

        /** Null when there is too little to learn from. A result with [told] under [ENOUGH] must not be used for a reading. */
        fun learn(blocks: List<Pair<Asked, List<Shape>>>, now: Long): OwnRest? {
            val pairs = blocks.chunked(2).filter { it.size == 2 && it[0].first != it[1].first && it.all { b -> b.second.size >= STRETCH } }
            if (pairs.size < MIN_PAIRS) return null
            var right = 0; var all = 0
            for (i in pairs.indices) {
                val (w, from, apart) = fit(pairs.filterIndexed { k, _ -> k != i }.flatten()) ?: return null
                for ((asked, shapes) in pairs[i]) for (stretch in shapes.chunked(STRETCH).filter { it.size == STRETCH }) {
                    val at = stretch.map { s -> (0..2).sumOf { w[it] * (s.values[it] - from[it]) } / apart }.average()
                    all++; if ((at > 0.5) == (asked == Asked.CONCENTRATE)) right++
                }
            }
            val (w, from, apart) = fit(pairs.flatten()) ?: return null
            return OwnRest(w, from, apart, right.toDouble() / all, all, now)
        }

        /** About ten seconds: as long as the live reading looks back. */
        const val STRETCH = 10
        const val MIN_PAIRS = 3

        /** Fisher's line between the two, with the spread pulled towards round so that a few minutes are enough. */
        private fun fit(blocks: List<Pair<Asked, List<Shape>>>): Triple<DoubleArray, DoubleArray, Double>? {
            val of = Asked.entries.associateWith { a -> blocks.filter { it.first == a }.flatMap { b -> b.second.map { it.values } } }
            if (of.values.any { it.size < STRETCH }) return null
            val mean = of.mapValues { (_, l) -> DoubleArray(3) { k -> l.sumOf { it[k] } / l.size } }
            val n = of.values.sumOf { it.size }
            val s = Array(3) { i -> DoubleArray(3) { j -> of.entries.sumOf { (a, l) -> val m = mean.getValue(a); l.sumOf { (it[i] - m[i]) * (it[j] - m[j]) } } / n } }
            val round = (0..2).sumOf { s[it][it] } / 3; if (round <= 0) return null
            for (i in 0..2) for (j in 0..2) s[i][j] = s[i][j] * (1 - PULL) + if (i == j) round * PULL else 0.0
            val from = mean.getValue(Asked.REST); val to = mean.getValue(Asked.CONCENTRATE)
            val w = solve(s, DoubleArray(3) { to[it] - from[it] }) ?: return null
            val apart = (0..2).sumOf { w[it] * (to[it] - from[it]) }
            return if (apart > 1e-9) Triple(w, from, apart) else null
        }

        private const val PULL = 0.2

        private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
            val m = Array(3) { a[it] + b[it] }
            for (c in 0..2) {
                val p = (c..2).maxBy { abs(m[it][c]) }; if (abs(m[p][c]) < 1e-12) return null
                m[c] = m[p].also { m[p] = m[c] }
                for (r in 0..2) if (r != c) { val f = m[r][c] / m[c][c]; for (k in c..3) m[r][k] -= f * m[c][k] }
            }
            return DoubleArray(3) { m[it][3] / m[it][it] }
        }
    }
}

/** Walks someone through teaching it: rest and counting back by sevens, in turn, so that slow drift falls on both alike. */
class Teaching {
    data class Step(val index: Int, val asked: Asked, /** Seconds left in this step. */ val left: Int, /** Seconds of it that could be used. */ val good: Int, val from: Int?)

    private val blocks = List(ORDER.size) { mutableListOf<Shape>() }
    private var packets = 0L
    private val reader = ShapeReader()

    val total get() = ORDER.size
    val done get() = packets >= ORDER.size * BLOCK
    val step: Step get() { val i = (packets / BLOCK).toInt().coerceAtMost(ORDER.size - 1); val into = packets - i * BLOCK
        return Step(i, ORDER[i], ((BLOCK - into) / ShapeReader.RATE).roundToInt().coerceAtLeast(0), (blocks[i].size * ShapeReader.SECONDS).roundToInt(), FROM.getOrNull(ORDER.take(i).count { it == Asked.CONCENTRATE }).takeIf { ORDER[i] == Asked.CONCENTRATE }) }

    fun add(p: EegPacket) {
        if (done) return
        val i = (packets / BLOCK).toInt(); val into = packets % BLOCK
        if (into == 0L) reader.reset()
        packets++
        // The first seconds belong to changing over.
        reader.add(p)?.shape?.let { if (into >= CHANGE) blocks[i] += it }
    }

    fun result(now: Long): OwnRest? = OwnRest.learn(ORDER.mapIndexed { i, a -> a to blocks[i] }, now)

    companion object {
        val ORDER = listOf(Asked.REST, Asked.CONCENTRATE, Asked.CONCENTRATE, Asked.REST, Asked.REST, Asked.CONCENTRATE, Asked.CONCENTRATE, Asked.REST)
        private val FROM = listOf(300, 500, 400, 700)
        const val BLOCK_SECONDS = 45
        private const val BLOCK = (BLOCK_SECONDS * ShapeReader.RATE).toLong()
        private const val CHANGE = 5 * ShapeReader.RATE
    }
}
