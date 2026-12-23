package ai.ebbflow.rhythm

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Half-open stretches of time in epoch milliseconds. */
data class Span(val start: Long, val end: Long) {
    init { require(end >= start) { "span ends before it starts" } }
    val length: Long get() = end - start
    fun overlaps(o: Span): Boolean = start < o.end && o.start < end
}

object Spans {
    /** Overlapping or touching spans become one; the result is sorted and disjoint. */
    fun union(spans: List<Span>, joinGapMs: Long = 0): List<Span> {
        val out = mutableListOf<Span>()
        for (s in spans.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && s.start <= last.end + joinGapMs) out[out.lastIndex] = Span(last.start, maxOf(last.end, s.end))
            else out += s
        }
        return out
    }

    /** Total length of [a] that lies inside [b]; both are made disjoint first. */
    fun overlap(a: List<Span>, b: List<Span>): Long {
        val ua = union(a); val ub = union(b)
        return ua.sumOf { x -> ub.sumOf { y -> (minOf(x.end, y.end) - maxOf(x.start, y.start)).coerceAtLeast(0) } }
    }
}

enum class SleepStage { AWAKE, LIGHT, DEEP, REM, ASLEEP }

/** One sleep session as an app wrote it. [stages] may be empty: many apps only know start and end. */
data class SleepSession(
    val span: Span,
    val origin: String,
    val zone: String,
    val stages: List<Pair<Span, SleepStage>> = emptyList(),
)

/** One exercise session as an app wrote it. */
data class ExerciseSession(val span: Span, val origin: String, val zone: String)

/**
 * Turns sleep sessions into nights.
 *
 * Two apps often record the same night, and one app may cut a night in two. Sessions that overlap are one
 * sleep, told by the app that knows its stages (or, failing that, by the one that recorded most of it).
 * Time awake is taken out. The longest sleep that ends on a day is that day's night; shorter ones are
 * naps, and a lone short daytime sleep is a nap and never a night.
 */
object Nights {
    private const val MINUTE = 60_000.0
    private const val JOIN_GAP_MS = 60L * 60_000
    private const val NAP_MAX_MS = 3L * 3_600_000

    data class Sleep(
        val span: Span, val origin: String, val zone: String,
        val asleepMin: Double, val awakeMin: Double, val deepMin: Double, val remMin: Double, val hasStages: Boolean,
    ) {
        val wakeDay: LocalDate get() = Instant.ofEpochMilli(span.end).atZone(ZoneId.of(zone)).toLocalDate()
    }

    /** The separate sleeps in [sessions], each counted once however many apps recorded it. */
    fun sleeps(sessions: List<SleepSession>): List<Sleep> {
        // Sleeps: groups of sessions that overlap in time, whoever recorded them.
        val groups = mutableListOf<MutableList<SleepSession>>()
        var end = Long.MIN_VALUE
        for (s in sessions.filter { it.span.length > 0 }.sortedBy { it.span.start }) {
            if (groups.isEmpty() || s.span.start >= end) groups += mutableListOf(s) else groups.last() += s
            end = maxOf(end, s.span.end)
        }
        val told = groups.map { group ->
            group.groupBy { it.origin }.values.maxWith(
                compareBy<List<SleepSession>>({ rows -> if (rows.any { it.stages.isNotEmpty() }) 1 else 0 },
                    { rows -> Spans.union(rows.map { it.span }).sumOf { it.length } }).thenByDescending { it.first().origin },
            )
        }
        // A short wake in the middle does not make two nights.
        val joined = mutableListOf<MutableList<SleepSession>>()
        for (rows in told) {
            val prev = joined.lastOrNull()
            if (prev != null && rows.minOf { it.span.start } - prev.maxOf { it.span.end } <= JOIN_GAP_MS) prev += rows
            else joined += rows.toMutableList()
        }
        return joined.map(::toSleep)
    }

    private fun toSleep(rows: List<SleepSession>): Sleep {
        val inBed = Spans.union(rows.map { it.span })
        fun of(stage: SleepStage) = Spans.overlap(rows.flatMap { r -> r.stages.filter { it.second == stage }.map { it.first } }, inBed) / MINUTE
        val whole = Span(inBed.first().start, inBed.last().end)
        val gaps = (whole.length - inBed.sumOf { it.length }) / MINUTE
        val awake = of(SleepStage.AWAKE)
        val main = rows.maxBy { it.span.length }
        return Sleep(
            span = whole, origin = main.origin, zone = main.zone,
            asleepMin = inBed.sumOf { it.length } / MINUTE - awake, awakeMin = awake + gaps,
            deepMin = of(SleepStage.DEEP), remMin = of(SleepStage.REM), hasStages = rows.any { it.stages.isNotEmpty() },
        )
    }

    /** The day records of every wake day in [sessions]: the night's length, timing and stages, and naps. */
    fun observations(sessions: List<SleepSession>, src: String, algo: String = ALGO): List<Observation> {
        val out = mutableListOf<Observation>()
        for ((_, sleeps) in sleeps(sessions).groupBy { it.wakeDay }.toSortedMap()) {
            val longest = sleeps.maxBy { it.asleepMin }
            val night = longest.takeUnless { isDaytimeNap(it) }
            val napMin = sleeps.filter { it !== night }.sumOf { it.asleepMin }
            val anchor = night ?: longest
            fun obs(key: SignalKind, value: Double) {
                out += Observation.of(key.key, anchor.span.end, Math.round(value * 10) / 10.0, key.unit, Resolution.DAY, src,
                    anchor.zone, device = anchor.origin, algo = algo)
            }
            if (night != null) {
                obs(Signals.SLEEP_MINUTES, night.asleepMin)
                val midnight = night.wakeDay.atStartOfDay(ZoneId.of(night.zone)).toInstant().toEpochMilli()
                obs(Signals.SLEEP_MIDPOINT, ((night.span.start + night.span.end) / 2 - midnight) / MINUTE)
                if (night.hasStages) {
                    obs(Signals.SLEEP_DEEP, night.deepMin)
                    obs(Signals.SLEEP_REM, night.remMin)
                    obs(Signals.SLEEP_AWAKE, night.awakeMin)
                }
            }
            obs(Signals.SLEEP_NAPS, napMin) // an explicit zero on nights without one: sleep was being recorded
        }
        return out
    }

    private fun isDaytimeNap(s: Sleep): Boolean {
        val zone = ZoneId.of(s.zone)
        val from = Instant.ofEpochMilli(s.span.start).atZone(zone); val to = Instant.ofEpochMilli(s.span.end).atZone(zone)
        return s.span.length < NAP_MAX_MS && from.toLocalDate() == to.toLocalDate() && from.hour >= 9 && to.hour < 21
    }

    const val ALGO = "nights/1"
}

/** Exercise minutes with the same workout counted once when two apps recorded it. */
object Workouts {
    const val ALGO = "workouts/1"

    fun observations(sessions: List<ExerciseSession>, src: String): List<Observation> =
        Spans.union(sessions.map { it.span }.filter { it.length > 0 }).map { span ->
            val main = sessions.filter { it.span.overlaps(span) }.maxBy { it.span.length }
            Observation.of(Signals.EXERCISE_MINUTES.key, span.start, span.length / 60_000.0, "min", Resolution.SESSION, src,
                main.zone, untilMs = span.end, device = main.origin, algo = ALGO)
        }
}
