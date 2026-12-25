package ai.ebbflow.rhythm

import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.ceil

@Serializable
enum class Direction { @SerialName("up") UP, @SerialName("down") DOWN }

/**
 * A stretch of days when a signal sat away from the normal that came before it.
 *
 * This is a description of the record (evidence grade E0, "Recorded"), not an explanation. It says
 * when the change started, how long it held and how big it was; it never says why.
 */
@Serializable
data class ChangeEvent(
    val key: String,
    val label: String,
    val unit: String,
    val direction: Direction,
    /** The first day of the change: the first day in the triggering week that sat outside the usual range. */
    val from: String,
    /** The last day the change was still detected. */
    val until: String,
    /** Median of the 28 days before the change. */
    val before: Double,
    /** Median from its first day to its last. */
    val after: Double,
    /** after - before, in the signal's unit. */
    val size: Double,
    /** size divided by the earlier spread. */
    val spreads: Double,
    /** Days with a value inside the change. */
    val n: Int,
    @SerialName("grade") val grade: String = "E0",
)

/**
 * Finds when signals changed.
 *
 * For habits that skip days (practice, a workout) it is how often they happen that changes, so there the
 * share of days is compared: the last 14 days, or 28, with the 28 before them.
 *
 * For everything else, each day, the last 7 days are compared with the 28 before them; a day is
 * flagged when the week's median moved by at least [threshold] spreads and at least [outsideShare] of the week sat outside
 * the earlier usual range on the same side. What is noisy from one day to the next needs a longer look:
 * two weeks that rank clearly above or below the four before them. What the body alone sets drifts by itself, so there only
 * the short look counts, and it has to move further where one day carries over to the next. Consecutive flagged
 * days in one direction make one change.
 */
