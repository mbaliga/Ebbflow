package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.Instant

class BaselineTest {
    private val obs = Fixtures.season()
    private val calc = BaselineCalculator(windowDays = 28, minDays = 14, appVersion = "test")
    private val until = Fixtures.START.plusDays(60)
    private val file = calc.compute(obs, listOf("steps", "sleep.minutes", "hr.resting", "missing"), until,
        Instant.parse("2026-12-21T10:00:00Z"), Fixtures.ZONE)

    @Test fun describesNormalForSelectedSignalsWithData() {
        assertEquals(listOf("hr.resting", "sleep.minutes", "steps"), file.signals.map { it.key })
        val steps = file.signal("steps")!!
        assertEquals(NormalStatus.OK, steps.status)
        assertEquals(28, steps.n)
        assertEquals(1.0, steps.coverage, 1e-9)
        assertTrue(steps.center in 7600.0..8400.0)
        assertTrue(steps.low < steps.center && steps.center < steps.high)
        assertEquals(0.4, steps.hourly[9]!!, 0.01)
        assertEquals(7, steps.weekday.size)
        assertEquals("2026-10-04", file.window.from)
        assertEquals("2026-10-31", file.window.until)
    }

    @Test fun roundTripsThroughJson() {
        val json = file.toJson()
        assertTrue(json.contains("\"schema\": \"baseline/1\""))
        assertTrue(json.contains("\"class\": \"private\""))
        assertEquals(file, BaselineFile.parse(json))
    }

    @Test fun readersIgnoreFieldsTheyDoNotKnow() {
        val extended = file.toJson().replaceFirst("{", "{\n  \"x_advanced\": {\"weights\": [1, 2]},")
        assertEquals(file, BaselineFile.parse(extended))
    }

    @Test fun fewDaysAreMarkedProvisional() {
        val early = calc.compute(obs, listOf("steps"), Fixtures.START.plusDays(5), Instant.fromEpochMilliseconds(0), Fixtures.ZONE)
        assertEquals(NormalStatus.TOO_FEW_DAYS, early.signals.single().status)
        assertEquals(6, early.signals.single().n)
    }

    @Test fun deviationAndBand() {
        val steps = file.signal("steps")!!
        assertEquals(Band.BELOW, steps.band(3000.0))
        assertEquals(Band.WITHIN, steps.band(steps.center))
        assertTrue(steps.deviation(steps.center - 2 * steps.spread) in -2.01..-1.99)
    }

    @Test fun aNewerFileSupersedesTheOlderOne() {
        val newer = calc.compute(obs, listOf("steps"), until.plusDays(7), Instant.fromEpochMilliseconds(0), Fixtures.ZONE, supersedes = file.id)
        assertEquals(file.id, newer.supersedes)
        assertFalse(newer.id == file.id)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOtherSchemas() {
        BaselineFile.parse(file.toJson().replace("baseline/1", "baseline/9"))
    }
}
