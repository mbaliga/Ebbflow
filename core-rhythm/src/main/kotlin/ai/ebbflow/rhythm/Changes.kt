package ai.ebbflow.rhythm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.util.SortedMap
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
    /** Median of the week where the change was largest. */
    val after: Double,
    /** after - before, in the signal's unit. */
    val size: Double,
    /** size divided by the earlier spread. */
    val spreads: Double,
    /** Days with a value inside the change. */
    val n: Int,
    @SerialName("grade") val grade: String = "E0",
) {
    val sentence: String
        get() = "Recorded: $label ${if (direction == Direction.UP) "rose" else "fell"} from about " +
            "${fmt(before)} to about ${fmt(after)} $unit, $from to $until."

    private fun fmt(x: Double) = if (abs(x) >= 100) "%.0f".format(x) else "%.1f".format(x)
}

/**
 * Finds when signals changed.
 *
 * For habits that skip days (practice, a workout) it is how often they happen that changes, so there the
 * share of days is compared: the last 14 days with the 28 before them.
 *
 * For everything else, each day, the last 7 days are compared with the 28 before them; a day is
 * flagged when the week's median moved by at least [threshold] spreads and at least [outsideShare] of the week sat outside
 * the earlier usual range on the same side. Consecutive flagged days in one direction make one change.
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

    fun detect(table: DayTable, keys: Collection<String> = table.keys): List<ChangeEvent> =
        keys.distinct().flatMap { key -> table.stretches(key).flatMap { detect(key, it, table.unit(key)) } }.sortedWith(compareBy({ it.from }, { it.key }))

    private data class Flag(
        val day: LocalDate,
        val direction: Direction,
        val onset: LocalDate,
        val before: Double,
        val after: Double,
        val spread: Double,
    )

    private fun detect(key: String, days: SortedMap<LocalDate, Double>, signalUnit: String): List<ChangeEvent> {
        if (days.size < minReferenceDays + minRecentDays) return emptyList()
        val kind = Signals.kindOf(key, signalUnit)
        val byFrequency = kind.absent == Absent.ZERO && days.values.count { it == 0.0 } >= 0.3 * days.size
        val flags = days.keys.mapNotNull { day -> if (byFrequency) howOften(day, days) else evaluate(day, days) }
        val unit = if (byFrequency) DAYS_A_WEEK else kind.unit.takeIf { it != "value" } ?: signalUnit

        val events = mutableListOf<ChangeEvent>()
        var run = mutableListOf<Flag>()
        fun close() {
            if (run.isEmpty()) return
            val first = run.first()
            val peak = run.maxBy { abs(it.after - it.before) }
            val from = first.onset
            val until = run.last().day
            events += ChangeEvent(
                key = key,
                label = kind.label,
                unit = unit,
                direction = first.direction,
                from = from.toString(),
                until = until.toString(),
                before = round(first.before),
                after = round(peak.after),
                size = round(peak.after - first.before),
                spreads = round((peak.after - first.before) / first.spread),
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
    private fun howOften(day: LocalDate, days: SortedMap<LocalDate, Double>): Flag? {
        val recentFrom = day.minusDays(FREQUENCY_DAYS - 1L)
        val recent = days.subMap(recentFrom, day.plusDays(1))
        val reference = days.subMap(recentFrom.minusDays(referenceDays.toLong()), recentFrom)
        if (recent.size < FREQUENCY_DAYS * 3 / 4 || reference.size < referenceDays * 3 / 4) return null
        val before = reference.values.count { it > 0 }
        val now = recent.values.count { it > 0 }
        val p = (before + 0.5) / (reference.size + 1.0)
        val up = now.toDouble() / recent.size > p
        val chance = if (up) 1 - Stats.binomialAtMost(now - 1, recent.size, p) else Stats.binomialAtMost(now, recent.size, p)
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

    private fun fit(days: List<Boolean>, p: Double): Double = days.sumOf { kotlin.math.ln(if (it) p else 1 - p) }

    private fun evaluate(day: LocalDate, days: SortedMap<LocalDate, Double>): Flag? {
        val recentFrom = day.minusDays(recentDays - 1L)
        val refFrom = recentFrom.minusDays(referenceDays.toLong())
        val recent = days.subMap(recentFrom, day.plusDays(1))
        val reference = days.subMap(refFrom, recentFrom).values.toList()
        if (recent.size < minRecentDays || reference.size < minReferenceDays) return null

        val before = Stats.median(reference)
        val after = Stats.median(recent.values.toList())
        val spread = Stats.robustSpread(reference, maxOf(abs(before) * 0.01, 1e-6))
        if (abs(after - before) < threshold * spread) return null

        val direction = if (after > before) Direction.UP else Direction.DOWN
        val low = Stats.quantile(reference, 0.1)
        val high = Stats.quantile(reference, 0.9)
        val outside = recent.filterValues { if (direction == Direction.UP) it > high else it < low }
        if (outside.size < ceil(outsideShare * recent.size)) return null

        return Flag(day, direction, outside.keys.min(), before, after, spread)
    }

    private fun round(x: Double): Double = Math.round(x * 10_000.0) / 10_000.0

    companion object {
        const val DAYS_A_WEEK = "days a week"
        private const val FREQUENCY_DAYS = 14
        /** The same record is looked at again every day, so a single look has to be very sure. */
        private const val FREQUENCY_CHANCE = 0.001
    }
}
