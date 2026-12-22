package ai.ebbflow.rhythm

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * The person's signal graph (personal-data-repo spec §7): nodes are signals at a resolution, edges are
 * claims with their evidence grade, n, window, lag and what they were conditioned on.
 *
 * Ebbflow's open engine writes `association` at most (E1, "Associated with"). An edge is written only
 * when it has enough days, a meaningful size, and survives a false-discovery correction across every
 * pair tested, so a graph of 20 signals does not fill with chance links. Nothing here says one signal
 * causes another; Baseline Advanced or a named study may add stronger edges of its own.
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
    @EncodeDefault val grade: String = "association",
    val n: Int,
    /** Spearman's rank correlation of a (day d) with b (day d + lag). */
    val effect: Double,
    @EncodeDefault val unit: String = "spearman_rho",
    val ci: List<Double>,
    /** Days between a and b: 0 = same day, 1 = a on one day, b the next. */
    val lag: Int,
    @EncodeDefault val res: Resolution = Resolution.DAY,
    @EncodeDefault @SerialName("conditioned_on") val conditionedOn: List<String> = emptyList(),
    @EncodeDefault val algo: String = ALGO,
) {
    fun sentence(labelOf: (String) -> String): String {
        val more = if (effect > 0) "higher" else "lower"
        val whenB = if (lag == 0) "the same day" else "the next day"
        return "Associated with: on days with more ${labelOf(a)}, ${labelOf(b)} was $more $whenB " +
            "(${n} days, not adjusted for anything else)."
    }

    companion object {
        const val ALGO = "ebbflow-graph/1"
    }
}

class GraphBuilder(
    private val minDays: Int = 14,
    private val minEffect: Double = 0.3,
    private val falseDiscoveryRate: Double = 0.1,
    private val lags: List<Int> = listOf(0, 1),
) {
    fun build(observations: List<Observation>, from: LocalDate, until: LocalDate): SignalGraph {
        val series = Series.keys(observations).associateWith { key ->
            Series.daily(observations, key).filterKeys { it in from..until }
        }.filterValues { it.size >= minDays }

        val nodes = series.map { (key, days) ->
            val unit = observations.first { it.key == key }.unit
            val kind = Signals.kindOf(key, unit)
            GraphNode(key, kind.label, kind.unit.takeIf { it != "value" } ?: unit, kind.category, n = days.size)
        }

        data class Candidate(val a: String, val b: String, val lag: Int, val n: Int, val r: Double, val p: Double)

        val candidates = mutableListOf<Candidate>()
        val keys = series.keys.sorted()
        for (a in keys) for (b in keys) {
            if (a == b || mechanicallyLinked(a, b)) continue
            for (lag in lags) {
                if (lag == 0 && a > b) continue // same-day links are symmetric; test each pair once
                val pairs = series.getValue(a).mapNotNull { (day, va) ->
                    series.getValue(b)[day.plusDays(lag.toLong())]?.let { vb -> va to vb }
                }
                if (pairs.size < minDays) continue
                val r = Stats.spearman(pairs.map { it.first }, pairs.map { it.second }) ?: continue
                candidates += Candidate(a, b, lag, pairs.size, r, Stats.correlationP(r, pairs.size))
            }
        }

        val survives = Stats.benjaminiHochberg(candidates.map { it.p }, falseDiscoveryRate)
        val edges = candidates.filterIndexed { i, c -> survives[i] && kotlin.math.abs(c.r) >= minEffect }
            .map { c ->
                val (lo, hi) = Stats.correlationInterval(c.r, c.n)!!
                GraphEdge(c.a, c.b, n = c.n, effect = round(c.r), ci = listOf(round(lo), round(hi)), lag = c.lag)
            }
            .sortedByDescending { kotlin.math.abs(it.effect) }

        val window = BaselineFile.Window(from.toString(), until.toString(), (until.toEpochDay() - from.toEpochDay() + 1).toInt())
        return SignalGraph(nodes.sortedBy { it.id }, edges, window, candidates.size)
    }

    private val PRODUCERS = setOf("eeg", "liftoff", "runout", "bocal")

    /**
     * Pairs that move together by construction (distance is counted from steps; an app's minutes are part
     * of phone use). Showing them would be true and useless, so they are not tested.
     */
    private fun mechanicallyLinked(a: String, b: String): Boolean {
        val pair = setOf(a, b)
        if (pair == setOf("steps", "distance") || pair == setOf("steps", "energy.active") ||
            pair == setOf("distance", "energy.active")
        ) return true
        val appKey = { k: String -> k.startsWith(Signals.APP_MINUTES_PREFIX) }
        if ((appKey(a) && b == "screen.minutes") || (appKey(b) && a == "screen.minutes")) return true
        if (appKey(a) && appKey(b)) return true
        // Two counts from one app (minutes and sessions of the same listening) move together by construction.
        val app = { k: String -> k.substringBefore('.').takeIf { it in PRODUCERS || Signals.isDeclared(k) } }
        if (app(a) != null && app(a) == app(b)) return true
        return false
    }

    private fun round(x: Double): Double = Math.round(x * 1000.0) / 1000.0
}
