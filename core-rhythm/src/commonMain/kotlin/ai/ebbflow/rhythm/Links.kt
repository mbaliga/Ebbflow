package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** How much [b] moves, in its own unit, when `a` moves by [per]: the difference between a quiet and a busy day of `a`. */
@Serializable
data class LinkSize(val per: Double, val b: Double, val low: Double, val high: Double)

/**
 * A link and how far it climbed. Each step has to be passed before the next is tried, and the first one a
 * link fails is where it stays: nobody is told that something predicts when it only moves together.
 */
@Serializable
data class LinkFinding(
    val a: String, val b: String,
    /** 0: the same day. 1: `b` the next day. */
    val lag: Int,
    val step: Step,
    /** Rank correlation with everything in [accounted] taken out. */
    val effect: Double,
    val n: Int,
    val from: String, val until: String,
    val size: LinkSize?,
    /** What was taken out: `weekday`, `drift`, `carry_over`, `day_before`, `kind:<id>`, or a signal. */
    val accounted: List<String>,
    /** Set when the link faded once this was taken out. */
    @SerialName("explained_by") val explainedBy: String? = null,
    /** Share of the forecast error that knowing `a` removed, on days it had not seen. Null when there were too few days to try. */
    val gain: Double? = null,
    val algo: String = LinkStudy.ALGO,
)

/**
 * Takes the links the graph found and asks two harder questions of each (steps E2 and E3 of
 * Baseline's evidence scale): is it still there next to the other likely reasons, and does it help to
 * forecast days it has never seen. Everything here is open and repeatable. It weighs one link at a time;
 * weighing many causes at once is not part of it.
 */
class LinkStudy(private val table: DayTable, private val mine: Mine, private val until: LocalDate) {
    private val likeness = Likeness(table, mine)
    private val kinds = HashMap<LocalDate, List<String>>()
    private fun kindsOn(d: LocalDate) = kinds.getOrPut(d) { likeness.kinds(d).map { it.id } }

    fun study(edges: List<GraphEdge>): List<LinkFinding> = edges.filter { e -> mine.words.none { it.say == LinkWord.Say.FORGET && it.about(e.a, e.b) } }.map(::study)

    fun study(e: GraphEdge): LinkFinding {
        val rows = rows(e.a, e.b, e.lag, until.minusDays(DAYS_E2 - 1L))
        val base = LinkFinding(e.a, e.b, e.lag, Step.E1, e.effect, e.n, rows.firstOrNull()?.day.toString(), rows.lastOrNull()?.day.toString(), null, e.conditionedOn)
        if (rows.size < MIN_ROWS) return base
        val calendar = calendar(rows)
        val reasons = reasons(rows, e)
        val held = partial(rows, calendar + reasons.map { it.second })
        val size = size(rows, calendar + reasons.map { it.second })
        val accounted = e.conditionedOn + reasons.map { it.first }
        if (!held.holds(e.effect)) {
            // Which one reason, on its own, takes most of it away.
            val by = reasons.map { (name, col) -> name to abs(partial(rows, calendar + listOf(col)).r) }.minByOrNull { it.second }
            return base.copy(accounted = accounted, effect = held.r, size = size, explainedBy = by?.takeIf { it.second < 0.7 * abs(e.effect) }?.first)
        }
        val two = base.copy(step = Step.E2, accounted = accounted, effect = held.r, size = size)
        val gain = forecast(e) ?: return two
        return if (gain.second) two.copy(step = Step.E3, gain = gain.first) else two.copy(gain = gain.first)
    }

    private class Row(val day: LocalDate, val x: Double, val y: Double, val before: Double)

    private fun rows(a: String, b: String, lag: Int, from: LocalDate): List<Row> {
        val x = table.comparable(a, until); val y = table.comparable(b, until)
        val mid = if (y.isEmpty()) 0.0 else Stats.median(y.values)
        return x.subMap(from, until.plusDays(1)).entries.mapNotNull { (d, v) -> y[d.plusDays(lag)]?.let { Row(d, v, it, y[d.plusDays(lag - 1)] ?: mid) } }
    }

