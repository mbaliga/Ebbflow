package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate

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

    /** The time that is in both; [a] and [b] must each be sorted and disjoint, as [union] gives them. */
    fun meet(a: List<Span>, b: List<Span>): List<Span> {
        val out = mutableListOf<Span>(); var i = 0; var j = 0
        while (i < a.size && j < b.size) {
            val s = maxOf(a[i].start, b[j].start); val e = minOf(a[i].end, b[j].end)
            if (e > s) out += Span(s, e)
            if (a[i].end < b[j].end) i++ else j++
        }
        return out
    }

    /** Total length of [a] that lies inside [b]; both are made disjoint first. */
    fun overlap(a: List<Span>, b: List<Span>): Long = meet(union(a), union(b)).sumOf { it.length }
}

enum class SleepStage { AWAKE, LIGHT, DEEP, REM, ASLEEP }

/** One sleep session as an app wrote it. [stages] may be empty: many apps only know start and end. */
data class SleepSession(val span: Span, val ref: SourceRef, val zone: String, val stages: List<Pair<Span, SleepStage>> = emptyList())

/**
 * Turns sleep sessions into nights.
 *
 * Sessions that overlap are one sleep, however many devices recorded it, and one of them tells it. Time
 * awake is taken out. Up in the night and back to bed within three hours is the same night, the hours up counted as awake. The longest sleep that ends on a day is that day's night; shorter ones are naps, and
 * a lone short daytime sleep is a nap and never a night.
 */
