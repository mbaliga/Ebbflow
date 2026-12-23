package ai.ebbflow.rhythm

import java.time.LocalDate
import java.util.SortedMap
import java.util.TreeMap

/**
 * Which days each source was alive, by source name (`Observation.src`).
 *
 * A day with no practice and a day when nobody was looking are both missing from a record, and they mean
 * opposite things. Coverage tells them apart: on a covered day a signal of [Absent.ZERO] kind that has no
 * reading was really zero; on any other day it is unknown and stays missing.
 */
class Coverage(private val bySrc: Map<String, Set<LocalDate>> = emptyMap()) {
    fun days(srcs: Collection<String>): Set<LocalDate> = srcs.flatMapTo(HashSet()) { bySrc[it].orEmpty() }

    companion object { val NONE = Coverage() }
}

/**
 * One value per signal per local day: what the normal, the changes and the graph are worked out from.
 *
 * The app fills it from day totals its database adds up, so a record of many years never has to be loaded
 * reading by reading. [of] builds the same table from readings, for tests and small records.
 */
class DayTable(
    private val values: Map<String, SortedMap<LocalDate, Double>>,
    private val units: Map<String, String> = emptyMap(),
    /** When a signal began to be told by another device ([SourceShifts]). */
    val shifts: Map<String, List<SourceShift>> = emptyMap(),
) {
    val keys: Set<String> get() = values.keys

    fun days(key: String): SortedMap<LocalDate, Double> = values[key] ?: TreeMap()

    fun unit(key: String): String = units[key] ?: "value"

    fun only(keys: Collection<String>): DayTable = DayTable(values.filterKeys { it in keys }, units, shifts.filterKeys { it in keys })

    /**
     * [days] as the device in use on [until] would have told them. Days from an earlier device are moved by
     * the difference the two showed while both were worn. If they never were, the earlier days are left
     * out: a day that cannot be compared must not pass for a normal one.
     */
    fun comparable(key: String, until: LocalDate = LocalDate.MAX): SortedMap<LocalDate, Double> = stretches(key, until).lastOrNull() ?: TreeMap()

    /** The record cut where the device changed and the two cannot be compared; each part is comparable within itself. */
    fun stretches(key: String, until: LocalDate = LocalDate.MAX): List<SortedMap<LocalDate, Double>> {
        val all = days(key).let { if (until == LocalDate.MAX) it else it.headMap(until.plusDays(1)) }
        val ratio = Signals.kindOf(key).rollup == DailyRollup.SUM
        val out = ArrayDeque<SortedMap<LocalDate, Double>>()
        var end = until.let { if (it == LocalDate.MAX) it else it.plusDays(1) }
        var part = TreeMap<LocalDate, Double>(); var move = if (ratio) 1.0 else 0.0
        fun take(from: LocalDate?) { (if (from == null) all.headMap(end) else all.subMap(from, end)).forEach { (d, v) -> part[d] = if (ratio) v * move else v + move } }
        for (s in shifts[key].orEmpty().filter { it.date < end }.sortedByDescending { it.day }) {
            take(s.date); end = s.date
            if (s.offset == null) { if (part.isNotEmpty()) out.addFirst(part); part = TreeMap(); move = if (ratio) 1.0 else 0.0 }
            else if (ratio) move *= s.offset else move += s.offset
        }
        take(null)
        if (part.isNotEmpty()) out.addFirst(part)
        return out.toList()
    }

    companion object {
        fun of(observations: List<Observation>, coverage: Coverage = Coverage.NONE): DayTable {
            val active = observations.activeOnly()
            val byKey = active.groupBy { it.key }
            return DayTable(
                byKey.mapValues { (key, rows) ->
                    withZeros(key, Series.daily(rows, key), coverage.days(rows.mapTo(HashSet()) { it.src }))
                },
                byKey.mapValues { (_, rows) -> rows.first().unit },
            )
        }

        /** From settled days ([Resolver]) and, for signals only one source can tell, from [plain]. */
        fun of(resolved: List<Resolved>, plain: DayTable = DayTable(emptyMap()), coverage: Set<LocalDate> = emptySet()): DayTable {
            val byKey = resolved.groupBy { it.key }
            return DayTable(
                plain.values + byKey.mapValues { (key, rows) -> withZeros(key, rows.associateTo(TreeMap()) { it.day to it.value }, coverage) },
                plain.units + byKey.mapValues { (_, rows) -> rows.first().unit },
                byKey.mapValues { (key, rows) -> SourceShifts.find(key, rows) }.filterValues { it.isNotEmpty() },
            )
        }

        /**
         * Adds a zero for each covered day after the signal's first reading that has none, for signals
         * where nothing recorded means it did not happen. Days before the first reading stay unknown: the
         * person may not have had the app, or the habit, yet.
         */
        fun withZeros(key: String, days: SortedMap<LocalDate, Double>, covered: Set<LocalDate>): SortedMap<LocalDate, Double> {
            if (days.isEmpty() || covered.isEmpty() || Signals.kindOf(key).absent != Absent.ZERO) return days
            val first = days.firstKey()
            val out = TreeMap(days)
            covered.forEach { d -> if (d > first) out.putIfAbsent(d, 0.0) }
            return out
        }
    }
}
