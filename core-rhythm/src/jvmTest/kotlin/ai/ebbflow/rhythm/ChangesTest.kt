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

    /** Later nights at weekends, one night carrying over to the next. */
    private fun bed(seed: Int, days: Int, by: (Int) -> Double, sd: Double = 35.0): DayTable {
        val r = java.util.Random(seed.toLong() + 900); var e = 0.0
        return DayTable(mapOf("sleep.midpoint" to (0 until days).associate { d -> e = 0.3 * e + sd * 0.95 * r.nextGaussian(); val day = Fixtures.START.plusDays(d); day to 190 + by(d) + e + if (Perspective.isWeekend(day)) 60 else 0 }))
    }

    @Test fun anHourLaterToBedIsNoticed() {
        val n = (1..40).count { s -> ChangeDetector().detect(bed(s, 140, { d -> if (d < 100) 0.0 else 60.0 }), listOf("sleep.midpoint")).any { it.direction == Direction.UP && it.until >= Fixtures.START.plusDays(110).toString() } }
        val none = (1..60).sumOf { ChangeDetector().detect(bed(it, 256, { 0.0 }), listOf("sleep.midpoint")).size } / 60.0
        println("an hour later to bed: $n of 40; steady: $none"); assertTrue("$n", n >= 28); assertTrue("$none", none <= 0.6)
    }

    @Test fun whatIsOverIsOver() {
        val r = java.util.Random(12); var wrong = 0; var found = 0
        for (s in 1..40) {
            // A week ill, and then the heart is as before.
            val ill = DayTable(mapOf("hr.resting" to (0 until 124).associate { Fixtures.START.plusDays(it) to 58 + 1.8 * r.nextGaussian() + if (it in 113..119) 7 else 0 }))
            val e = ChangeDetector().detect(ill, listOf("hr.resting")).lastOrNull { it.direction == Direction.UP && it.until >= Fixtures.START.plusDays(113).toString() } ?: continue
            found++; if (e.until > Fixtures.START.plusDays(121).toString()) wrong++
        }
        // Three weeks without a workout, then back to four a week for ten days.
        val back = (1..40).mapNotNull { s -> ChangeDetector().detect(life(s, 141, train = { d -> if (d in 110..130) 0.0 else 0.6 }), listOf("exercise.minutes")).lastOrNull { it.direction == Direction.DOWN && it.until >= Fixtures.START.plusDays(112).toString() } }
        val still = back.count { it.until >= Fixtures.START.plusDays(140).toString() }
        println("ill: found $found, still told $wrong; workouts: found ${back.size}, still told $still")
        assertTrue("$found", found >= 34); assertTrue("$wrong", wrong <= 3); assertTrue("$still", still <= 4)
    }

    @Test fun anOddWeekEndsNothingAndExplainsNothing() {
        // More steps from day 90 on, and a week in bed long after.
        val list = (1..30).mapNotNull { s -> val r = java.util.Random(s + 40L); val t = DayTable(mapOf("steps" to (0 until 150).associate { d -> Fixtures.START.plusDays(d) to (6800 + 1500 * r.nextGaussian()) * (if (d >= 90) 1.7 else 1.0) * (if (d in 126..131) 0.35 else 1.0) }))
            ChangeDetector().detect(t, listOf("steps")).firstOrNull { it.direction == Direction.UP && it.until >= Fixtures.START.plusDays(100).toString() } }
        val last = list.count { it.until >= Fixtures.START.plusDays(148).toString() }
        println("a rise and a cold: ${list.size} found, $last still so"); assertTrue("${list.size}", list.size >= 27); assertTrue("$last", last >= list.size - 2)
        val from = kotlinx.datetime.LocalDate.parse(list[0].from)
        val cold = Mark("c", "ill", Fixtures.START.plusDays(126).toString(), Fixtures.START.plusDays(131).toString()); val job = Mark("j", "work", Fixtures.START.plusDays(88).toString())
        assertTrue(!cold.mayExplain(from) && job.mayExplain(from))
    }

    @Test fun weeksWithoutAReadingEndAChange() {
        val r = java.util.Random(3)
        val t = DayTable(mapOf("steps" to ((0 until 100) + (165 until 172)).associate { d -> Fixtures.START.plusDays(d) to (8600 + 900 * r.nextGaussian()) * (if (d >= 85) 0.6 else 1.0) }))
        val e = ChangeDetector().detect(t, listOf("steps")).first { it.direction == Direction.DOWN }
        assertTrue(e.until, e.until <= Fixtures.START.plusDays(100).toString())
    }
}
