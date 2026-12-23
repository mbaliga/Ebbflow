package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesTest {
    private val day = Fixtures.START

    @Test fun countersSumAndShareByHour() {
        val obs = Fixtures.stepsDay(day, 10_000.0)
        assertEquals(10_000.0, Series.daily(obs, "steps")[day]!!, 1e-6)
        val hourly = Series.hourly(obs, "steps")
        assertEquals(0.4, hourly[9]!!, 1e-9)
        assertEquals(0.2, hourly[13]!!, 1e-9)
        assertNull(hourly[3])
    }

    @Test fun dayRecordsNeverPromoteToAnHour() {
        val obs = listOf(Fixtures.daily("sleep.minutes", "min", day, 400.0))
        assertEquals(400.0, Series.daily(obs, "sleep.minutes")[day]!!, 1e-9)
        assertEquals(List(24) { null }, Series.hourly(obs, "sleep.minutes"))
    }

    @Test fun lastWinsForOnceADayMeasures() {
        val obs = listOf(
            Fixtures.daily("hr.resting", "bpm", day, 61.0, hour = 7),
            Fixtures.daily("hr.resting", "bpm", day, 58.0, hour = 9),
        )
        assertEquals(58.0, Series.daily(obs, "hr.resting")[day]!!, 1e-9)
    }

    @Test fun retractedAndSupersededReadingsAreIgnored() {
        val a = Fixtures.daily("sleep.minutes", "min", day, 400.0)
        val corrected = a.copy(id = "fix", value = 450.0, supersedes = a.id)
        val withdrawn = Fixtures.daily("sleep.minutes", "min", day.plusDays(1), 300.0).copy(retractedAtMs = 1L)
        val series = Series.daily(listOf(a, corrected, withdrawn), "sleep.minutes")
        assertEquals(mapOf(day to 450.0), series.toMap())
    }

    @Test fun daysAreLocalDays() {
        // 23:30 in Kolkata is 18:00 UTC the same date; 00:30 local belongs to the next date.
        val late = Observation.of("steps", Fixtures.at(day, 23, 30), 100.0, "count", Resolution.SAMPLE, "t", Fixtures.ZONE.id)
        val early = Observation.of("steps", Fixtures.at(day.plusDays(1), 0, 30), 50.0, "count", Resolution.SAMPLE, "t", Fixtures.ZONE.id)
        val s = Series.daily(listOf(late, early), "steps")
        assertEquals(100.0, s[day]!!, 1e-9)
        assertEquals(50.0, s[day.plusDays(1)]!!, 1e-9)
    }

    @Test fun sameReadingImportedTwiceHasOneId() {
        val a = Fixtures.stepsDay(day, 1000.0).first()
        val b = Fixtures.stepsDay(day, 1000.0).first()
        assertEquals(a.id, b.id)
    }
}
