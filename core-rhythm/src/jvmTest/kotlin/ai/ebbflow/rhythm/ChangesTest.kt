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
        assertEquals("E0", drop.grade)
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

    /** What a life looks like: noisy steps, sleep that varies by three quarters of an hour, workouts on some days. */
    private fun life(seed: Int, days: Int, steps: (Int) -> Double = { 1.0 }, sleep: (Int) -> Double = { 0.0 }, train: (Int) -> Double = { 0.35 }): DayTable {
        val r = java.util.Random(seed.toLong()); val d0 = Fixtures.START
        return DayTable(mapOf("steps" to (0 until days).associate { d0.plusDays(it) to 8000 * steps(it) * kotlin.math.exp(0.33 * r.nextGaussian()) },
            "sleep.minutes" to (0 until days).associate { d0.plusDays(it) to 440 + sleep(it) + 45 * r.nextGaussian() },
            "exercise.minutes" to (0 until days).associate { d0.plusDays(it) to if (r.nextDouble() < train(it)) 30 + 20 * r.nextDouble() else 0.0 }))
    }

    @Test fun realChangesOfAnOrdinarySizeAreFound() {
        fun found(key: String, dir: Direction, l: (Int) -> DayTable) = (1..40).count { s -> ChangeDetector().detect(l(s), listOf(key)).any { it.direction == dir && it.until >= Fixtures.START.plusDays(100).toString() } }
        val half = found("steps", Direction.DOWN) { life(it, 142, steps = { d -> if (d < 100) 1.0 else 0.5 }) }
        val hour = found("sleep.minutes", Direction.DOWN) { life(it, 142, sleep = { d -> if (d < 100) 0.0 else -60.0 }) }
        val none = found("exercise.minutes", Direction.DOWN) { life(it, 142, train = { d -> if (d < 100) 0.35 else 0.0 }) }
        println("found of 40: steps halved $half, an hour less sleep $hour, no more workouts $none")
        assertTrue("steps $half", half >= 34); assertTrue("sleep $hour", hour >= 26); assertTrue("workouts $none", none >= 34)
    }

    @Test fun aSteadyLifeHasFewMarks() {
        val n = listOf("steps", "sleep.minutes", "exercise.minutes").associateWith { k -> (1..60).sumOf { ChangeDetector().detect(life(it, 256), listOf(k)).size } / 60.0 }
        println("marks in 256 steady days: $n"); assertTrue("$n", n.values.all { it <= 0.5 })
    }

    @Test fun aChangeThatLastsIsNotOver() {
        for (s in 1..20) for ((key, l) in listOf("steps" to life(s, 220, steps = { d -> if (d < 120) 1.0 else 0.4 }), "exercise.minutes" to life(s, 220, train = { d -> if (d < 120) 0.6 else 0.0 }))) {
            val e = ChangeDetector().detect(l, listOf(key)).filter { it.direction == Direction.DOWN && it.until >= Fixtures.START.plusDays(150).toString() }
            assertEquals("$s $key $e", 1, e.size); assertEquals("$s $key", Fixtures.START.plusDays(219).toString(), e.single().until)
        }
        // A bad fortnight is over when it is over.
        val dip = ChangeDetector().detect(life(3, 220, steps = { d -> if (d in 120..135) 0.3 else 1.0 }), listOf("steps")).first { it.direction == Direction.DOWN }
        assertTrue(dip.until, dip.until in Fixtures.START.plusDays(130).toString()..Fixtures.START.plusDays(145).toString())
    }
}
