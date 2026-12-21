package ai.ebbflow.rhythm

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.SortedMap
import java.util.TreeMap

/**
 * Turns observations into the two shapes everything else reads: one value per day, and a 24-hour profile.
 *
 * Days are the person's days: each reading lands on the local date of its `at` in the zone it was taken
 * in. A reading that spans midnight counts on the day it started; importers that know better (sleep
 * belongs to the morning it ends) write a day-resolution observation instead.
 */
object Series {

    /** One value per local date for [key], rolled up by the signal's [DailyRollup]. Period records are skipped. */
    fun daily(observations: List<Observation>, key: String): SortedMap<LocalDate, Double> {
        val kind = Signals.kindOf(key)
        val byDay = TreeMap<LocalDate, MutableList<Observation>>()
        observations.activeOnly()
            .filter { it.key == key && it.res != Resolution.PERIOD }
            .forEach { byDay.getOrPut(localDate(it)) { mutableListOf() }.add(it) }
        val out = TreeMap<LocalDate, Double>()
        for ((day, readings) in byDay) {
            out[day] = when (kind.rollup) {
                DailyRollup.SUM -> readings.sumOf { it.value }
                DailyRollup.MEAN -> readings.map { it.value }.average()
                DailyRollup.LAST -> readings.maxBy { it.atMs }.value
            }
        }
        return out
    }

    /**
     * When in the day a signal happens. For summed signals it is the share of the total that falls in each
     * hour (sums to 1); for levels it is the mean value in each hour. Hours with no readings are null.
     * Only sample- and session-resolution readings carry an hour; day records never promote to an hour.
     */
    fun hourly(observations: List<Observation>, key: String): List<Double?> {
        val kind = Signals.kindOf(key)
        val buckets = Array(24) { mutableListOf<Double>() }
        observations.activeOnly()
            .filter { it.key == key && (it.res == Resolution.SAMPLE || it.res == Resolution.SESSION) }
            .forEach { buckets[localHour(it)].add(it.value) }
        if (buckets.all { it.isEmpty() }) return List(24) { null }
        return when (kind.rollup) {
            DailyRollup.SUM -> {
                val total = buckets.sumOf { b -> b.sum() }
                if (total == 0.0) List(24) { null } else buckets.map { if (it.isEmpty()) null else it.sum() / total }
            }
            DailyRollup.MEAN, DailyRollup.LAST -> buckets.map { if (it.isEmpty()) null else it.average() }
        }
    }

    fun keys(observations: List<Observation>): Set<String> = observations.activeOnly().mapTo(sortedSetOf()) { it.key }

    fun localDate(o: Observation): LocalDate = Instant.ofEpochMilli(o.atMs).atZone(ZoneId.of(o.zone)).toLocalDate()

    private fun localHour(o: Observation): Int = Instant.ofEpochMilli(o.atMs).atZone(ZoneId.of(o.zone)).hour
}