    /** Level, weekday and slow drift: what the graph takes out of every pair. */
    private fun calendar(rows: List<Row>): List<DoubleArray> {
        val first = rows.first().day.toEpochDay(); val span = (rows.last().day.toEpochDay() - first).coerceAtLeast(1).toDouble()
        val t = rows.map { 2 * (it.day.toEpochDay() - first) / span - 1 }
        return listOf(DoubleArray(rows.size) { 1.0 }) + (2..7).map { dow -> column(rows) { if (it.day.dayOfWeek.isoDayNumber == dow) 1.0 else 0.0 } } + (1..3).map { p -> t.map { it.pow(p) }.toDoubleArray() }
    }

    /** The other likely reasons there is data for: the day before, kinds of day, and what the person named. */
    private fun reasons(rows: List<Row>, e: GraphEdge): List<Pair<String, DoubleArray>> = buildList {
        add(DAY_BEFORE to Stats.ranks(rows.map { it.before }).toDoubleArray())
        val own = mine.words.filter { it.say == LinkWord.Say.REASON && it.about(e.a, e.b) }.mapNotNull { it.reason }.filterNot(mine::off)
        val marked = rows.flatMap { kindsOn(it.day) }.groupingBy { it }.eachCount().filterValues { it >= 3 && it <= rows.size - 3 }.keys
        for (k in marked) {
            // A workout is not an outside reason for the minutes of that same workout.
            if (k == DayKind.TRAINING.id && (e.a in WORKOUT || e.b in WORKOUT)) continue
            add("kind:$k" to column(rows) { if (k in kindsOn(it.day)) 1.0 else 0.0 })
        }
        for (r in (own + listOf("day.length")).distinct()) {
            if (r.startsWith("kind:") || r == e.a || r == e.b) continue
            val days = table.comparable(r, until); val near = rows.mapNotNull { days[it.day] }
            if (near.size < rows.size * 2 / 3) continue
            val mid = Stats.median(near); add(r to Stats.ranks(rows.map { days[it.day] ?: mid }).toDoubleArray())
        }
    }

    private fun column(rows: List<Row>, of: (Row) -> Double) = DoubleArray(rows.size) { of(rows[it]) }

    private class Held(val r: Double, val p: Double) { fun holds(was: Double) = p < 0.05 && r * was > 0 && abs(r) >= MIN_HELD }

    private fun partial(rows: List<Row>, columns: List<DoubleArray>): Held {
        val x = Stats.residuals(Stats.ranks(rows.map { it.x }).toDoubleArray(), columns); val y = Stats.residuals(Stats.ranks(rows.map { it.y }).toDoubleArray(), columns)
        val r = Stats.pearson(x.toList(), y.toList()) ?: return Held(0.0, 1.0)
        val worth = worth(rows, x, y, columns.size)
        return Held((r * 1000).roundToLong() / 1000.0, Stats.erfc(abs(Stats.atanh(r.coerceIn(-0.999999, 0.999999))) * sqrt(worth - 3) / sqrt(2.0)))
    }

    /** How many separate looks the days are worth, once carry-over is counted (Bartlett). */
    private fun worth(rows: List<Row>, x: DoubleArray, y: DoubleArray, used: Int): Double {
        val at = rows.withIndex().associate { it.value.day.toEpochDay() to it.index }
        fun carry(v: DoubleArray, k: Int): Double {
            var s = 0.0; var n = 0
            for ((d, i) in at) at[d + k]?.let { s += v[i] * v[it]; n++ }
            val all = v.sumOf { it * it }
            return if (n < GraphBuilder.MIN_CARRY_PAIRS || all <= 0) 0.0 else (s / all).coerceIn(-1.0, 1.0)
        }
        val n = rows.size
        val inflation = 1 + 2 * (1..GraphBuilder.CARRY_DAYS).sumOf { k -> (1 - k.toDouble() / n) * carry(x, k) * carry(y, k) }
        return ((n - used) / maxOf(inflation, 1.0)).coerceAtLeast(GraphBuilder.MIN_WORTH)
    }

