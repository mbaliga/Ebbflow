package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import java.util.TreeMap

class PerspectiveTest {
    private val monday = LocalDate(2026, 12, 21)
    private fun table(vararg v: Pair<LocalDate, Double>) = DayTable(mapOf("steps" to TreeMap(v.toMap())), mapOf("steps" to "count"))

    @Test fun aBoxShowsTheMiddleHalfAndTheOddDays() {
        val s = Spread.of(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 40.0))!!
        assertEquals(5.5, s.median, 1e-9)
        assertEquals(3.25, s.q1, 1e-9); assertEquals(7.75, s.q3, 1e-9)
        assertEquals(1.0, s.whiskerLow, 0.0); assertEquals(9.0, s.whiskerHigh, 0.0)
        assertEquals(listOf(40.0), s.outliers)
        assertNull(Spread.of(listOf(1.0, 2.0, 3.0, 4.0)))
    }

    @Test fun aMondayIsReadAgainstMondays() {
        val days = (1..70).map { monday.minusDays(it.toLong()) to if (monday.minusDays(it.toLong()).dayOfWeek == DayOfWeek.MONDAY) 4000.0 + it else 9000.0 }
        val p = Perspective.of(table(*(days + (monday to 6000.0)).toTypedArray()), "steps", monday)!!
        assertEquals(10, p.sameWeekday.days.size)
        assertEquals(50, p.sameKind.days.size)
        assertEquals("Higher than all of your last 10 Mondays", p.reading())
        assertNotNull(p.sameKind.spread)
    }

    @Test fun readingsArePlainAndNeverRestOnTwoDays() {
        fun reading(today: Double, vararg before: Double) = Perspective.of(
            table(*(before.mapIndexed { i, v -> monday.minusWeeks(i + 1L) to v } + (monday to today)).toTypedArray()), "steps", monday)!!.reading()
        assertNull(reading(5.0, 1.0, 2.0))
        assertEquals("Lower than all of your last 4 Mondays", reading(0.0, 1.0, 2.0, 3.0, 4.0))
        assertEquals("Much like your last 4 Mondays", reading(2.5, 1.0, 2.0, 3.0, 4.0))
        assertEquals("Higher than 3 of your last 4 Mondays", reading(3.5, 1.0, 2.0, 3.0, 4.0))
        assertEquals("The same as your last 3 Mondays", reading(1.0, 1.0, 1.0, 1.0))
    }

    @Test fun aDayStillGoingIsComparedUpToTheSameHour() {
        val obs = (0..5).flatMap { w -> Fixtures.stepsDay(monday.minusWeeks(w.toLong()), 10_000.0) }
            .filter { Series.localDate(it) < monday || Series.localHour(it) < 11 }
        val p = Perspective.of(DayTable.of(obs), "steps", monday, obs, hourNow = 11)!!
        assertEquals(11, p.upToHour)
        assertEquals("The same as your last 5 Mondays", p.reading())
        // Without the hour, the same morning would look far too low.
        assertEquals("Lower than all of your last 5 Mondays", Perspective.of(DayTable.of(obs), "steps", monday)!!.reading())
    }

    @Test fun weekdaysAndMonthsKeepTheirDays() {
        val days = (0..89).map { monday.minusDays(it.toLong()) to it.toDouble() }.toTypedArray()
        val week = Perspective.byWeekday(table(*days), "steps", monday)
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), week.map { it.label })
        assertEquals(84, week.sumOf { it.days.size })
        val months = Perspective.byMonth(table(*days), "steps", monday, only = DayOfWeek.MONDAY)
        assertEquals(listOf("Sep", "Oct", "Nov", "Dec"), months.map { it.label })
        assertTrue(months.last().days.all { it.first.dayOfWeek == DayOfWeek.MONDAY })
    }
}
