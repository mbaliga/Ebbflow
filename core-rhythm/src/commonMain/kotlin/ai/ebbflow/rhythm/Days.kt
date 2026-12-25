package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate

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
    values: Map<String, Map<LocalDate, Double>>,
    private val units: Map<String, String> = emptyMap(),
    /** When a signal began to be told by another device ([SourceShifts]). */
    val shifts: Map<String, List<SourceShift>> = emptyMap(),
    /** Which device told each day, and how any two of them differ. */
    private val devices: Map<String, DeviceDays> = emptyMap(),
) {
    private val values: Map<String, DayValues> = values.mapValues { DayValues.of(it.value) }
    val keys: Set<String> get() = values.keys

    fun days(key: String): DayValues = values[key] ?: DayValues.EMPTY

    /** The device that told [day], where there were several. */
    fun device(key: String, day: LocalDate): String? = devices[key]?.on(day)

    fun unit(key: String): String = units[key] ?: "value"

    /** From [from] on, a zero of [key] says nothing: nobody was asked. */
    fun withoutZeros(key: String, from: LocalDate): DayTable = if (key !in values) this else DayTable(values.mapValues { (k, v) -> if (k == key) v.filter { it.key < from || it.value != 0.0 } else v }, units, shifts, devices)

    fun only(keys: Collection<String>): DayTable = DayTable(values.filterKeys { it in keys }, units, shifts.filterKeys { it in keys }, devices.filterKeys { it in keys })

    /**
     * [days] as the device in use on [until] would have told them. Days from an earlier device are moved by
     * the difference the two showed while both were worn. If they never were, the earlier days are left
     * out: a day that cannot be compared must not pass for a normal one. The same goes for a single day another
     * device told: a watch that was left at home, or one of two worn by turns.
     */
    fun comparable(key: String, until: LocalDate = FAR): DayValues = stretches(key, until).lastOrNull() ?: DayValues.EMPTY

    /** The record cut where the device changed and the two cannot be compared; each part is comparable within itself. */
    fun stretches(key: String, until: LocalDate = FAR): List<DayValues> {
        val all = days(key).let { if (until == FAR) it else it.headMap(until.plusDays(1)) }
        val ratio = Signals.kindOf(key).rollup == DailyRollup.SUM
        val out = ArrayDeque<DayValues>()
        var end = until.let { if (it == FAR) it else it.plusDays(1) }
        var part = LinkedHashMap<LocalDate, Double>(); var move = if (ratio) 1.0 else 0.0
        val told = devices[key]
        fun take(from: LocalDate?, by: String?) { (if (from == null) all.headMap(end) else all.subMap(from, end)).forEach { (d, v) -> val own = if (told == null || by == null) 0.0 else told.off(d, by); if (own != null) part[d] = if (ratio) v * (if (own == 0.0) 1.0 else own) * move else v + own + move } }
        for (s in shifts[key].orEmpty().filter { it.date < end }.sortedByDescending { it.day }) {
            take(s.date, s.to); end = s.date
            if (s.offset == null) { if (part.isNotEmpty()) out.addFirst(DayValues.of(part)); part = LinkedHashMap(); move = if (ratio) 1.0 else 0.0 }
            else if (ratio) move *= s.offset else move += s.offset
        }
        take(null, shifts[key].orEmpty().minByOrNull { it.day }?.from ?: told?.first)
        if (part.isNotEmpty()) out.addFirst(DayValues.of(part))
        return out.toList()
    }

    companion object {
        /** Later than any day in a record. */
        val FAR = LocalDate(9999, 12, 30)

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
                plain.values + byKey.mapValues { (key, rows) -> withZeros(key, if (key == Signals.HEART_RATE.key) allHours(rows) else rows.associate { it.day to it.value }, coverage) },
                plain.units + byKey.mapValues { (_, rows) -> rows.first().unit },
                byKey.mapValues { (key, rows) -> SourceShifts.find(key, rows) }.filterValues { it.isNotEmpty() },
                byKey.filterKeys(SourceShifts::watched).mapValues { (key, rows) -> DeviceDays(key, rows) }.filterValues { it.many },
            )
        }

        /**
         * The mean of a day as if every hour had been worn: each hour is held against this person's usual for that hour. Else a watch
         * that is charged at night would tell of a faster heart, and a ring that only knows the night of a slower one.
         */
        private fun allHours(rows: List<Resolved>): Map<LocalDate, Double> {
            val usual = (0..23).map { h -> rows.mapNotNull { it.hours.getOrNull(h) }.takeIf { it.isNotEmpty() }?.let(Stats::median) }
            val whole = usual.filterNotNull().takeIf { it.isNotEmpty() }?.average() ?: return rows.associate { it.day to it.value }
            return rows.associate { r -> r.day to (r.hours.withIndex().mapNotNull { (h, v) -> v?.let { it - usual[h]!! } }.takeIf { it.isNotEmpty() }?.let { whole + it.average() } ?: r.value) }
        }

        /**
         * Adds a zero for each covered day after the signal's first reading that has none, for signals
         * where nothing recorded means it did not happen. Days before the first reading stay unknown: the
         * person may not have had the app, or the habit, yet.
         */
        fun withZeros(key: String, days: Map<LocalDate, Double>, covered: Set<LocalDate>): DayValues {
            if (days.isEmpty() || covered.isEmpty() || Signals.kindOf(key).absent != Absent.ZERO) return DayValues.of(days)
            val first = days.keys.min()
            return DayValues.of(covered.filter { it > first && it !in days }.associateWith { 0.0 } + days)
        }
    }
}

/** Which device told each day of [key]. Only worth asking where there was more than one. */
class DeviceDays(private val key: String, rows: List<Resolved>) {
    private val rows = rows.filter { it.leadDevice != null }.sortedBy { it.day }
    private val lead: Map<LocalDate, String> = this.rows.associate { it.day to it.leadDevice!! }
    private val known = HashMap<Pair<String, String>, Double?>()
    val many: Boolean get() = lead.values.any { it != first }
    val first: String? get() = rows.firstOrNull()?.leadDevice

    /** What turns [day] into what [device] would have told: a factor for amounts, a difference for levels, 0 for nothing to do. Null when nobody knows. */
    fun off(day: LocalDate, device: String): Double? {
        val by = lead[day] ?: return 0.0
        return if (by == device) 0.0 else known.getOrPut(by to device) { SourceShifts.compare(key, by, device, rows).second }
    }
    fun on(day: LocalDate): String? = lead[day]
}
