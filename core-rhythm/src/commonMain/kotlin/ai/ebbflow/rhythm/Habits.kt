package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Something the person does again and again at about the same time, seen in the record and not yet named by them. */
@Serializable
data class FoundHabit(
    val id: String, val key: String,
    /** `Walk around 07:00`. */
    val label: String,
    /** Days of the week, Monday 1. */
    val days: List<Int>,
    /** Minutes after midnight. */
    val at: Int,
    /** On how many of the last such days. */
    val seen: Int, val of: Int,
)

/** Something a person can start to keep an eye on with one tap. */
@Serializable
data class HabitIdea(val key: String, val label: String, val how: HabitHow, val step: Double = 1.0, /** Short words for the choices of a scale. */ val scale: List<String> = emptyList())

object Habits {
    const val PREFIX = "habit."

    val IDEAS = listOf(
        HabitIdea("water.ml", "Water", HabitHow.AMOUNT, 250.0),
        HabitIdea("caffeine.mg", "Coffee", HabitHow.AMOUNT, 80.0),
        HabitIdea("reading.minutes", "Reading", HabitHow.AMOUNT, 15.0),
        HabitIdea("mindful.minutes", "Mindful time", HabitHow.AMOUNT, 10.0),
        HabitIdea("energy.felt", "Energy", HabitHow.SCALE, scale = listOf("Empty", "Low", "Fair", "Good", "Full")),
        HabitIdea("mood", "Mood", HabitHow.SCALE, scale = listOf("Awful", "Low", "Okay", "Good", "Great")),
        HabitIdea("stress.felt", "Stress", HabitHow.SCALE, scale = listOf("None", "Little", "Some", "High", "Extreme")),
        HabitIdea("alcohol.drinks", "Alcohol", HabitHow.AMOUNT, 1.0),
        HabitIdea("smoking.count", "Smoking", HabitHow.AMOUNT, 1.0),
        HabitIdea("weight.kg", "Weight", HabitHow.AMOUNT, 0.1),
        HabitIdea("cycle.flow", "Period", HabitHow.SCALE, scale = listOf("None", "Spotting", "Light", "Medium", "Heavy")),
    )
    fun scale(key: String): List<String> = IDEAS.firstOrNull { it.key == key }?.scale?.ifEmpty { null } ?: listOf("1", "2", "3", "4", "5")
    /** `cycle.flow` counts from nothing, every other scale from one. */
    fun lowest(key: String) = if (key == "cycle.flow") 0 else 1

    /** The signal key for a habit a person names themselves. */
    fun keyFor(label: String, taken: Set<String>): String {
        val plain = buildString { for (c in label.lowercase()) if (c in 'a'..'z' || c in '0'..'9') append(c) else if (isNotEmpty() && last() != '-') append('-') }.trimEnd('-').take(24).trimEnd('-')
        val base = PREFIX + plain.ifEmpty { hex(sha256(label.encodeToByteArray()), 4) }
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
    }

    /** Tells the engine how the person's own habits behave, so a day without one is a zero. */
    fun declare(mine: Mine) = mine.habits.filter { it.key.startsWith(PREFIX) }.forEach { h ->
        Signals.declare(SignalKind(h.key, h.label, if (h.how == HabitHow.SCALE) "of 5" else "count", Category.PRACTICE,
            if (h.how == HabitHow.SCALE) DailyRollup.MEAN else DailyRollup.SUM, absent = if (h.how == HabitHow.SCALE) Absent.UNKNOWN else Absent.ZERO))
    }

    // Finding.

    private class Track(val key: String, val label: String, /** Enough in a two hour window to call it that. */ val least: Double)
    private val TRACKS = listOf(Track("steps", "Walk", 1500.0), Track("exercise.minutes", "Workout", 10.0), Track("bocal.practice.minutes", "Practice", 5.0),
        Track("runout.listening.minutes", "Listening", 10.0), Track("mindful.minutes", "Mindful time", 5.0), Track("reading.minutes", "Reading", 5.0))
    const val WEEKS = 8
    private const val MIN_SHARE = 0.6
    private const val ONE_DAY_SHARE = 0.85

