package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SamplesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val end = LocalDate.of(2026, 12, 21)

    @Test fun everyReadingIsMarkedAsASample() {
        val r = SampleRecord.generate(30, end, zone)
        assertTrue(r.observations.isNotEmpty())
        assertTrue(r.observations.all { it.src == SampleRecord.SRC && it.device == SampleRecord.DEVICE && SampleRecord.isSample(it) })
        assertTrue(r.labels.keys.all { it.startsWith(Signals.APP_MINUTES_PREFIX) })
        assertTrue(r.labels.values.all { it.endsWith("(sample)") })
    }

    @Test fun sameSeedSameRecord() {
        val a = SampleRecord.generate(20, end, zone).observations.map { it.id }
        val b = SampleRecord.generate(20, end, zone).observations.map { it.id }
        assertEquals(a, b)
        assertEquals(a.size, a.toSet().size)
    }

    @Test fun sparseRecordHasGaps() {
        val full = SampleRecord.generate(60, end, zone).observations
        val sparse = SampleRecord.generate(60, end, zone, density = 0.4).observations
        assertTrue(sparse.size < full.size * 0.7)
        val sleepDays = Series.daily(sparse, "sleep.minutes").size
        assertTrue("sleep on $sleepDays days", sleepDays in 5..45)
    }

    @Test fun monthsOfSamplesGiveAFullPicture() {
        val obs = SampleRecord.generate(120, end, zone).observations
        val keys = Series.keys(obs)
        listOf("steps", "sleep.minutes", "hr.resting", "screen.minutes", "liftoff.launches",
            "runout.listening.minutes", "bocal.practice.minutes", "eeg.minutes").forEach {
            assertTrue("missing $it", it in keys)
        }
        val selected = keys.filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) }
        val snap = RhythmEngine("test").analyse(obs, selected, end.plusDays(1), zone, Instant.now())
        assertTrue("baseline has ${snap.baseline.signals.size}", snap.baseline.signals.size >= 12)
        assertTrue("changes: ${snap.changes.map { it.key }}", snap.changes.any { it.key == "screen.minutes" && it.direction == Direction.DOWN })
        assertTrue("graph edges: ${snap.graph.edges.size}", snap.graph.edges.isNotEmpty())
        // The planted lag-1 link: a short night, then a higher resting heart rate.
        assertTrue(snap.graph.edges.map { setOf(it.a, it.b) }.toString(),
            snap.graph.edges.any { setOf(it.a, it.b) == setOf("sleep.minutes", "hr.resting") })
        // Two counts from the same app are never offered as a finding.
        assertTrue(snap.graph.edges.none { it.a.substringBefore('.') == it.b.substringBefore('.') && it.a.substringBefore('.') in setOf("runout", "liftoff", "bocal") })
    }

    @Test fun declaredKindsNeverOverrideBuiltIns() {
        Signals.declare(SignalKind("steps", "Not steps", "min", Category.OTHER, DailyRollup.MEAN))
        assertEquals(Category.ACTIVITY, Signals.kindOf("steps").category)
        Signals.declare(SignalKind("loom.knots", "Knots", "count", Category.PRACTICE, DailyRollup.SUM))
        assertEquals(Category.PRACTICE, Signals.kindOf("loom.knots").category)
        assertTrue(Signals.isDeclared("loom.knots"))
    }
}
