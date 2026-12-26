package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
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
