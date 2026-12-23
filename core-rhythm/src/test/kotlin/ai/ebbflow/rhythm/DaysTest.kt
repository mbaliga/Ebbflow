package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** Days with nothing recorded, nights, phone sessions and readings that change at their source. */
class DaysTest {
    private val d0 = Fixtures.START
    private fun day(i: Int) = d0.plusDays(i.toLong())
    private fun practice(i: Int, min: Double = 30.0) =
        Observation.of("bocal.practice.minutes", Fixtures.at(day(i), 8), min, "min", Resolution.SAMPLE, "bocal", Fixtures.ZONE.id)
    private fun span(i: Int, h: Int, m: Int, j: Int, h2: Int, m2: Int) = Span(Fixtures.at(day(i), h, m), Fixtures.at(day(j), h2, m2))
    private fun coverage(src: String, days: IntRange) = Coverage(mapOf(src to days.mapTo(HashSet()) { day(it) }))

    @Test fun coveredDaysWithoutPracticeAreZeroAndOthersStayUnknown() {
        val t = DayTable.of(listOf(practice(5), practice(9)), coverage("bocal", 0..12))
        val days = t.days("bocal.practice.minutes")
        assertEquals(day(5), days.firstKey()) // nothing is claimed about days before the first reading
        assertEquals(8, days.size)
        assertEquals(2, days.values.count { it > 0 })
        // Another source being alive says nothing about practice.
        assertEquals(2, DayTable.of(listOf(practice(5), practice(9)), coverage("liftoff", 0..12)).days("bocal.practice.minutes").size)
    }

    @Test fun normalSaysHowOftenAHabitHappens() {
        val obs = (0 until 60 step 3).map { practice(it) }
        val table = DayTable.of(obs, coverage("bocal", 0..59))
        val file = BaselineCalculator(28, 14, "test").compute(table, obs, listOf("bocal.practice.minutes"), day(59), Instant.EPOCH, Fixtures.ZONE)
        val s = file.signals.single()
        assertTrue(s.comesAndGoes)
        assertEquals(28, s.n)
        assertTrue("active on ${s.activeDays}", s.activeDays in 9..10)
        assertEquals(30.0, s.centerActive!!, 1e-9)
    }

    @Test fun aHabitThatStartsOrStopsIsAChangeInHowOften() {
        val obs = (0 until 60).filter { if (it < 40) it % 7 == 0 else it % 7 != 0 }.map { practice(it) }
        val change = ChangeDetector().detect(DayTable.of(obs, coverage("bocal", 0..59))).single()
        assertEquals(ChangeDetector.DAYS_A_WEEK, change.unit)
        assertEquals(Direction.UP, change.direction)
        assertTrue(change.from, LocalDate.parse(change.from) in day(37)..day(44))
        val steady = (0 until 120).filter { it % 3 == 0 }.map { practice(it) }
        assertTrue(ChangeDetector().detect(DayTable.of(steady, coverage("bocal", 0..119))).isEmpty())
    }

    @Test fun oneNightRecordedTwiceIsOneNight() {
        val phone = SleepSession(span(0, 23, 0, 1, 7, 0), "phone", Fixtures.ZONE.id)
        val watch = SleepSession(span(0, 23, 20, 1, 6, 50), "watch", Fixtures.ZONE.id, listOf(
            span(0, 23, 20, 1, 3, 0) to SleepStage.LIGHT, span(1, 3, 0, 1, 3, 30) to SleepStage.AWAKE,
            span(1, 3, 30, 1, 5, 0) to SleepStage.DEEP, span(1, 5, 0, 1, 6, 50) to SleepStage.REM))
        val out = Nights.observations(listOf(phone, watch), "import:healthconnect").associate { it.key to it.value }
        assertEquals(420.0, out.getValue("sleep.minutes"), 0.1) // 450 in bed on the watch, 30 of them awake
        assertEquals(90.0, out.getValue("sleep.deep.minutes"), 0.1)
        assertEquals(110.0, out.getValue("sleep.rem.minutes"), 0.1)
        assertEquals(0.0, out.getValue("sleep.nap.minutes"), 0.0)
        assertEquals(185.0, out.getValue("sleep.midpoint"), 0.1) // 03:05
    }

