package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate

/**
 * Turns observations into the two shapes everything else reads: one value per day, and a 24-hour profile.
 *
 * Days are the person's days: each reading lands on the local date of its `at` in the zone it was taken
 * in. A reading that spans midnight counts on the day it started; importers that know better (sleep
 * belongs to the morning it ends) write a day-resolution observation instead.
 */
object Series {

    /** One value per local date for [key], rolled up by the signal's [DailyRollup]. Period records are skipped. */
    fun daily(observations: List<Observation>, key: String): DayValues {
        val kind = Signals.kindOf(key)
        val byDay = HashMap<LocalDate, MutableList<Observation>>()
        observations.activeOnly()
            .filter { it.key == key && it.res != Resolution.PERIOD }
            .forEach { byDay.getOrPut(localDate(it)) { mutableListOf() }.add(it) }
        val out = HashMap<LocalDate, Double>()
        for ((day, readings) in byDay) {
            out[day] = when (kind.rollup) {
                DailyRollup.SUM -> readings.sumOf { it.value }
                DailyRollup.MEAN -> readings.map { it.value }.average()
                DailyRollup.LAST -> readings.maxBy { it.atMs }.value
            }
        }
        return DayValues.of(out)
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

    fun keys(observations: List<Observation>): Set<String> = observations.activeOnly().map { it.key }.distinct().sorted().toSet()

    fun localDate(o: Observation): LocalDate = localDay(o.atMs, Zones.of(o.zone))

    fun localHour(o: Observation): Int = localTime(o.atMs, Zones.of(o.zone)).hour
}
