package ai.ebbflow.rhythm

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.LocalDate

/**
 * How a set of days is spread out: a box and its whiskers, as in viz-kit's `box`.
 *
 * The box holds the middle half of the days and the line in it is the middle day. The whiskers reach the
 * furthest day within one and a half boxes; days beyond them stand alone in [outliers].
 */
data class Spread(
    val n: Int,
    val whiskerLow: Double,
    val q1: Double,
    val median: Double,
    val q3: Double,
    val whiskerHigh: Double,
    val outliers: List<Double>,
) {
    companion object {
        /** Null when there are too few days for a box to mean anything: draw the days themselves then. */
        fun of(values: Collection<Double>, atLeast: Int = MIN_FOR_BOX): Spread? {
            if (values.size < maxOf(atLeast, 1)) return null
            val v = values.sorted()
            val q1 = Stats.quantile(v, 0.25); val q3 = Stats.quantile(v, 0.75)
            val reach = 1.5 * (q3 - q1)
            val inside = v.filter { it >= q1 - reach && it <= q3 + reach }
            return Spread(v.size, minOf(inside.first(), q1), q1, Stats.median(v), q3, maxOf(inside.last(), q3),
                v.filter { it < q1 - reach || it > q3 + reach })
        }

        /** A box drawn from four Mondays can mislead; from eight days on its corners rest on real days. */
        const val MIN_FOR_BOX = 8
    }
}

/** A group of like days, with every day kept so a view can always show them as dots. */
data class DayGroup(val label: String, val days: List<Pair<LocalDate, Double>>) {
    val spread: Spread? = Spread.of(days.map { it.second })
}

/** Puts days next to days of the same kind, across weeks and months. */
object Perspective {
    const val WEEKS = 12

    /** Monday to Sunday, each with its own days, over the [weeks] weeks before [until]. */
    fun byWeekday(table: DayTable, key: String, until: LocalDate, weeks: Int = WEEKS): List<DayGroup> {
        val days = table.comparable(key, until).subMap(until.minusWeeks(weeks.toLong()).plusDays(1), until.plusDays(1))
        return DayOfWeek.entries.map { dow ->
            DayGroup(DayNames.week()[dow.isoDayNumber - 1], days.entries.filter { it.key.dayOfWeek == dow }.map { it.key to it.value })
        }
    }

    /** The last [months] calendar months that have days, oldest first, optionally for one weekday only. */
    fun byMonth(table: DayTable, key: String, until: LocalDate, months: Int = 12, only: DayOfWeek? = null): List<DayGroup> {
        val last = YearMonth.from(until)
        return (months - 1 downTo 0).map { last.minusMonths(it.toLong()) }.mapNotNull { m ->
            val days = table.comparable(key, until).subMap(m.atDay(1), minOf(m.atEndOfMonth(), until).plusDays(1)).entries
                .filter { only == null || it.key.dayOfWeek == only }.map { it.key to it.value }
            if (days.isEmpty()) null else DayGroup(DayNames.month(m.monthValue), days)
        }
    }

    fun isWeekend(day: LocalDate) = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
}
