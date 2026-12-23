package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NudgesTest {
    private val zone = TimeZone.of("Asia/Kolkata"); private val day = LocalDate(2026, 12, 23)
    private val read = Habit("read", "habit.read", "Read", HabitHow.DONE, at = 20 * 60, remind = true, since = "2026-12-01")

    @Test fun nothingIsSentUnasked() = assertTrue(Nudges.ahead(Mine(habits = listOf(read.copy(remind = false))), day.atMs(8, 0, zone), zone).isEmpty())

    @Test fun whatIsDoneIsNotAskedAgain() {
        val m = Mine(habits = listOf(read), checkin = Checkin(true, 21 * 60)); val now = day.atMs(8, 0, zone)
        assertEquals(listOf("Read", "Today?", "Read", "Today?"), Nudges.ahead(m, now, zone).map { it.title })
        val left = Nudges.ahead(m, now, zone) { _, d -> d == day.toEpochDay() }
        assertEquals(listOf(day.plusDays(1).atMs(20, 0, zone), day.plusDays(1).atMs(21, 0, zone)), left.map { it.atMs })
        assertEquals(2, Nudges.ahead(m, day.atMs(21, 30, zone), zone).size)
    }

    @Test fun aTestSaysWhichKindOfDayItIs() {
        val t = SelfTest("t", "No phone after 22:00", null, "sleep.minutes", 1, day.toString(), "10" + "01".repeat(13), remind = 9 * 60)
        assertEquals(listOf("No phone after 22:00", "Today as usual"), Nudges.ahead(Mine(tests = listOf(t)), day.atMs(8, 0, zone), zone).map { it.title })
        assertTrue(Nudges.ahead(Mine(tests = listOf(t.copy(stopped = day.toString()))), day.atMs(8, 0, zone), zone).isEmpty())
    }
}
