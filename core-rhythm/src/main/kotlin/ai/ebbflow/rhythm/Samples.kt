package ai.ebbflow.rhythm

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A made-up person's record, for exploring Ebbflow before your own data has built up and for testing it.
 *
 * Every reading it makes says so: the source is [SRC] and the device is [DEVICE], so a sample reading can
 * never pass for a real one. The app keeps samples in a separate database file as well, so they never sit
 * next to the person's own record.
 *
 * It comes from a made-up watch, ring and phone that overlap, so the settling of sources can be seen: the
 * phone counts the same walks as the watch, the watch is off some middays, and the ring has the nights.
 *
 * The record has structure to find: weekends are more active, a short night is followed by a higher
 * resting heart rate, late phone use comes before a later, shorter night, and in the last nine days a
 * practice habit starts while phone use falls (so the Changes view has something to show).
 */
object SampleRecord {
    const val SRC = "sample:ebbflow"
    const val DEVICE = "sample"
    const val ALGO = "ebbflow-sample/1"

    private val WATCH = SourceRef("sample.watch", "Sample watch", DeviceKind.WATCH)
    private val RING = SourceRef("sample.ring", "Sample ring", DeviceKind.RING)
    private val PHONE = SourceRef("sample.phone", "Sample phone", DeviceKind.PHONE)
    private val OWN = SourceRef(PhoneStates.OWN, null, DeviceKind.PHONE)

    data class Result(val observations: List<Observation>, val labels: Map<String, String>)

    private val APPS = listOf(
        "app.minutes:sample.reader" to "Reader (sample)",
        "app.minutes:sample.chat" to "Chat (sample)",
        "app.minutes:sample.maps" to "Maps (sample)",
    )

