package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.Nights
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SleepSession
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** The file can't be used. [code] picks the words the window shows. */
class CannotRead(val code: String, message: String = code) : Exception(message)

/**
 * Gathers what a file says and turns it into readings the engine knows.
 *
 * Amounts (steps) are added up and levels (heart rate) averaged over quarter hours, one device at a time,
 * as the Android app does for Health Connect. A device is never mixed with another: which of them counts
 * is the engine's to settle.
 */
class Collect(
    private val src: String,
    private val algo: String,
    /** The phone's own zone, for files that do not say where a reading was taken. */
    val here: ZoneId,
    private val now: Long = System.currentTimeMillis(),
) {
    private data class Slot(val ref: SourceRef, val key: String, val quarter: Long)
    private class Sum(var total: Double, var n: Int, var zone: String)

    private val slots = HashMap<Slot, Sum>()
    private val done = LinkedHashMap<String, Observation>()

    /** Values nobody can have measured, and times that can't be. */
    var refused = 0; private set
    private fun real(at: Long) = at in EARLIEST..now + DAY_MS

    /** Part of an amount, counted into the quarter hours it spans. */
    fun amount(ref: SourceRef, key: String, at: Long, until: Long, value: Double, zone: String = here.id) {
        if (value == 0.0) return
        if (value < 0 || !value.isFinite() || !real(at) || until < at) { refused++; return }
        val length = until - at
        if (length > LONG_MS) { put(key, at, until, value, UNITS.getValue(key), Resolution.SAMPLE, ref, zone); return }
        var t = at
        do {
            val q = Math.floorDiv(t, QUARTER_MS); val end = minOf(until, (q + 1) * QUARTER_MS)
            add(ref, key, q, if (length == 0L) value else value * (end - t) / length, zone)
            t = end
        } while (t < until)
    }

    fun level(ref: SourceRef, key: String, at: Long, value: Double, zone: String = here.id) {
        if (!value.isFinite() || !real(at) || (key == Signals.HEART_RATE.key && value !in 25.0..240.0)) { refused++; return }
        add(ref, key, Math.floorDiv(at, QUARTER_MS), value, zone)
    }

    private fun add(ref: SourceRef, key: String, quarter: Long, value: Double, zone: String) {
        slots.getOrPut(Slot(ref, key, quarter)) { Sum(0.0, 0, zone) }.apply { total += value; n++ }
    }

    /** One value that stands on its own: a morning's resting heart rate. */
    fun once(ref: SourceRef, key: String, at: Long, value: Double, res: Resolution = Resolution.SESSION, zone: String = here.id) {
        if (value.isFinite() && real(at)) put(key, at, null, value, UNITS.getValue(key), res, ref, zone) else refused++
    }

    fun workout(ref: SourceRef, activity: String, at: Long, until: Long, zone: String = here.id) {
        if (real(at) && until - at in MINUTE_MS..DAY_MS) put(Resolver.WORKOUT + activity, at, until, (until - at) / 60_000.0, "min", Resolution.SESSION, ref, zone) else refused++
    }

    fun sleep(ref: SourceRef, at: Long, until: Long, stages: List<Pair<Span, SleepStage>> = emptyList(), zone: String = here.id) {
        if (!real(at) || until - at !in SHORTEST_SLEEP_MS..DAY_MS) { refused++; return }
        val inside = stages.mapNotNull { (s, kind) ->
            val a = maxOf(s.start, at); val b = minOf(s.end, until)
            if (b > a) Span(a, b) to kind else null
        }.let { all -> if (all.all { it.second == SleepStage.ASLEEP }) emptyList() else all } // "asleep" alone says nothing of deep or REM
        Nights.rows(SleepSession(Span(at, until), ref, zone, inside), src, algo).forEach { done[it.id] = it }
    }

    private fun put(key: String, at: Long, until: Long?, value: Double, unit: String, res: Resolution, ref: SourceRef, zone: String) {
        val o = Observation.of(key, at, Math.round(value * 100) / 100.0, unit, res, src, zone, untilMs = until, device = ref.device,
            privacy = if (key.startsWith("hr")) PrivacyClass.MEDICAL else PrivacyClass.PRIVATE, algo = algo, app = ref.app, deviceKind = ref.kind)
        done[o.id] = o
    }

    /** Everything gathered, oldest first. */
    fun readings(): List<Observation> {
        for ((s, v) in slots) {
            val value = if (s.key in LEVELS) v.total / v.n else v.total
            put(s.key, s.quarter * QUARTER_MS, (s.quarter + 1) * QUARTER_MS, value, UNITS.getValue(s.key), Resolution.SAMPLE, s.ref, v.zone)
        }
        slots.clear()
        return done.values.sortedBy { it.atMs }
    }

    /** The zone's name when it had this offset at that moment, so a day stays the person's day; else the offset itself. */
    fun zone(offset: ZoneOffset?, at: Long): String =
        if (offset == null || here.rules.getOffset(Instant.ofEpochMilli(at)) == offset) here.id else offset.id

    companion object {
        const val MINUTE_MS = 60_000L
        const val QUARTER_MS = 15 * MINUTE_MS
        const val DAY_MS = 86_400_000L
        private const val LONG_MS = 6 * 3_600_000L
        private const val SHORTEST_SLEEP_MS = 20 * MINUTE_MS
        /** 2005: nothing worn on a wrist wrote a file before this, and a watch with a flat battery starts in 1970. */
        private const val EARLIEST = 1_104_537_600_000L
        private val LEVELS = setOf("hr", "hrv.rmssd", "hrv.sdnn")
        private val UNITS = mapOf("steps" to "count", "distance" to "m", "energy.active" to "kcal", "hr" to "bpm", "hr.resting" to "bpm",
            "hrv.rmssd" to "ms", "hrv.sdnn" to "ms", "flights" to "count", "mindful.minutes" to "min")
        fun knows(key: String) = key in UNITS
        fun unitOf(key: String) = UNITS[key]
        fun isLevel(key: String) = key in LEVELS || key == "hr.resting"

        /** Minutes marked asleep, joined into sleeps. A gap of an hour or more starts another one. */
        fun sleeps(minutes: List<Pair<Span, SleepStage>>): List<Pair<Span, List<Pair<Span, SleepStage>>>> {
            val out = mutableListOf<Pair<Span, List<Pair<Span, SleepStage>>>>()
            var run = mutableListOf<Pair<Span, SleepStage>>()
            fun close() {
                if (run.isEmpty()) return
                val awake = run.zipWithNext().filter { (a, b) -> b.first.start > a.first.end }.map { (a, b) -> Span(a.first.end, b.first.start) to SleepStage.AWAKE }
                out += Span(run.first().first.start, run.last().first.end) to (run + awake).sortedBy { it.first.start }
                run = mutableListOf()
            }
            for ((s, stage) in minutes.sortedBy { it.first.start }) {
                val last = run.lastOrNull()
                if (last != null && s.start - last.first.end >= 60 * MINUTE_MS) close()
                val before = run.lastOrNull()
                if (before != null && before.second == stage && s.start <= before.first.end) run[run.lastIndex] = Span(before.first.start, maxOf(before.first.end, s.end)) to stage
                else if (before == null || s.end > before.first.end) run += Span(maxOf(s.start, before?.first?.end ?: s.start), s.end) to stage
            }
            close()
            return out
        }
    }
}
