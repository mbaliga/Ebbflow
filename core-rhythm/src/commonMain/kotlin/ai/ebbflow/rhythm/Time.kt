package ai.ebbflow.rhythm

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.offsetIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

// Days and hours, the same on every platform. Days are always the person's own days.

fun LocalDate.plusDays(n: Long): LocalDate = LocalDate.fromEpochDays(toEpochDays() + n.toInt())
fun LocalDate.plusDays(n: Int): LocalDate = plusDays(n.toLong())
fun LocalDate.minusDays(n: Long): LocalDate = plusDays(-n)
fun LocalDate.minusDays(n: Int): LocalDate = plusDays(-n.toLong())
fun LocalDate.minusWeeks(n: Long): LocalDate = plusDays(-7 * n)
fun LocalDate.minusWeeks(n: Int): LocalDate = plusDays(-7L * n)
fun LocalDate.toEpochDay(): Long = toEpochDays().toLong()
fun dayOf(epochDay: Long): LocalDate = LocalDate.fromEpochDays(epochDay.toInt())
fun LocalDate.isAfter(o: LocalDate): Boolean = this > o
fun LocalDate.isBefore(o: LocalDate): Boolean = this < o

/** Midnight, or the first moment of the day where clocks skip midnight. */
fun LocalDate.startMs(zone: TimeZone): Long = atStartOfDayIn(zone).toEpochMilliseconds()
fun LocalDate.atMs(hour: Int, minute: Int, zone: TimeZone): Long = LocalDateTime(this, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
fun LocalDate.span(zone: TimeZone): Span = Span(startMs(zone), plusDays(1).startMs(zone))

fun localTime(ms: Long, zone: TimeZone): LocalDateTime = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)
fun localDay(ms: Long, zone: TimeZone): LocalDate = localTime(ms, zone).date

/** `2026-12-21T07:00:00+05:30`, the form every date and time in the files has. */
fun isoOffset(at: Instant, zone: TimeZone): String {
    val offset = at.offsetIn(zone)
    val t = at.toLocalDateTime(zone)
    fun two(n: Int) = n.toString().padStart(2, '0')
    val fraction = if (t.nanosecond == 0) "" else "." + t.nanosecond.toString().padStart(9, '0').trimEnd('0')
    return "${t.date}T${two(t.hour)}:${two(t.minute)}:${two(t.second)}$fraction$offset"
}

/** Zones by name, looked up once: a record holds the same few names many thousands of times. */
internal object Zones {
    @kotlin.concurrent.Volatile private var known: Map<String, TimeZone> = emptyMap()
    fun of(id: String): TimeZone = known[id] ?: TimeZone.of(id).also { known = known + (id to it) }
}

/** A calendar month. */
data class YearMonth(val year: Int, val monthValue: Int) : Comparable<YearMonth> {
    private val index get() = year * 12 + monthValue - 1
    fun plusMonths(n: Long): YearMonth = (index + n.toInt()).let { YearMonth(it.floorDiv(12), it.mod(12) + 1) }
    fun minusMonths(n: Long): YearMonth = plusMonths(-n)
    fun atDay(d: Int): LocalDate = LocalDate(year, monthValue, d)
    fun atEndOfMonth(): LocalDate = plusMonths(1).atDay(1).minusDays(1)
    fun isAfter(o: YearMonth) = this > o
    override fun compareTo(other: YearMonth) = index.compareTo(other.index)
    override fun toString() = "${year.toString().padStart(4, '0')}-${monthValue.toString().padStart(2, '0')}"

    companion object { fun from(day: LocalDate) = YearMonth(day.year, day.monthNumber) }
}

object DayNames {
    private val WEEK = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    fun full(day: LocalDate) = WEEK[day.dayOfWeek.isoDayNumber - 1]
    fun fullOf(iso: Int) = WEEK[iso - 1]
    fun short(day: LocalDate) = full(day).take(3)
    fun week(): List<String> = WEEK.map { it.take(3) }
    fun month(m: Int) = MONTHS[m - 1]
    /** `12 Dec`, with the year only when it is not [now]'s. */
    fun date(day: LocalDate, now: LocalDate): String = "${day.dayOfMonth} ${month(day.monthNumber)}" + if (day.year == now.year) "" else " ${day.year}"
}

internal fun two(n: Int) = n.toString().padStart(2, '0')
internal fun hex(b: ByteArray, n: Int = b.size): String = buildString(n * 2) { for (i in 0 until n) { val v = b[i].toInt() and 0xff; append("0123456789abcdef"[v shr 4]); append("0123456789abcdef"[v and 15]) } }
internal fun <K : Comparable<K>, V> Map<K, V>.byKey(): Map<K, V> = entries.sortedBy { it.key }.associate { it.key to it.value }