    /**
     * Looks for behaviour that comes back: in the same two hours, on at least six of ten such days, over at
     * least four weeks. The largest set of days it holds for wins, so a daily walk is not told as seven habits.
     */
    fun find(a: Analysis, zone: TimeZone, readings: (Collection<String>, LocalDate, LocalDate) -> List<Observation>): List<FoundHabit> {
        val until = a.today.minusDays(1); val from = until.minusDays(WEEKS * 7 - 1)
        val tracks = TRACKS.filter { it.key in a.days.keys }
        val own = a.mine.habits.filter { it.active }
        val rows = readings(tracks.map { it.key }, from, until).filter { it.res != Resolution.DAY && it.value > 0 }.groupBy { it.key }
        return tracks.flatMap { t ->
            val known = a.days.days(t.key).subMap(from, until.plusDays(1)).keys
            val by = rows[t.key].orEmpty().groupBy { Series.localDate(it) }
            val hours = known.associateWith { d -> DoubleArray(24).also { h -> by[d].orEmpty().forEach { h[Series.localHour(it)] += it.value } } }
            best(hours, t).mapNotNull { (days, hour, hit, of) ->
                val at = around(hours, days, hour)
                FoundHabit("${t.key}@${days.joinToString("")}@$hour", t.key, "${t.label} around ${Say.clock(at)}", days, at, hit, of)
                    .takeIf { f -> a.mine.notHabits.none { n -> n.substringBefore('@') == f.key && n.substringAfterLast('@').toIntOrNull()?.let { abs(it - hour) <= 1 } == true } && own.none { it.key == f.key && it.at != null && abs(it.at - f.at) <= 90 } }
            }
        }
    }

    private data class Best(val days: List<Int>, val hour: Int, val hit: Int, val of: Int)

    private fun best(hours: Map<LocalDate, DoubleArray>, t: Track): List<Best> {
        val out = mutableListOf<Best>(); val taken = HashSet<Int>()
        for (set in listOf((1..7).toList(), (1..5).toList(), listOf(6, 7)) + (1..7).map { listOf(it) }) {
            val own = hours.entries.filter { it.key.dayOfWeek.isoDayNumber in set }
            if (own.map { it.key.toEpochDay() / 7 }.distinct().size < 4 || own.size < 5) continue
            val hits = (0..22).associateWith { h -> own.count { it.value[h] + it.value[h + 1] >= t.least } }
            for ((h, n) in hits.entries.sortedByDescending { it.value }) {
                // One weekday out of seven is easily hit by chance.
                if (n < (if (set.size == 1) ONE_DAY_SHARE else MIN_SHARE) * own.size || (h - 2..h + 2).any { it in taken }) continue
                // Walking at every hour is not a habit at one of them.
                if (n < 1.3 * hits.values.sorted()[hits.size * 3 / 4]) continue
                out += Best(set, h, n, own.size); taken += h
                if (out.count { it.days == set } == 2) break
            }
        }
        return out.take(3)
    }

    private fun around(hours: Map<LocalDate, DoubleArray>, days: List<Int>, hour: Int): Int {
        var a = 0.0; var b = 0.0
        hours.forEach { (d, h) -> if (d.dayOfWeek.isoDayNumber in days) { a += h[hour]; b += h[hour + 1] } }
        return hour * 60 + 30 + ((if (a + b > 0) b / (a + b) else 0.0) * 60 / 15).toInt() * 15
    }

    // Following.

    /** Whether [h] happened on [day]: null when nobody was recording. */
    fun happened(h: Habit, a: Analysis, day: LocalDate): Boolean? {
        // A walk at half past seven is not any step of the day.
        if (timed(h)) return a.hits[h.id]?.get(day) ?: a.days.days(h.key)[day]?.let { if (it > 0) null else false }
        val v = a.days.days(h.key)[day] ?: return if (h.how == HabitHow.AUTOMATIC || h.how == HabitHow.SCALE) null else false
        // "None" is an answer too.
        return v > 0 || h.how == HabitHow.SCALE
    }

    private fun timed(h: Habit) = h.found && h.at != null && h.how == HabitHow.AUTOMATIC && TRACKS.any { it.key == h.key }

