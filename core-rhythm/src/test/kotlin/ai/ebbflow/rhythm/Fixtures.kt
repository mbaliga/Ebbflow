package ai.ebbflow.rhythm

import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** Synthetic records with known structure, so tests can check that the engine finds what was planted. */
object Fixtures {
    val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    val START: LocalDate = LocalDate.of(2026, 9, 1)

    fun at(day: LocalDate, hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(ZONE).toInstant().toEpochMilli()

    /** Hourly step samples: most steps at 9 and 18, day total near [total]. */
    fun stepsDay(day: LocalDate, total: Double): List<Observation> {
        val shares = mapOf(9 to 0.4, 13 to 0.2, 18 to 0.4)
        return shares.map { (h, s) ->
            Observation.of("steps", at(day, h), total * s, "count", Resolution.SAMPLE, "import:healthconnect", ZONE.id,
                untilMs = at(day, h, 59))
        }
    }

    fun daily(key: String, unit: String, day: LocalDate, value: Double, hour: Int = 7): Observation =
        Observation.of(key, at(day, hour), value, unit, Resolution.DAY, "import:healthconnect", ZONE.id)

    /**
     * 120 days. Steps ~8000 then drop to ~4000 from day 80. Sleep is noise. Resting heart rate the next
     * day is higher after low-sleep days (a planted lag-1 link).
     */
    fun season(seed: Int = 7): List<Observation> {
        val rnd = Random(seed)
        val out = mutableListOf<Observation>()
        var prevSleep = 420.0
        for (i in 0 until 120) {
            val day = START.plusDays(i.toLong())
            val steps = (if (i < 80) 8000.0 else 4000.0) + rnd.nextDouble(-600.0, 600.0)
            out += stepsDay(day, steps)
            val sleep = 420.0 + rnd.nextDouble(-90.0, 90.0)
            out += daily("sleep.minutes", "min", day, sleep)
            val resting = 60.0 - (prevSleep - 420.0) / 15.0 + rnd.nextDouble(-1.0, 1.0)
            out += daily("hr.resting", "bpm", day, resting, hour = 8)
            prevSleep = sleep
        }
        return out
    }
}
