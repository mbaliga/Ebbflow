package ai.ebbflow.rhythm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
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
 * Finds when signals changed. Each day, the last 7 days are compared with the 28 before them; a day is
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
        keys.flatMap { key -> detect(key, Series.daily(observations, key), observations) }
            .sortedWith(compareBy({ it.from }, { it.key }))

    private data class Flag(
        val day: LocalDate,
        val direction: Direction,
        val onset: LocalDate,
        val before: Double,
        val after: Double,
        val spread: Double,
    )

    private fun detect(key: String, days: Map<LocalDate, Double>, all: List<Observation>): List<ChangeEvent> {
        if (days.size < minReferenceDays + minRecentDays) return emptyList()
        val flags = days.keys.mapNotNull { day -> evaluate(day, days) }
        val unit = all.firstOrNull { it.key == key }?.unit ?: "value"
        val kind = Signals.kindOf(key, unit)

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
                unit = kind.unit.takeIf { it != "value" } ?: unit,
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

    private fun evaluate(day: LocalDate, days: Map<LocalDate, Double>): Flag? {
        val recentFrom = day.minusDays(recentDays - 1L)
        val refUntil = recentFrom.minusDays(1)
        val refFrom = refUntil.minusDays(referenceDays - 1L)
        val recent = days.filterKeys { it in recentFrom..day }
        val reference = days.filterKeys { it in refFrom..refUntil }.values.toList()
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
}
