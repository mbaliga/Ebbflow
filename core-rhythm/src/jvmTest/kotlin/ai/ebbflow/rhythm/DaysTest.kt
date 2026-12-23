package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate

/** Days with nothing recorded, phone sessions and readings that change at their source. */
class DaysTest {
    private val d0 = Fixtures.START
    private fun day(i: Int) = d0.plusDays(i.toLong())
    private fun practice(i: Int, min: Double = 30.0) =
        Observation.of("bocal.practice.minutes", Fixtures.at(day(i), 8), min, "min", Resolution.SAMPLE, "bocal", Fixtures.ZONE.id)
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
        val file = BaselineCalculator(28, 14, "test").compute(table, obs, listOf("bocal.practice.minutes"), day(59), Instant.fromEpochMilliseconds(0), Fixtures.ZONE)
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
}