    /** In real units: extremes pulled in, everything accounted for taken out, and the range widened for carry-over. */
    private fun size(rows: List<Row>, columns: List<DoubleArray>): LinkSize? {
        val xs = rows.map { it.x }; val ys = rows.map { it.y }
        val per = Stats.quantile(xs, 0.8) - Stats.quantile(xs, 0.2)
        val step = nice(per); if (step <= 0) return null
        val x = Stats.residuals(tamed(xs), columns); val y = Stats.residuals(tamed(ys), columns)
        val xx = x.sumOf { it * it }; if (xx <= 1e-9) return null
        val slope = x.indices.sumOf { x[it] * y[it] } / xx
        val left = y.indices.sumOf { (y[it] - slope * x[it]).pow(2) }
        val worth = worth(rows, x, y, columns.size + 1)
        val free = (rows.size - columns.size - 1).coerceAtLeast(1)
        val se = sqrt(left / free / xx * (free / worth).coerceAtLeast(1.0))
        return LinkSize(step, slope * step, (slope - 1.96 * se) * step, (slope + 1.96 * se) * step)
    }

    private fun tamed(v: List<Double>): DoubleArray { val lo = Stats.quantile(v, 0.025); val hi = Stats.quantile(v, 0.975); return DoubleArray(v.size) { v[it].coerceIn(lo, hi) } }

    /**
     * Forecasts `b` one day at a time, always from earlier days only: once from the weekday, the day before, the last
     * four weeks and the kind of day, and once with `a` added. The share of the error `a` removed, and whether that is
     * more than luck. Null under [MIN_FORECAST] days.
     */
    private fun forecast(e: GraphEdge): Pair<Double, Boolean>? {
        val rows = rows(e.a, e.b, e.lag, until.minusDays(DAYS_E3 - 1L))
        if (rows.size < MIN_FORECAST) return null
        val y = tamed(rows.map { it.y }); val x = tamed(rows.map { it.x })
        val level = DoubleArray(rows.size) { i -> if (i == 0) y[0] else { var s = 0.0; var n = 0; for (j in maxOf(0, i - 28) until i) { s += y[j]; n++ }; s / n } }
        val training = column(rows) { if (DayKind.TRAINING.id in kindsOn(it.day)) 1.0 else 0.0 }.takeIf { t -> t.count { it > 0 } in 5..rows.size - 5 && e.a !in WORKOUT && e.b !in WORKOUT }
        val base = listOfNotNull(DoubleArray(rows.size) { 1.0 }, column(rows) { if (Perspective.isWeekend(it.day)) 1.0 else 0.0 }, column(rows) { it.before }, level, training)
        val start = rows.size / 2
        val gain = DoubleArray(rows.size - start); var without = 0.0; var with = 0.0
        for (t in start until rows.size) {
            val e0 = y[t] - guess(base, y, t); val e1 = y[t] - guess(base + listOf(x), y, t)
            gain[t - start] = e0 * e0 - e1 * e1; without += e0 * e0; with += e1 * e1
        }
        val n = gain.size; val mean = gain.average(); val v = gain.sumOf { (it - mean).pow(2) } / n
        if (v <= 0 || without <= 0) return 0.0 to false
        val carry = (1..2).sumOf { k -> (1 - k / 3.0) * (0 until n - k).sumOf { (gain[it] - mean) * (gain[it + k] - mean) } / n / v }
        val share = 1 - with / without
        return (share * 1000).roundToLong() / 1000.0 to (mean / sqrt(v * maxOf(1 + 2 * carry, 0.5) / n) > 1.645 && share >= MIN_GAIN)
    }

    /** Least squares on the rows before [t], then its forecast for row [t]. */
    private fun guess(columns: List<DoubleArray>, y: DoubleArray, t: Int): Double {
        val basis = mutableListOf<DoubleArray>(); var out = 0.0
        val left = DoubleArray(t + 1) { if (it < t) y[it] else 0.0 }
        for (c in columns) {
            val v = c.copyOf(t + 1)
            val size = sqrt((0 until t).sumOf { v[it] * v[it] })
            repeat(2) { for (b in basis) { var d = 0.0; for (i in 0 until t) d += v[i] * b[i]; for (i in 0..t) v[i] -= d * b[i] } }
            val norm = sqrt((0 until t).sumOf { v[it] * v[it] })
            if (norm <= 1e-7 * maxOf(size, 1.0)) continue
            for (i in 0..t) v[i] /= norm
            basis += v
            var d = 0.0; for (i in 0 until t) d += left[i] * v[i]
            for (i in 0 until t) left[i] -= d * v[i]
            out += d * v[t]
        }
        return out
    }