    /** For each habit that was found: the days with hours to look at, and whether there was enough of it around its time. Half an hour either way counts. */
    fun hits(mine: Mine, readings: (Collection<String>) -> List<Observation>): Map<String, Map<LocalDate, Boolean>> {
        val own = mine.habits.filter { it.active && !mine.off(it.key) && timed(it) }; if (own.isEmpty()) return emptyMap()
        val rows = readings(own.map { it.key }.toSet()).filter { it.res != Resolution.DAY && it.res != Resolution.PERIOD }.groupBy { it.key }
        return own.associate { h ->
            val least = TRACKS.first { it.key == h.key }.least; val first = (h.at!! - 30).floorDiv(60)
            h.id to rows[h.key].orEmpty().groupBy { Series.localDate(it) }.mapValues { (_, r) ->
                val hours = DoubleArray(24); r.forEach { hours[Series.localHour(it)] += it.value }
                (first - 1..first + 1).any { s -> hours.getOrElse(s) { 0.0 } + hours.getOrElse(s + 1) { 0.0 } >= least }
            }
        }
    }

    // A person's own readings.

    /** One a day, and a later one takes the place of the first: ticks, scales, and a weight, which is typed and never added up. */
    fun single(h: Habit) = h.how != HabitHow.AMOUNT || typed(h.key)
    /** Only a typed number makes sense: no tap can add to it. */
    fun typed(key: String) = key == "weight.kg"

    fun reading(h: Habit, day: LocalDate, value: Double, now: Long, zone: TimeZone): Observation {
        // One a day for a tick or a scale, so a second tap changes the first; amounts add up.
        // A weight typed now is newer than what the scale said this morning.
        val at = if (typed(h.key) && day == localDay(now, zone)) now else if (!single(h)) (if (day == localDay(now, zone)) now else day.atMs(12, 0, zone) + now % 3_600_000) else day.atMs((h.at ?: 720) / 60, (h.at ?: 720) % 60, zone)
        val kind = Signals.kindOf(h.key)
        return Observation.of(h.key, at, value, kind.unit, Resolution.SESSION, Mine.ME, zone.id, privacy = if (h.key in Signals.SENSITIVE) PrivacyClass.MEDICAL else PrivacyClass.PRIVATE)
    }
}

/** One day of a habit in the week strip. */
@Serializable
enum class Cell { DONE, MISSED, UNKNOWN, AHEAD }

@Serializable
data class HabitRow(
    val id: String, val key: String, val label: String, val how: HabitHow, val step: Double,
    /** Monday first. */
    val week: List<Cell>, val texts: List<String?>,
    /** This week so far, and what the person means to. */
    val done: Int, val goal: Int?,
    /** `3 of 4`, `1.2 L`, `Good`. */
    val text: String,
    /** Days it happened in each of the last weeks, oldest first, to 7. */
    val weeks: List<Int>,
    val today: Double?, val at: Int?, val scale: List<String>, val aloud: String,
)

@Serializable
data class HabitsView(
    /** Monday of the week. */
    val week: Long, val today: Int, val rows: List<HabitRow>, val found: List<FoundHabit>,
    val tests: List<TestView>, val ideas: List<HabitIdea>, val checkin: Checkin, /** What the evening asks for. */ val evening: List<HabitRow>,
) {
    companion object {
        const val STEADY_WEEKS = 12

        fun of(a: Analysis, found: List<FoundHabit>, tests: List<TestView>): HabitsView {
            val monday = a.today.minusDays(a.today.dayOfWeek.isoDayNumber - 1)
            val rows = a.mine.habits.filter { it.active && !a.mine.off(it.key) }.map { row(it, a, monday) }
            val have = rows.map { it.key }.toSet()
            return HabitsView(monday.toEpochDay(), a.today.dayOfWeek.isoDayNumber - 1, rows, found, tests,
                Habits.IDEAS.filter { it.key !in have && !a.mine.off(it.key) }, a.mine.checkin,
                rows.filter { it.how != HabitHow.AUTOMATIC && it.today == null })
        }

        /** An earlier week, to look at and to put right. */
        fun week(a: Analysis, monday: LocalDate): List<HabitRow> = a.mine.habits.filter { it.active && !a.mine.off(it.key) }.map { row(it, a, monday) }

        fun row(h: Habit, a: Analysis, monday: LocalDate): HabitRow {
            val days = a.days.days(h.key)
            val cells = (0..6).map { i ->
                val d = monday.plusDays(i)
                when {
                    d > a.today -> Cell.AHEAD
                    Habits.happened(h, a, d) == true -> Cell.DONE
                    d == a.today || (!h.keptOn(d) && h.how != HabitHow.AUTOMATIC) || Habits.happened(h, a, d) == null -> Cell.UNKNOWN
                    else -> Cell.MISSED
                }
            }
            val scale = if (h.how == HabitHow.SCALE) Habits.scale(h.key) else emptyList(); val low = Habits.lowest(h.key)
            fun text(v: Double) = if (h.how == HabitHow.SCALE) scale.getOrNull(kotlin.math.round(v).toInt() - low) ?: Say.oneDecimal(v) else Say.value(h.key, v)
            val seen = { d: LocalDate -> h.how != HabitHow.AUTOMATIC || Habits.happened(h, a, d) == true }
            val today = days[a.today]?.takeIf { (it > 0 || h.how == HabitHow.SCALE) && seen(a.today) }
            val done = cells.count { it == Cell.DONE }
            val words = if (monday.plusDays(6) < a.today) Say.count(done, "day") else when {
                h.daysAWeek != null -> "$done of ${h.daysAWeek}"
                (h.how == HabitHow.AMOUNT || h.how == HabitHow.SCALE) && today != null -> text(today)
                h.how == HabitHow.AMOUNT || h.how == HabitHow.SCALE -> "–"
                else -> "$done this week"
            }
            val weeks = (STEADY_WEEKS downTo 1).map { w -> val m = monday.minusWeeks(w); (0..6).count { Habits.happened(h, a, m.plusDays(it)) == true } }
            return HabitRow(h.id, h.key, h.label, h.how, h.step, cells,
                (0..6).map { i -> days[monday.plusDays(i)]?.takeIf { (it > 0 || h.how == HabitHow.SCALE) && seen(monday.plusDays(i)) }?.let(::text) }, done, h.daysAWeek, words, weeks, today, h.at, scale, "${h.label}, $words")
        }
    }
}