    /**
     * [days] days ending yesterday-or-[endDay]. [density] below 1 drops whole days per signal at random, to
     * look like a record with gaps (a watch left on the charger, a phone without Usage Access for a week).
     */
    fun generate(
        days: Int,
        endDay: LocalDate,
        zone: ZoneId,
        seed: Int = 11,
        density: Double = 1.0,
        /** Nothing after this moment: today is made up only as far as now. */
        until: Long = Long.MAX_VALUE,
    ): Result {
        require(days > 0) { "days must be positive" }
        require(density in 0.0..1.0) { "density is a share of days" }
        val rnd = Random(seed)
        val out = ArrayList<Observation>(days * 120)
        val z = zone.id
        fun at(day: LocalDate, hour: Int, minute: Int = 0) =
            day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        fun obs(key: String, unit: String, res: Resolution, atMs: Long, value: Double, untilMs: Long? = null) =
            Observation.of(key, atMs, value, unit, res, SRC, z, untilMs = untilMs, device = DEVICE, algo = ALGO)
        fun by(o: Observation, ref: SourceRef) = Observation.of(o.key, o.atMs, o.value, o.unit, o.res, SRC, z, untilMs = o.untilMs,
            device = ref.device, algo = ALGO, app = ref.app, deviceKind = ref.kind)
        fun keep() = density >= 1.0 || rnd.nextDouble() < density

        var lastSleep = 430.0
        var lastLateScreen = 30.0
        val first = endDay.minusDays(days - 1L)
        for (i in 0 until days) {
            val day = first.plusDays(i.toLong())
            val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
            val newHabit = i >= days - 9 && days >= 30

            // Activity: three walks a day, more at weekends.
            if (keep()) {
                val total = (if (weekend) 9500.0 else 7200.0) + rnd.nextDouble(-1500.0, 1500.0)
                val charging = i % 3 == 1 // the watch is on its charger at midday every third day
                listOf(8 to 0.35, 13 to 0.2, 18 to 0.45).forEach { (h, share) ->
                    for (q in 0 until 3) {
                        val walk = obs("steps", "count", Resolution.SAMPLE, at(day, h, q * 15), (total * share / 3).roundToInt().toDouble(), at(day, h, q * 15 + 14))
                        if (h != 13 || !charging) out += by(walk, WATCH)
                        out += by(walk.copy(value = (walk.value * 0.93).roundToInt().toDouble()), PHONE)
                    }
                }
                for (q in 0 until 96) {
                    val hour = q / 4
                    val beats = (if (hour < 7) 56 else 70) + (if (hour in listOf(8, 18)) 22 else 0) + rnd.nextInt(-3, 4)
                    val beat = obs("hr", "bpm", Resolution.SAMPLE, at(day, hour, q % 4 * 15), beats.toDouble(), at(day, hour, q % 4 * 15) + 900_000)
                    if (hour >= 7 && !(charging && hour == 13)) out += by(beat, WATCH)
                    if (hour < 9 || hour >= 22 || (charging && hour == 13)) out += by(beat.copy(value = beats - 2.0), RING)
                }
                if (rnd.nextDouble() < if (weekend) 0.7 else 0.35) {
                    val m = 25.0 + rnd.nextDouble(0.0, 35.0)
                    out += by(obs(Resolver.WORKOUT + "running", "min", Resolution.SESSION, at(day, 7), m.roundToInt().toDouble(), at(day, 7) + m.roundToInt() * 60_000L), WATCH)
                } else {
                    out += by(obs("exercise.minutes", "min", Resolution.DAY, at(day, 7), 0.0), WATCH) // watched, and it did not happen
                }
            }

            // Sleep: later and shorter after late phone use the evening before.
            val sleep = (450.0 - 0.9 * (lastLateScreen - 30.0) + rnd.nextDouble(-35.0, 35.0) + if (newHabit) 20.0 else 0.0)
                .coerceIn(240.0, 600.0)
            val midpoint = 200.0 + 0.6 * (lastLateScreen - 30.0) + rnd.nextDouble(-25.0, 25.0) + if (weekend) 45.0 else 0.0
            if (keep()) {
                val from = day.atStartOfDay(zone).toInstant().toEpochMilli() + ((midpoint - sleep / 2 - 10) * 60_000).toLong()
                val to = from + ((sleep + 20) * 60_000).toLong()
                fun part(a: Double, b: Double) = Span(from + ((to - from) * a).toLong(), from + ((to - from) * b).toLong())
                val awake = Span(part(0.55, 0.6).start, part(0.55, 0.6).start + 20 * 60_000L)
                out += Nights.rows(SleepSession(Span(from, to), RING, z, listOf(part(0.05, 0.2) to SleepStage.DEEP, part(0.3, 0.38) to SleepStage.REM,
                    awake to SleepStage.AWAKE, part(0.7, 0.85) to SleepStage.REM)), SRC, ALGO)
                out += Nights.rows(SleepSession(Span(from - 12 * 60_000L, to + 9 * 60_000L), PHONE, z), SRC, ALGO)
            }

            // Resting heart rate: a short night shows up in the next morning's reading.
            if (keep()) {
                val rhr = 60.0 + (430.0 - lastSleep) / 30.0 + rnd.nextDouble(-1.8, 1.8)
                out += by(obs("hr.resting", "bpm", Resolution.DAY, at(day, 8), (rhr * 10).roundToInt() / 10.0), RING)
            }
            lastSleep = sleep

            // Phone: hourly, heaviest in the evening; falls when the practice habit starts.
            var lateScreen = 0.0
            if (keep()) {
                val scale = if (newHabit) 0.6 else 1.0
                for (h in 7..23) {
                    val base = when (h) {
                        in 7..8 -> 9.0; in 9..12 -> 6.0; in 13..17 -> 7.0; in 18..20 -> 14.0; else -> 18.0
                    }
                    val minutes = max(0.0, (base + rnd.nextDouble(-5.0, 6.0)) * scale)
                    if (minutes < 1) continue
                    out += obs("screen.minutes", "min", Resolution.SAMPLE, at(day, h), minutes.roundToInt().toDouble(), at(day, h, 59))
                    out += obs("app.sessions", "count", Resolution.SAMPLE, at(day, h), (minutes / 3 + rnd.nextInt(0, 4)).roundToInt().toDouble(), at(day, h, 59))
                    if (h >= 22) lateScreen += minutes
                    val look = at(day, h, 5); val on = (minutes.roundToInt() + 2).coerceAtMost(50)
                    out += by(obs("phone.screen.minutes", "min", Resolution.SAMPLE, look, on.toDouble(), look + on * 60_000L), OWN)
                    repeat(1 + rnd.nextInt(0, 4)) { u -> out += by(obs("phone.unlocks", "count", Resolution.SAMPLE, at(day, h, 5 + u * 11), 1.0), OWN) }
                    val app = APPS[(h + i) % APPS.size].first
                    out += obs(app, "min", Resolution.SAMPLE, at(day, h), (minutes * 0.6).roundToInt().coerceAtLeast(1).toDouble(), at(day, h, 59))
                    // Liftoff: launches and home returns track phone use; searches are rarer.
                    val launches = (minutes / 4 + rnd.nextInt(0, 3)).roundToInt()
                    if (launches > 0) {
                        out += obs("liftoff.launches", "count", Resolution.SAMPLE, at(day, h), launches.toDouble(), at(day, h, 59))
                        out += obs("liftoff.home.returns", "count", Resolution.SAMPLE, at(day, h), (launches + rnd.nextInt(0, 2)).toDouble(), at(day, h, 59))
                    }
                    if (rnd.nextDouble() < 0.3) out += obs("liftoff.searches", "count", Resolution.SAMPLE, at(day, h), (1 + rnd.nextInt(0, 3)).toDouble(), at(day, h, 59))
                }
            }
            if (keep()) {
                fun state(key: String, from: Int, to: Int, looked: Boolean) = (from until to).forEach { h ->
                    out += by(obs(key, "min", Resolution.SAMPLE, at(day, h), 60.0, at(day, h) + 3_600_000L), OWN).copy(edgeMs = if (looked) 450_000L else null)
                }
                state("phone.dark.minutes", 0, 7, false); state("phone.dark.minutes", 19, 24, false)
                state("phone.dnd.minutes", 0, 7, true); state("phone.dnd.minutes", 23, 24, true)
                if (!weekend) state("phone.vibrate.minutes", 10, 18, true)
                out += by(obs("phone.rest.minutes", "min", Resolution.DAY, at(day, 7), 420.0 + rnd.nextInt(-40, 70), null), OWN)
            }
            lastLateScreen = if (lateScreen > 0) lateScreen else lastLateScreen

            // Runout: an evening listen most days, a commute listen on weekdays.
            if (keep()) {
                val listens = buildList {
                    if (!weekend && rnd.nextDouble() < 0.7) add(9 to 20.0 + rnd.nextDouble(0.0, 15.0))
                    if (rnd.nextDouble() < 0.8) add(21 to 25.0 + rnd.nextDouble(0.0, 30.0))
                }
                listens.forEach { (h, m) ->
                    out += obs("runout.sessions", "count", Resolution.SAMPLE, at(day, h), 1.0, at(day, h, 59))
                    out += obs("runout.listening.minutes", "min", Resolution.SAMPLE, at(day, h), m.roundToInt().toDouble(), at(day, h, 59))
                }
            }

            // Bocal: practice now and then, then every morning once the habit starts.
            if (keep()) if (newHabit || rnd.nextDouble() < 0.2) {
                val m = (if (newHabit) 30.0 else 15.0) + rnd.nextDouble(0.0, 15.0)
                out += obs("bocal.sessions", "count", Resolution.SAMPLE, at(day, 7), 1.0, at(day, 7, 59))
                out += obs("bocal.practice.minutes", "min", Resolution.SAMPLE, at(day, 7), m.roundToInt().toDouble(), at(day, 7, 59))
            } else {
                out += obs("bocal.sessions", "count", Resolution.DAY, at(day, 7), 0.0)
                out += obs("bocal.practice.minutes", "min", Resolution.DAY, at(day, 7), 0.0)
            }

            // EEG: a short recording twice a week.
            if (keep() && (day.dayOfWeek == DayOfWeek.TUESDAY || day.dayOfWeek == DayOfWeek.FRIDAY)) {
                for (minute in 0 until 12) {
                    val t = at(day, 19, minute)
                    out += obs("eeg.minutes", "min", Resolution.SAMPLE, t, 1.0, t + 60_000)
                    out += obs("eeg.usable", "fraction", Resolution.SAMPLE, t, ((0.7 + rnd.nextDouble(0.0, 0.3)) * 100).roundToInt() / 100.0, t + 60_000)
                }
            }
        }
        return Result(out.filter { (it.untilMs ?: it.atMs) <= until }, APPS.toMap())
    }

    /** True for anything the generator made. */
    fun isSample(o: Observation): Boolean = o.src == SRC
}
