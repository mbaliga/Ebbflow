package ai.ebbflow.rhythm

import kotlin.math.roundToLong
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The person's signal graph (personal-data-repo spec §7): nodes are signals at a resolution, edges are
 * claims with their evidence grade, n, window, lag and what they were conditioned on.
 *
 * This builder writes E1 at most ("Associated with", Baseline ARCHITECTURE_V2). Two signals of one person
 * look linked for reasons that have nothing to do with each other: both differ at weekends, both drift
 * over a season, and both carry over from one day to the next, which makes ninety days far fewer than
 * ninety separate looks. So before two signals are compared, weekday and slow drift are taken out of
 * each, the number of days is cut down to what they are worth, and every pair tested is counted. Nothing
 * here says one signal causes another.
 */
@Serializable
data class SignalGraph(
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val window: BaselineFile.Window,
    /** Pairs tested, so a reader knows how many were looked at to find these edges. */
    val tested: Int,
)

@Serializable
data class GraphNode(
    val id: String,
    val label: String,
    val unit: String,
    val category: Category,
    val res: Resolution = Resolution.DAY,
    /** Days with a value in the window. */
    val n: Int,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class GraphEdge(
    val a: String,
    val b: String,
    /** Evidence grade, E0 to E5 (Baseline ARCHITECTURE_V2). */
    @EncodeDefault val grade: String = "E1",
    /** Days on which both had a value. */
    val n: Int,
    /** What those days are worth once carry-over from day to day is counted: always below [n]. */
    @SerialName("n_effective") val nEffective: Double,
    /** Rank correlation of a (day d) with b (day d + lag), after [conditionedOn] was taken out of both. */
    val effect: Double,
    @EncodeDefault val unit: String = "spearman_rho",
    val ci: List<Double>,
    /** Days between a and b: 0 = same day, 1 = a on one day, b the next. */
    val lag: Int,
    @EncodeDefault val res: Resolution = Resolution.DAY,
    @EncodeDefault @SerialName("conditioned_on") val conditionedOn: List<String> = listOf("weekday", "drift", "carry_over"),
    @EncodeDefault val algo: String = ALGO,
) {
    fun sentence(labelOf: (String) -> String): String {
        val more = if (effect > 0) "higher" else "lower"
        val whenB = if (lag == 0) "the same day" else "the next day"
        return "Associated with: on days with more ${labelOf(a)}, ${labelOf(b)} was $more $whenB " +
            "($n days, beyond what weekdays, slow drift and carry-over explain)."
    }

    companion object {
        const val ALGO = "ebbflow-graph/2"
    }
}

class GraphBuilder(
    /** Days a signal needs to be shown at all. */
    private val minDays: Int = 14,
    /** Days two signals need together before a link between them is considered. */
    private val minPairs: Int = 28,
    private val minEffect: Double = 0.3,
    private val falseDiscoveryRate: Double = 0.1,
    private val lags: List<Int> = listOf(0, 1),
) {
    fun build(observations: List<Observation>, from: LocalDate, until: LocalDate): SignalGraph =
        build(DayTable.of(observations), from, until)

    fun build(table: DayTable, from: LocalDate, until: LocalDate): SignalGraph {
        val series = table.keys.associateWith { key -> table.comparable(key, until).let { it.subMap(from, until.plusDays(1)) } }
            .filterValues { it.size >= minDays }

        val nodes = series.map { (key, days) ->
            val unit = table.unit(key)
            val kind = Signals.kindOf(key, unit)
            GraphNode(key, kind.label, kind.unit.takeIf { it != "value" } ?: unit, kind.category, n = days.size)
        }

        val cleaned = series.filterValues { it.size >= minPairs }.mapValues { (_, days) -> Cleaned.of(days, from, until) }
        val candidates = mutableListOf<Candidate>()
        val keys = cleaned.keys.sorted()
        for (a in keys) for (b in keys) {
            if (a == b || mechanicallyLinked(a, b)) continue
            for (lag in lags) {
                if (lag == 0 && a > b) continue // same-day links are symmetric; test each pair once
                compare(a, b, lag, cleaned.getValue(a), cleaned.getValue(b))?.let { candidates += it }
            }
        }

        val survives = Stats.benjaminiHochberg(candidates.map { it.p }, falseDiscoveryRate)
        val edges = candidates.filterIndexed { i, c -> survives[i] && abs(c.r) >= minEffect }
            .map { c ->
                val half = 1.96 / sqrt(c.worth - 3)
                val z = Stats.atanh(c.r.coerceIn(-LIMIT, LIMIT))
                GraphEdge(c.a, c.b, n = c.n, nEffective = (c.worth * 10).roundToLong() / 10.0, effect = round(c.r),
                    ci = listOf(round(Stats.tanh(z - half)), round(Stats.tanh(z + half))), lag = c.lag)
            }
            .sortedByDescending { abs(it.effect) }

        val window = BaselineFile.Window(from.toString(), until.toString(), (until.toEpochDay() - from.toEpochDay() + 1).toInt())
        return SignalGraph(nodes.sortedBy { it.id }, edges, window, candidates.size)
    }

    private data class Candidate(val a: String, val b: String, val lag: Int, val n: Int, val worth: Double, val r: Double, val p: Double)

    private fun compare(a: String, b: String, lag: Int, x: Cleaned, y: Cleaned): Candidate? {
        val xs = mutableListOf<Double>(); val ys = mutableListOf<Double>()
        for ((day, v) in x.left) y.left[day + lag]?.let { w -> xs += v; ys += w }
        val n = xs.size
        if (n < minPairs) return null
        val r = Stats.pearson(xs, ys) ?: return null
        // Bartlett: two series that each carry over are worth fewer days than they have.
        val inflation = 1 + 2 * (1..CARRY_DAYS).sumOf { k -> (1 - k.toDouble() / n) * x.carry[k - 1] * y.carry[k - 1] }
        val free = (n - EXPLAINED).toDouble()
        val worth = (free / maxOf(inflation, 1.0)).coerceAtLeast(MIN_WORTH)
        val p = Stats.erfc(abs(Stats.atanh(r.coerceIn(-LIMIT, LIMIT))) * sqrt(worth - 3) / sqrt(2.0))
        return Candidate(a, b, lag, n, worth, r, p)
    }

    /** A signal's ranked days with weekday and slow drift taken out, and how much each day carries over. */
    private class Cleaned(val left: Map<Long, Double>, val carry: DoubleArray) {
        companion object {
            fun of(days: Map<LocalDate, Double>, from: LocalDate, until: LocalDate): Cleaned {
                val at = days.keys.map { it.toEpochDay() }
                val span = (until.toEpochDay() - from.toEpochDay()).coerceAtLeast(1).toDouble()
                val t = at.map { 2 * (it - from.toEpochDay()) / span - 1 }
                val columns = listOf(DoubleArray(at.size) { 1.0 }) +
                    (2..7).map { dow -> days.keys.map { if (it.dayOfWeek.isoDayNumber == dow) 1.0 else 0.0 }.toDoubleArray() } +
                    (1..3).map { power -> t.map { it.pow(power) }.toDoubleArray() }
                val rest = Stats.residuals(Stats.ranks(days.values.toList()).toDoubleArray(), columns)
                val left = at.zip(rest.toList()).toMap()
                val variance = rest.sumOf { it * it } / rest.size
                val carry = DoubleArray(CARRY_DAYS) { i ->
                    val pairs = left.entries.mapNotNull { (d, v) -> left[d + i + 1]?.let { v * it } }
                    if (variance <= 0 || pairs.size < MIN_CARRY_PAIRS) 0.0
                    else (pairs.sum() / rest.size / variance).coerceIn(-1.0, 1.0)
                }
                return Cleaned(left, carry)
            }
        }
    }

    /**
     * Pairs that move together by construction (distance is counted from steps; an app's minutes are part
     * of phone use). Showing them would be true and useless, so they are not tested.
     */
    internal fun mechanicallyLinked(a: String, b: String): Boolean {
        val pair = setOf(a, b)
        if (a in WALKED && b in WALKED) return true
        // One sensor, or one night, told in several numbers.
        if (a in BEATS && b in BEATS || pair == setOf("hr", "hr.resting") || pair == setOf("exercise.minutes", "energy.active")) return true
        if (a in NIGHT && b in NIGHT) return true
        // Every count of using the phone rises with using the phone.
        val phone = { k: String ->
            k.startsWith("screen.") || k == "app.sessions" || k.startsWith(Signals.APP_KIND_PREFIX) || k.startsWith("phone.") || k.startsWith(Signals.APP_MINUTES_PREFIX) || k.startsWith("liftoff.")
        }
        if (phone(a) && phone(b)) return true
        // Two counts from one app (minutes and sessions of the same listening) move together by construction.
        val app = { k: String -> k.substringBefore('.').takeIf { it in PRODUCERS || Signals.isDeclared(k) } }
        if (app(a) != null && app(a) == app(b)) return true
        return false
    }

    private fun round(x: Double): Double = (x * 1000.0).roundToLong() / 1000.0

    companion object {
        private val PRODUCERS = setOf("eeg", "liftoff", "runout", "bocal")
        val WALKED = setOf("steps", "distance", "energy.active", "flights")
        val BEATS = setOf("hrv.rmssd", "hrv.sdnn")
        val NIGHT = setOf("sleep.minutes", "sleep.deep.minutes", "sleep.rem.minutes", "sleep.awake.minutes")
        const val CARRY_DAYS = 10
        const val MIN_CARRY_PAIRS = 10
        /** Weekday (6), drift (3) and level (1) each use up a day's worth of information. */
        const val EXPLAINED = 10
        const val MIN_WORTH = 5.0
        const val LIMIT = 0.999999
    }
}