/** The light outside, from the date and a whole degree of latitude the person chose. Nothing finer is kept. */
object Daylight {
    /** Sunrise to sunset in minutes, with the usual half degree of refraction and the sun's own size. */
    fun minutes(latitude: Int, day: LocalDate): Double {
        val tilt = asin(0.39779 * cos(2 * PI / 365.25 * (day.dayOfYear - 172.0)))
        val lat = latitude.coerceIn(-89, 89) * PI / 180
        val x = (sin(-0.833 * PI / 180) - sin(lat) * sin(tilt)) / (cos(lat) * cos(tilt))
        return when { x <= -1 -> 1440.0; x >= 1 -> 0.0; else -> 2 * acos(x) * 720 / PI }
    }

    fun table(latitude: Int, from: LocalDate, until: LocalDate): Map<LocalDate, Double> = (from.toEpochDay()..until.toEpochDay()).map(::dayOf).associateWith { kotlin.math.round(minutes(latitude, it)) }
}

/** Late use, first look and last look, from the stretches the screen was on. */
object Evenings {
    private const val LATE_FROM = 22
    private const val NIGHT_ENDS = 4

    /** [day] runs to four the next morning here: what a person calls the same evening. */
    fun rows(on: List<Span>, day: LocalDate, zone: TimeZone): List<Observation> {
        val from = day.atMs(NIGHT_ENDS, 0, zone); val end = day.plusDays(1).atMs(NIGHT_ENDS, 0, zone); val late = day.atMs(LATE_FROM, 0, zone)
        val used = Spans.union(on).mapNotNull { s -> val a = maxOf(s.start, from); val b = minOf(s.end, end); if (b > a) Span(a, b) else null }
        if (used.isEmpty()) return emptyList()
        // As the clock on the wall says it, also on the day it is moved. After midnight it goes on past 24.
        fun clock(ms: Long) = localTime(ms, zone).let { t -> (t.date.toEpochDay() - day.toEpochDay()) * 1440.0 + t.hour * 60 + t.minute + t.second / 60.0 }
        val at = day.atMs(23, 0, zone)
        fun row(kind: SignalKind, v: Double) = Observation.of(kind.key, at, v, kind.unit, Resolution.DAY, PhoneStates.SRC, zone.id, algo = PhoneStates.ALGO, app = PhoneStates.OWN, deviceKind = DeviceKind.PHONE)
        return listOf(
            row(Signals.SCREEN_LATE, used.sumOf { maxOf(0L, it.end - maxOf(it.start, late)) } / 60_000.0),
            row(Signals.PHONE_FIRST, clock(used.first().start)),
            row(Signals.PHONE_LAST, clock(used.last().end)),
        )
    }
}