class ChangeDetector(
    private val referenceDays: Int = 28,
    private val recentDays: Int = 7,
    private val minReferenceDays: Int = 14,
    private val minRecentDays: Int = 4,
    private val threshold: Double = 2.0,
    private val outsideShare: Double = 0.7,
) {
    fun detect(observations: List<Observation>, keys: Collection<String> = Series.keys(observations)): List<ChangeEvent> =
        detect(DayTable.of(observations), keys)

    /** Up to and with [until]: a day that isn't over is no evidence of anything. */
    fun detect(table: DayTable, keys: Collection<String> = table.keys, until: LocalDate = DayTable.FAR): List<ChangeEvent> =
        keys.distinct().flatMap { key -> table.stretches(key, until).flatMap { detect(key, it, table.unit(key)) } }.sortedWith(compareBy({ it.from }, { it.key }))

    private data class Flag(
        val day: LocalDate,
        val direction: Direction,
        val onset: LocalDate,
        val before: Double,
        val after: Double,
        val spread: Double,
    )

    private fun detect(key: String, days: DayValues, signalUnit: String): List<ChangeEvent> {
        if (days.size < minReferenceDays + minRecentDays) return emptyList()
        val kind = Signals.kindOf(key, signalUnit)
        val byFrequency = kind.absent == Absent.ZERO && days.values.count { it == 0.0 } >= 0.3 * days.size
        // Weekends are their own thing: left in, they pass for noise and hide what moved.
        val plain = if (byFrequency || Say.isVital(key)) days else weekless(days)
        val flags = days.keys.mapNotNull { day -> if (byFrequency) howOften(day, days, FREQUENCY_DAYS) ?: howOften(day, days, FREQUENCY_LONG)
            else evaluate(day, days, Say.isVital(key), kind.absent == Absent.ZERO) ?: if (Say.isVital(key)) null else slowly(day, days, plain, LONG_DAYS) ?: slowly(day, days, plain, referenceDays) }
        val unit = if (byFrequency) DAYS_A_WEEK else kind.unit.takeIf { it != "value" } ?: signalUnit

        val events = mutableListOf<ChangeEvent>()
        var run = mutableListOf<Flag>()
        fun close() {
            if (run.isEmpty()) return
            val first = run.first()
            val from = first.onset
            fun level(a: LocalDate, b: LocalDate): Double? = days.subMap(a, b.plusDays(1)).values.toList().takeIf { it.isNotEmpty() }?.let { v -> if (byFrequency) 7.0 * v.count { it > 0 } / v.size else Stats.median(v) }
            val now = level(from, run.last().day) ?: run.last().after
            // It lasts for as long as things stay nearer to the new than to the old, also after four weeks have made the new usual.
            // An odd week, ill or away, doesn't end what has lasted a month; what lasted a week is over after five days.
            val look = if (byFrequency) FREQUENCY_DAYS else recentDays; var until = run.last().day; var off = 0
            var seen = until
            for (d in days.tailMap(until.plusDays(1)).keys) {
                // Nobody knows what went on in weeks without a reading.
                if (d > seen.plusDays(LONG_DAYS + 0L)) break; seen = d
                val then = level(d.minusDays(look - 1L), d) ?: continue; if (abs(then - now) <= abs(then - first.before)) { until = d; off = 0 } else if (++off > ((until.toEpochDay() - from.toEpochDay() + 1) / 2).toInt().coerceIn(5, LONG_DAYS)) break }
            until = lastOf(days, from, until, first.before, now, byFrequency, if (Say.isVital(key)) 2.0 else 3.0)
            val after = level(from, until) ?: now
            if (!byFrequency && abs(after - first.before) < first.spread / 2) { run = mutableListOf(); return }
            val last = events.lastOrNull()
            // The same change, seen again before the first was over.
            if (last != null && last.direction == first.direction && from.toString() <= LocalDate.parse(last.until).plusDays(look.toLong()).toString()) {
                val end = maxOf(LocalDate.parse(last.until), until); val all = level(LocalDate.parse(last.from), end) ?: after
                events[events.lastIndex] = last.copy(until = end.toString(), after = round(all), size = round(all - last.before), spreads = if (last.size == 0.0) last.spreads else round(last.spreads * (all - last.before) / last.size), n = days.keys.count { it in LocalDate.parse(last.from)..end })
                run = mutableListOf(); return
            }
            events += ChangeEvent(
                key = key,
                label = kind.label,
                unit = unit,
                direction = first.direction,
                from = from.toString(),
                until = until.toString(),
                before = round(first.before),
                after = round(after),
                size = round(after - first.before),
                spreads = round((after - first.before) / first.spread),
                n = days.keys.count { it in from..until },
            )
            run = mutableListOf()
        }
        for (flag in flags) {
            val last = run.lastOrNull()
            val continues = last != null && last.direction == flag.direction &&
                !flag.day.isAfter(last.day.plusDays(recentDays.toLong()))
            if (!continues) close()
            run += flag
        }
        close()
        return events
    }

    /** A habit that happens on clearly more, or fewer, days than it did in the four weeks before. */
    private fun howOften(day: LocalDate, days: DayValues, window: Int): Flag? {
        val recentFrom = day.minusDays(window - 1L)
        val recent = days.subMap(recentFrom, day.plusDays(1))
        val reference = days.subMap(recentFrom.minusDays(referenceDays.toLong()), recentFrom)
        if (recent.size < window * 3 / 4 || reference.size < referenceDays * 3 / 4) return null
        val before = reference.values.count { it > 0 }
        val now = recent.values.count { it > 0 }
        val p = (before + 0.5) / (reference.size + 1.0)
        val up = now.toDouble() / recent.size > p
        // Four weeks are no more certain than two or three: both sides are only a sample of how this person lives.
        val chance = drawn(before + now, recent.size, reference.size) { if (up) it >= now else it <= now }
        if (chance > FREQUENCY_CHANCE) return null
        // It began on the day that best splits the last two weeks into "as before" and "as now".
        val list = recent.entries.toList()
        val onset = list.indices.maxBy { i ->
            val a = list.subList(0, i).map { it.value > 0 }; val b = list.subList(i, list.size).map { it.value > 0 }
            fit(a, p) + fit(b, (b.count { it } + 0.5) / (b.size + 1.0))
        }
        return Flag(day, if (up) Direction.UP else Direction.DOWN, list[onset].key,
            7.0 * before / reference.size, 7.0 * now / recent.size, 7 * kotlin.math.sqrt(p * (1 - p) / recent.size))
    }

    /** The chance that of [yes] days, spread at random over both, a number that fits falls among the [n] recent ones. */
    private fun drawn(yes: Int, n: Int, m: Int, fits: (Int) -> Boolean): Double {
        fun choose(a: Int, b: Int): Double = (1..b).sumOf { kotlin.math.ln((a - b + it).toDouble() / it) }
        val all = choose(n + m, yes)
        return (maxOf(0, yes - m)..minOf(n, yes)).filter(fits).sumOf { kotlin.math.exp(choose(n, it) + choose(m, yes - it) - all) }
    }

    private fun fit(days: List<Boolean>, p: Double): Double = days.sumOf { kotlin.math.ln(if (it) p else 1 - p) }

    private fun evaluate(day: LocalDate, days: DayValues, drifts: Boolean, written: Boolean): Flag? {
        val recentFrom = day.minusDays(recentDays - 1L)
        val refFrom = recentFrom.minusDays(referenceDays.toLong())
        val recent = days.subMap(recentFrom, day.plusDays(1))
        val reference = days.subMap(refFrom, recentFrom).values.toList()
        // Of what can be nothing at all, three days say too little: they may be the three without.
        if (recent.size < (if (written) recentDays - 1 else minRecentDays) || reference.size < minReferenceDays) return null

        val before = Stats.median(reference)
        val after = Stats.median(recent.values.toList())
        val spread = Stats.robustSpread(reference, maxOf(abs(before) * 0.01, 1e-6))
        if (abs(after - before) < (if (drifts) threshold * carry(days.subMap(refFrom, recentFrom)).coerceAtMost(1.6) else threshold * 1.25) * spread) return null

        val direction = if (after > before) Direction.UP else Direction.DOWN
        val low = Stats.quantile(reference, 0.1)
        val high = Stats.quantile(reference, 0.9)
        val outside = recent.filterValues { if (direction == Direction.UP) it > high else it < low }
        if (outside.size < ceil(outsideShare * recent.size)) return null

        return Flag(day, direction, outside.keys.min(), before, after, spread)
    }

    /**
     * The last day of a change that is over: the days after it look like before. Three days of doubt are allowed, for a body
     * signal two, and for a habit it takes odds of twenty to one.
     */
    private fun lastOf(days: DayValues, from: LocalDate, until: LocalDate, before: Double, now: Double, often: Boolean, doubt: Double): LocalDate {
        val list = days.subMap(from, until.plusDays(1)).entries.toList(); if (list.size < 3) return until
        if (often) {
            // The first part at its own pace and the rest at the pace of before, next to all of it at one pace.
            val yes = list.map { it.value > 0 }; val p = (before / 7).coerceIn(0.03, 0.97)
            fun own(l: List<Boolean>) = fit(l, (l.count { it } + 0.5) / (l.size + 1.0))
            val cut = (1 until list.size).maxBy { own(yes.subList(0, it)) + fit(yes.subList(it, yes.size), p) }
            return if (own(yes.subList(0, cut)) + fit(yes.subList(cut, yes.size), p) - own(yes) >= doubt) list[cut - 1].key else until
        }
        val half = (before + now) / 2
        // How much more each day looks like the change than like before.
        val votes = list.map { (_, v) -> if ((v > half) == (now > before)) 1.0 else -1.0 }
        var tail = 0.0; var worst = 0.0; var cut = list.size
        for (i in list.indices.reversed()) { if (i == 0) break; tail += votes[i]; if (tail < worst) { worst = tail; cut = i } }
        return if (-worst >= doubt) list[cut - 1].key else until
    }

    /** [days] without what a weekend usually adds or takes away. */
    private fun weekless(days: DayValues): DayValues {
        val (end, week) = days.entries.partition { Perspective.isWeekend(it.key) }; if (end.size < 6 || week.size < 15) return days
        val gap = Stats.median(end.map { it.value }) - Stats.median(week.map { it.value })
        return DayValues.of(days.mapValues { (d, v) -> if (Perspective.isWeekend(d)) v - gap else v })
    }

    /** The last weeks next to the four before: ranks, so one wild day counts as one day. [raw] is what is told, [days] what is weighed. */
    private fun slowly(day: LocalDate, raw: DayValues, days: DayValues, window: Int): Flag? {
        val recentFrom = day.minusDays(window - 1L); val refFrom = recentFrom.minusDays(referenceDays.toLong())
        val recent = days.subMap(recentFrom, day.plusDays(1)); val earlier = days.subMap(refFrom, recentFrom); val reference = earlier.values.toList()
        if (recent.size < window * 3 / 4 || reference.size < referenceDays * 3 / 4) return null
        val before = Stats.median(reference); val after = Stats.median(recent.values.toList())
        val spread = Stats.robustSpread(reference, maxOf(abs(before) * 0.01, 1e-6))
        if (abs(after - before) < LONG_THRESHOLD * spread) return null
        val ranks = Stats.ranks(reference + recent.values); val n = recent.size.toDouble(); val m = reference.size.toDouble()
        val z = (ranks.drop(reference.size).sum() - n * (n + m + 1) / 2) / kotlin.math.sqrt(n * m * (n + m + 1) / 12) / carry(earlier)
        if (abs(z) < LONG_SURE || (z > 0) != (after > before)) return null
        // It began on the day after which the two weeks look most unlike the time before.
        val list = recent.entries.toList(); val half = (before + after) / 2
        val onset = list.indices.maxBy { i -> list.withIndex().sumOf { (k, e) -> val moved = (e.value > half) == (after > before); if ((k >= i) == moved) 1.0 else 0.0 } }
        return Flag(day, if (after > before) Direction.UP else Direction.DOWN, list[onset].key, Stats.median(raw.subMap(refFrom, recentFrom).values.toList()), Stats.median(raw.subMap(recentFrom, day.plusDays(1)).values.toList()), spread)
    }

    /** How much less a run of days is worth because each carries over to the next: 1 when it does not. */
    private fun carry(days: Map<LocalDate, Double>): Double {
        val pairs = days.entries.mapNotNull { (d, v) -> days[d.plusDays(1)]?.let { v to it } }; if (pairs.size < 10) return 1.0
        val r = (Stats.pearson(pairs.map { it.first }, pairs.map { it.second }) ?: 0.0).coerceIn(0.0, 0.7)
        return kotlin.math.sqrt((1 + r) / (1 - r))
    }

    private fun round(x: Double): Double = (x * 10_000.0).roundToLong() / 10_000.0

    companion object {
        const val DAYS_A_WEEK = "days a week"
        private const val FREQUENCY_DAYS = 14
        private const val FREQUENCY_LONG = 28
        private const val LONG_DAYS = 14
        private const val LONG_THRESHOLD = 0.8
        /** In standard errors. The record is looked at every day here too. */
        private const val LONG_SURE = 3.4
        /** The same record is looked at again every day, so a single look has to be very sure. */
        private const val FREQUENCY_CHANCE = 0.003
    }
}
