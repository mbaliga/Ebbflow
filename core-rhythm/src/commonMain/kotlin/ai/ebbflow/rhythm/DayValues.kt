package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate

/** One value per day, oldest first. Cutting a stretch out of it copies nothing. */
class DayValues private constructor(private val days: IntArray, private val held: DoubleArray, private val lo: Int, private val hi: Int) : AbstractMap<LocalDate, Double>() {
    private fun find(day: Int): Int {
        var a = lo; var b = hi
        while (a < b) { val m = (a + b) ushr 1; if (days[m] < day) a = m + 1 else b = m }
        return a
    }

    private fun dayAt(i: Int): LocalDate = LocalDate.fromEpochDays(days[i])
    override val size: Int get() = hi - lo
    override fun isEmpty(): Boolean = hi == lo
    override fun get(key: LocalDate): Double? { val d = key.toEpochDays(); val i = find(d); return if (i < hi && days[i] == d) held[i] else null }
    override fun containsKey(key: LocalDate): Boolean = get(key) != null

    override val entries: Set<Map.Entry<LocalDate, Double>> = object : AbstractSet<Map.Entry<LocalDate, Double>>() {
        override val size: Int get() = hi - lo
        override fun iterator() = object : Iterator<Map.Entry<LocalDate, Double>> {
            private var i = lo
            override fun hasNext() = i < hi
            override fun next(): Map.Entry<LocalDate, Double> { if (i >= hi) throw NoSuchElementException(); return Entry(dayAt(i), held[i++]) }
        }
    }

    private class Entry(override val key: LocalDate, override val value: Double) : Map.Entry<LocalDate, Double> {
        override fun equals(other: Any?) = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode() = key.hashCode() xor value.hashCode()
        override fun toString() = "$key=$value"
    }

    /** From [from] up to and not including [until]. */
    fun subMap(from: LocalDate, until: LocalDate): DayValues { val a = find(from.toEpochDays()); return DayValues(days, held, a, maxOf(a, find(until.toEpochDays()))) }
    fun headMap(until: LocalDate): DayValues = DayValues(days, held, lo, find(until.toEpochDays()))
    fun tailMap(from: LocalDate): DayValues = DayValues(days, held, find(from.toEpochDays()), hi)
    fun firstKey(): LocalDate = if (isEmpty()) throw NoSuchElementException() else dayAt(lo)
    fun lastKey(): LocalDate = if (isEmpty()) throw NoSuchElementException() else dayAt(hi - 1)
    /** Oldest first. */
    override val values: List<Double> get() = List(size) { held[lo + it] }

    companion object {
        val EMPTY = DayValues(IntArray(0), DoubleArray(0), 0, 0)

        fun of(days: Map<LocalDate, Double>): DayValues {
            if (days is DayValues) return days
            val sorted = days.entries.map { it.key.toEpochDays() to it.value }.sortedBy { it.first }
            return DayValues(IntArray(sorted.size) { sorted[it].first }, DoubleArray(sorted.size) { sorted[it].second }, 0, sorted.size)
        }
    }
}
