package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangesTest {
    @Test fun findsThePlantedDropAndWhenItStarted() {
        val changes = ChangeDetector().detect(Fixtures.season(), listOf("steps"))
        assertEquals(1, changes.size)
        val drop = changes.single()
        assertEquals(Direction.DOWN, drop.direction)
        assertEquals(Fixtures.START.plusDays(80).toString(), drop.from)
        assertTrue(drop.before in 7600.0..8400.0)
        assertTrue(drop.after in 3600.0..4400.0)
        assertTrue(drop.sentence.startsWith("Recorded: Steps fell"))
    }

    @Test fun noiseAloneIsNotAChange() {
        val changes = ChangeDetector().detect(Fixtures.season(), listOf("sleep.minutes"))
        assertTrue("Got $changes", changes.isEmpty())
    }

    @Test fun noiseRarelyLooksLikeAChangeAcrossManySeeds() {
        // 20 records x 2 signals of pure noise around a level; one false change across all would be tolerable.
        val falseChanges = (1..20).sumOf { seed ->
            val season = Fixtures.season(seed)
            val noiseOnly = season.filter { it.key != "steps" || Series.localDate(it) < Fixtures.START.plusDays(80) }
            ChangeDetector().detect(noiseOnly, listOf("steps", "sleep.minutes")).size
        }
        assertTrue("false changes: $falseChanges", falseChanges <= 1)
    }

    @Test fun tooFewDaysSaysNothing() {
        val shortRecord = Fixtures.season().filter { Series.localDate(it) < Fixtures.START.plusDays(10) }
        assertTrue(ChangeDetector().detect(shortRecord).isEmpty())
    }
}