    companion object {
        const val ALGO = "ebbflow-links/1"
        const val DAY_BEFORE = "day_before"
        const val DAYS_E2 = 120
        const val DAYS_E3 = 365
        const val MIN_ROWS = 28
        const val MIN_FORECAST = 60
        const val MIN_HELD = 0.2
        const val MIN_GAIN = 0.03
        private val WORKOUT = setOf("exercise.minutes", "energy.active")

        /** A round step near [v]: 1, 2, 3 or 5 times a power of ten, or whole quarters of an hour. */
        fun nice(v: Double): Double {
            if (v <= 0) return 0.0
            val p = 10.0.pow(kotlin.math.floor(kotlin.math.log10(v)))
            return listOf(1.0, 2.0, 3.0, 5.0, 10.0).minBy { abs(it * p - v) } * p
        }
    }
}

@Serializable
data class Climb(val step: Step, val label: String, val passed: Boolean, /** Behind the info mark. */ val info: String)

/** The screen behind a link. */
@Serializable
data class LinkView(
    val a: String, val b: String, val lag: Int, val step: Step,
    /** `Late phone use > Sleep`: the earlier one first. For the same day there is no order and the sign is `·`. */
    val title: String,
    /** `+45 min` of a, and `−22 min` of b. */
    val per: String?, val effect: String?, val range: String?,
    val size: LinkSize?,
    val word: String,
    val climbs: List<Climb>,
    val accounted: List<String>, val explainedBy: String?,
    val days: Int, val dates: String,
    /** The person's word on it. */
    val say: LinkWord.Say? = null, val reason: String? = null,
    /** A test of this link: its id, and whether it has ended. */
    val test: String? = null, val tested: Boolean = false,
    val aloud: String,
) {
    /** The person put it away. One with a reason of theirs still counts. */
    val aside: Boolean get() = say == LinkWord.Say.NO || say == LinkWord.Say.FORGET

    companion object {
        fun of(f: LinkFinding, a: Analysis, tests: List<TestResult>): LinkView {
            val x = a.labelOf(f.a); val y = a.labelOf(f.b)
            val ux = Signals.kindOf(f.a, a.days.unit(f.a)).unit; val uy = Signals.kindOf(f.b, a.days.unit(f.b)).unit
            val word = a.mine.words.lastOrNull { it.about(f.a, f.b) }
            val test = tests.lastOrNull { it.test.from == f.a && it.test.result == f.b && it.test.lag == f.lag }
            val caused = test?.verdict == Verdict.LIKELY
            val step = if (caused) Step.E5 else f.step
            val per = f.size?.let { Say.size(f.a, it.per, ux) }; val effect = f.size?.let { Say.size(f.b, it.b, uy) }
            val range = f.size?.let { "${Say.size(f.b, minOf(it.low, it.high), uy)} to ${Say.size(f.b, maxOf(it.low, it.high), uy)}" }
            val now = a.today
            return LinkView(f.a, f.b, f.lag, step, if (f.lag == 0) "$x · $y" else "$x > $y", per, effect, range, f.size, Say.step(step),
                Step.entries.filter { it != Step.E4 }.map { s -> Climb(s, Say.step(s), if (s == Step.E5) caused else s <= f.step, Say.stepInfo(s)) },
                f.accounted.map { Say.reason(it, a::labelOf) }, f.explainedBy?.let { Say.reason(it, a::labelOf) }, f.n,
                runCatching { Say.days(LocalDate.parse(f.from), LocalDate.parse(f.until), now) }.getOrDefault(""), word?.say, word?.reason?.takeUnless(a.mine::off)?.let { Say.reason(it, a::labelOf) },
                test?.test?.id, test?.verdict != null && test.verdict != Verdict.RUNNING,
                listOfNotNull("$x and ${Say.inline(y)}", Say.step(step), effect?.let { "$per, $it" }, "${f.n} days").joinToString(", "))
        }
    }
}