object Nights {
    private const val MINUTE = 60_000.0
    private val STAGED = setOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM)
    private const val JOIN_GAP_MS = 60L * 60_000
    /** Lying awake for up to three hours, or up with a child, and back to bed: still the same night. */
    private const val AWAKE_MAX_MS = 3L * 3_600_000
    private const val CARRY_ON_MS = 60L * 60_000
    private const val NAP_MAX_MS = 3L * 3_600_000

    /** Raw readings: a session, and each stage inside it. They are kept as they came and never shown as signals. */
    const val SESSION = "sleep.session"
    const val STAGE = "sleep.stage."
    fun isRaw(key: String) = key == SESSION || key.startsWith(STAGE)

    data class Sleep(
        val span: Span, val ref: SourceRef, val zone: String,
        val asleepMin: Double, val awakeMin: Double, val deepMin: Double, val remMin: Double, val hasStages: Boolean, val hasAwake: Boolean = hasStages,
        /** Who told which part. Nearly always one device; two when the first stopped partway. */
        val told: List<SleepSession> = emptyList(),
        /** The same sleep as the devices that were not chosen have it. */
        val others: List<Sleep> = emptyList(),
    ) {
        val wakeDay: LocalDate get() = localDay(span.end, Zones.of(zone))
    }

    /** A session as the raw readings that go into the record. */
    fun rows(s: SleepSession, src: String, algo: String): List<Observation> = (listOf(SESSION to s.span) +
        s.stages.map { (span, stage) -> STAGE + stage.name.lowercase() to span }).filter { it.second.length > 0 }.map { (key, span) ->
        Observation.of(key, span.start, span.length / MINUTE, "min", Resolution.SESSION, src, s.zone, untilMs = span.end,
            device = s.ref.device, algo = algo, app = s.ref.app, deviceKind = s.ref.kind)
    }

    /** The sessions in raw readings, each with the stages its own source recorded inside it. */
    fun sessions(rows: List<Observation>): List<SleepSession> = rows.filter { isRaw(it.key) && it.untilMs != null }.groupBy { SourceRef.of(it) }
        .flatMap { (ref, own) ->
            val stages = own.filter { it.key != SESSION }.mapNotNull { o ->
                SleepStage.entries.firstOrNull { STAGE + it.name.lowercase() == o.key }?.let { Span(o.atMs, o.untilMs!!) to it }
            }
            own.filter { it.key == SESSION }.map { o ->
                val span = Span(o.atMs, o.untilMs!!)
                SleepSession(span, ref, o.zone, stages.filter { it.first.overlaps(span) })
            }
        }

    /** The separate sleeps in [sessions]. [pick] says which source tells each one. */
    fun sleeps(sessions: List<SleepSession>, pick: (List<SleepSession>) -> SourceRef): List<Sleep> {
        val groups = mutableListOf<MutableList<SleepSession>>()
        var end = Long.MIN_VALUE
        for (s in sessions.filter { it.span.length > 0 }.sortedBy { it.span.start }) {
            // A short wake in the middle does not make two nights.
            if (groups.isEmpty() || s.span.start > end + JOIN_GAP_MS) groups += mutableListOf(s) else groups.last() += s
            end = maxOf(end, s.span.end)
        }
        val apart = groups.map { g ->
            val ref = pick(g)
            val by = g.groupBy { it.ref }
            val told = by.getValue(ref).toMutableList()
            // Watch off at three and ring on until seven is one night. A phone's guess at bedtime is not enough to stretch it.
            for (r in by.keys.filter { it != ref && it.kind != DeviceKind.PHONE && it.kind != DeviceKind.UNKNOWN }.sortedBy { it.id }) for (s in by.getValue(r)) {
                var from = s.span.start
                val open = mutableListOf<Span>()
                for (t in Spans.union(told.map { it.span })) {
                    if (t.start > from) open += Span(from, minOf(t.start, s.span.end).coerceAtLeast(from))
                    from = maxOf(from, t.end)
                }
                if (from < s.span.end) open += Span(from, s.span.end)
                open.filter { it.length >= CARRY_ON_MS }.forEach { told += s.copy(span = it) }
            }
            toSleep(told).copy(told = told.sortedBy { it.span.start }, others = by.filterKeys { it != ref }.values.map(::toSleep))
        }
        return apart.fold(emptyList()) { out, s -> val last = out.lastOrNull(); if (last != null && backToBed(last, s)) out.dropLast(1) + together(last, s) else out + s }
    }

    private fun backToBed(a: Sleep, b: Sleep): Boolean {
        val at = localTime(a.span.start, Zones.of(a.zone)).hour
        return b.span.start - a.span.end <= AWAKE_MAX_MS && (at >= 21 || at < 9) && !isDaytimeNap(a) && !isDaytimeNap(b)
    }

    private fun together(a: Sleep, b: Sleep): Sleep {
        val longer = if (b.asleepMin > a.asleepMin) b else a
        // Another device that slept through what this one split, or split it too, is still one night of that device.
        val others = (a.others + b.others).groupBy { it.ref }.values.map { own -> own.sortedBy { it.span.start }.reduce(::together) }
        return Sleep(Span(a.span.start, maxOf(a.span.end, b.span.end)), longer.ref, b.zone, a.asleepMin + b.asleepMin, a.awakeMin + b.awakeMin + (b.span.start - a.span.end).coerceAtLeast(0) / MINUTE,
            a.deepMin + b.deepMin, a.remMin + b.remMin, a.hasStages && b.hasStages, a.hasAwake && b.hasAwake, a.told + b.told, others)
    }

    private fun toSleep(rows: List<SleepSession>): Sleep {
        val inBed = Spans.union(rows.map { it.span })
        fun of(stage: SleepStage) = Spans.overlap(rows.flatMap { r -> r.stages.filter { it.second == stage }.map { it.first } }, inBed) / MINUTE
        val whole = Span(inBed.first().start, inBed.last().end)
        val gaps = (whole.length - inBed.sumOf { it.length }) / MINUTE
        val awake = of(SleepStage.AWAKE)
        val main = rows.maxBy { it.span.length }
        return Sleep(whole, main.ref, main.zone, inBed.sumOf { it.length } / MINUTE - awake, awake + gaps,
            of(SleepStage.DEEP), of(SleepStage.REM),
            // A watch that only knows asleep from awake says nothing about deep sleep: unknown, not none.
            hasStages = rows.any { r -> r.stages.any { it.second in STAGED } }, hasAwake = rows.any { r -> r.stages.any { it.second == SleepStage.AWAKE || it.second in STAGED } })
    }

    /** What one day's [sleeps] come to: the night's length, timing and stages, and naps. */
    fun values(sleeps: List<Sleep>): List<Triple<SignalKind, Double, Sleep>> {
        val longest = sleeps.maxBy { it.asleepMin }
        val night = longest.takeUnless(::isDaytimeNap)
        val out = mutableListOf<Triple<SignalKind, Double, Sleep>>()
        if (night != null) listOf(Signals.SLEEP_MINUTES, Signals.SLEEP_MIDPOINT, Signals.SLEEP_DEEP, Signals.SLEEP_REM, Signals.SLEEP_AWAKE)
            .forEach { k -> valueOf(k.key, night)?.let { out += Triple(k, it, night) } }
        // An explicit zero on days without a nap: sleep was being recorded.
        out += Triple(Signals.SLEEP_NAPS, sleeps.filter { it !== night }.sumOf { it.asleepMin }, night ?: longest)
        return out
    }

    fun valueOf(key: String, s: Sleep): Double? = when (key) {
        "sleep.minutes" -> s.asleepMin
        "sleep.midpoint" -> localTime((s.span.start + s.span.end) / 2, Zones.of(s.zone)).let { t -> (t.date.toEpochDay() - s.wakeDay.toEpochDay()) * 1440.0 + t.hour * 60 + t.minute + t.second / 60.0 }
        "sleep.deep.minutes" -> s.deepMin.takeIf { s.hasStages }
        "sleep.rem.minutes" -> s.remMin.takeIf { s.hasStages }
        "sleep.awake.minutes" -> s.awakeMin.takeIf { s.hasAwake }
        else -> null
    }

    private fun isDaytimeNap(s: Sleep): Boolean {
        val zone = Zones.of(s.zone)
        val from = localTime(s.span.start, zone); val to = localTime(s.span.end, zone)
        return s.span.length < NAP_MAX_MS && from.date == to.date && from.hour >= 9 && to.hour < 21
    }
}
