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
) {
    val keys: Set<String> get() = values.keys

    fun days(key: String): SortedMap<LocalDate, Double> = values[key] ?: TreeMap()

    fun unit(key: String): String = units[key] ?: "value"

    fun only(keys: Collection<String>): DayTable = DayTable(values.filterKeys { it in keys }, units)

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
