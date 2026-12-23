package ai.ebbflow.rhythm

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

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

/** Where one day stands among days like it. */
data class DayInPerspective(
    val key: String,
    val day: LocalDate,
    val value: Double,
    /** Set while the day is still going: the others are counted up to the same hour. */
    val upToHour: Int?,
    /** The same weekday, over the last [Perspective.WEEKS] weeks. */
    val sameWeekday: DayGroup,
    /** Every weekday, or every weekend day, over the same weeks. */
    val sameKind: DayGroup,
) {
    val below: Int get() = sameWeekday.days.count { it.second < value }
    val above: Int get() = sameWeekday.days.count { it.second > value }

    /** One plain line, so nobody needs to know how to read a box plot. Null when there is nothing to compare. */
    fun reading(): String? {
        val n = sameWeekday.days.size
        if (n < 3) return null
        val name = sameWeekday.label
        return when {
            below == n -> "Higher than all of your last $n $name"
            above == n -> "Lower than all of your last $n $name"
            below == 0 && above == 0 && value == 0.0 -> "None so far, as on your last $n $name"
            below == 0 && above == 0 -> "The same as your last $n $name"
            below >= above && below * 4 >= n * 3 -> "Higher than $below of your last $n $name"
            above > below && above * 4 >= n * 3 -> "Lower than $above of your last $n $name"
            else -> "Much like your last $n $name"
        }
    }
}

/** Puts days next to days of the same kind, across weeks and months. */
object Perspective {
    const val WEEKS = 12

    /**
     * [day] against earlier days. While a day is still going, pass the readings of the compared days in
     * [readings] and the hour now: a counter is then compared with where the others stood at that hour,
     * because a morning always looks low next to whole days.
     */
    fun of(table: DayTable, key: String, day: LocalDate, readings: List<Observation> = emptyList(), hourNow: Int? = null, weeks: Int = WEEKS): DayInPerspective? {
        val soFar = hourNow != null && Signals.kindOf(key).rollup == DailyRollup.SUM && readings.any { it.key == key && it.res != Resolution.DAY }
        val from = day.minusWeeks(weeks.toLong())
        val days = table.comparable(key, day).subMap(from, day.plusDays(1)).let { whole ->
            if (soFar) upTo(readings, key, hourNow!!, whole.keys) else whole
        }
        val value = days[day] ?: return null
        val before = days.entries.filter { it.key < day }.map { it.key to it.value }
        return DayInPerspective(
            key, day, value, hourNow.takeIf { soFar },
            sameWeekday = DayGroup(plural(day.dayOfWeek), before.filter { it.first.dayOfWeek == day.dayOfWeek }),
            sameKind = DayGroup(if (isWeekend(day)) "weekend days" else "weekdays", before.filter { isWeekend(it.first) == isWeekend(day) }),
        )
    }

    /** Monday to Sunday, each with its own days, over the [weeks] weeks before [until]. */
    fun byWeekday(table: DayTable, key: String, until: LocalDate, weeks: Int = WEEKS): List<DayGroup> {
        val days = table.comparable(key, until).subMap(until.minusWeeks(weeks.toLong()).plusDays(1), until.plusDays(1))
        return DayOfWeek.entries.map { dow ->
            DayGroup(dow.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), days.entries.filter { it.key.dayOfWeek == dow }.map { it.key to it.value })
        }
    }

    /** The last [months] calendar months that have days, oldest first, optionally for one weekday only. */
    fun byMonth(table: DayTable, key: String, until: LocalDate, months: Int = 12, only: DayOfWeek? = null): List<DayGroup> {
        val last = YearMonth.from(until)
        return (months - 1 downTo 0).map { last.minusMonths(it.toLong()) }.mapNotNull { m ->
            val days = table.comparable(key, until).subMap(m.atDay(1), minOf(m.atEndOfMonth(), until).plusDays(1)).entries
                .filter { only == null || it.key.dayOfWeek == only }.map { it.key to it.value }
            if (days.isEmpty()) null else DayGroup(m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), days)
        }
    }

    private fun upTo(readings: List<Observation>, key: String, hour: Int, days: Set<LocalDate>): java.util.SortedMap<LocalDate, Double> {
        val out = java.util.TreeMap<LocalDate, Double>()
        days.forEach { out[it] = 0.0 }
        readings.activeOnly().filter { it.key == key && it.res != Resolution.DAY && it.res != Resolution.PERIOD }.forEach { o ->
            val d = Series.localDate(o)
            if (d in days && Series.localHour(o) < hour) out.merge(d, o.value, Double::plus)
        }
        return out
    }

    fun isWeekend(day: LocalDate) = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY

    private fun plural(dow: DayOfWeek) = dow.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + "s"
}