    @Test fun aBrokenNightIsOneAndANapIsNotANight() {
        val a = SleepSession(span(0, 23, 0, 1, 2, 0), "w", Fixtures.ZONE.id)
        val b = SleepSession(span(1, 2, 40, 1, 7, 0), "w", Fixtures.ZONE.id)
        val nap = SleepSession(span(1, 14, 0, 1, 14, 45), "w", Fixtures.ZONE.id)
        val alone = SleepSession(span(2, 15, 0, 2, 15, 30), "w", Fixtures.ZONE.id)
        val out = Nights.observations(listOf(a, b, nap, alone), "hc")
        assertEquals(440.0, out.single { it.key == "sleep.minutes" }.value, 0.1)
        assertEquals(listOf(45.0, 30.0), out.filter { it.key == "sleep.nap.minutes" }.map { it.value })
    }

    @Test fun aWorkoutInTwoAppsCountsOnce() {
        val rows = Workouts.observations(listOf(ExerciseSession(span(0, 7, 0, 0, 7, 40), "phone", "UTC"),
            ExerciseSession(span(0, 7, 5, 0, 7, 45), "watch", "UTC")), "hc")
        assertEquals(45.0, rows.single().value, 1e-9)
    }

    @Test fun anAppOpenAcrossTwoReadingsIsNeitherLostNorCountedTwice() {
        val h = 3_600_000L
        val events = listOf(UsageEvent("a", 10 * h - 600_000, UsageEvent.Type.FRONT), UsageEvent("a", 10 * h + 900_000, UsageEvent.Type.BACK),
            UsageEvent("b", 10 * h + 900_000, UsageEvent.Type.FRONT), UsageEvent(null, 10 * h + 1_200_000, UsageEvent.Type.DARK))
        val first = UsageSessions.sessions(events, 8 * h, 10 * h); val second = UsageSessions.sessions(events, 10 * h, 12 * h)
        assertEquals(1_500_000L, (first + second).filter { it.pkg == "a" }.sumOf { it.span.length })
        assertEquals(1, (first + second).count { it.pkg == "a" && it.startedHere })
        assertEquals(300_000L, second.single { it.pkg == "b" }.span.length)
    }

    @Test fun theRecordFollowsItsSourceButNeverUndoesThePerson() {
        val kept = practice(1); val edited = practice(2); val gone = practice(3)
        val mine = practice(4).copy(retractedAtMs = 1, retractedBy = Reconcile.BY_PERSON)
        val back = practice(5).copy(retractedAtMs = 1, retractedBy = Reconcile.BY_SOURCE)
        val plan = Reconcile.plan(listOf(kept, edited, gone, mine, back),
            listOf(kept, edited.copy(value = 44.0), practice(4), practice(5), practice(6)))
        assertEquals(setOf(edited.id, back.id, practice(6).id), plan.write.map { it.id }.toSet())
        assertEquals(listOf(gone.id), plan.withdraw)
    }

    @Test fun oldPhonePlusWatchDaysKeepTheOneThatRecordedMost() {
        fun old(dev: String, v: Double, h: Int) = Observation.of("steps", Fixtures.at(day(0), h), v, "count", Resolution.SAMPLE,
            "import:healthconnect", Fixtures.ZONE.id, device = dev, algo = Reconcile.OLD_IMPORT)
        val rows = listOf(old("phone", 1000.0, 9), old("watch", 700.0, 9), old("watch", 400.0, 10))
        assertEquals(listOf(rows[0].id), Reconcile.oldDuplicates(rows))
        assertTrue(Reconcile.oldDuplicates(rows.map { it.copy(algo = "hc-hourly/1") }).isEmpty())
        assertFalse(rows.isEmpty())
        assertNull(rows[0].retractedBy)
    }
}
