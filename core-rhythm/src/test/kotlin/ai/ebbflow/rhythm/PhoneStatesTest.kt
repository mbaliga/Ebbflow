package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneStatesTest {
    private val day = Fixtures.START
    private val z = Fixtures.ZONE.id
    private fun at(h: Int, m: Int = 0) = Fixtures.at(day, h, m)
    private fun look(h: Int, m: Int, s: StateLook.Sound, dnd: Boolean = false, seen: Boolean = false) = StateLook(at(h, m), s, dnd, null, seen)
    private fun minutes(rows: List<Observation>, key: String) = rows.filter { it.key == key }.sumOf { it.value }

    @Test fun screenTimeIsCutAtTheHourAndNeverTwice() {
        val ev = listOf(ScreenEvent(at(9, 50), ScreenEvent.Type.ON), ScreenEvent(at(9, 50), ScreenEvent.Type.UNLOCK), ScreenEvent(at(10, 20), ScreenEvent.Type.OFF))
        val a = PhoneStates.screen(ev, at(8), at(10), z); val b = PhoneStates.screen(ev, at(10), at(11), z)
        assertEquals(10.0, minutes(a, "phone.screen.minutes"), 1e-9)
        assertEquals(20.0, minutes(b, "phone.screen.minutes"), 1e-9)
        assertEquals(1.0, minutes(a + b, "phone.unlocks"), 0.0)
        assertTrue(a.all { it.edgeMs == null })
    }

    @Test fun anOpenScreenWhenThePhoneDiedIsDropped() {
        val ev = listOf(ScreenEvent(at(9), ScreenEvent.Type.ON), ScreenEvent(at(12), ScreenEvent.Type.STARTUP))
        assertTrue(PhoneStates.onSpans(ev, at(13)).isEmpty())
    }

    @Test fun darkThemeComesFromThePhonesOwnLog() {
        val ev = listOf(ScreenEvent(at(7), ScreenEvent.Type.THEME, false), ScreenEvent(at(19), ScreenEvent.Type.THEME, true))
        assertEquals(180.0, minutes(PhoneStates.theme(ev, at(0), at(22), z), "phone.dark.minutes"), 1e-9)
    }

    @Test fun aChangeBetweenLooksSaysHowFarOffItMayBe() {
        val s = StateLook.Sound.SILENT; val r = StateLook.Sound.RING
        val rows = PhoneStates.looks(listOf(look(9, 0, r), look(9, 15, r), look(9, 30, s), look(9, 45, s), look(10, 0, r)), at(9), at(10), z)
        assertEquals(30.0, minutes(rows, "phone.silent.minutes"), 1e-9)
        assertEquals(450_000L, rows.first().edgeMs)
        // Woken by the change itself, the edge is right.
        val seen = PhoneStates.looks(listOf(look(9, 0, r), look(9, 20, s, seen = true), look(9, 40, r, seen = true)), at(9), at(10), z)
        assertEquals(20.0, minutes(seen, "phone.silent.minutes"), 1e-9)
        assertEquals(0L, seen.first().edgeMs)
    }

    @Test fun hoursWithoutALookAreUnknown() {
        val s = StateLook.Sound.VIBRATE
        assertTrue(PhoneStates.looks(listOf(look(1, 0, s), look(9, 0, s)), at(0), at(12), z).isEmpty())
    }

    @Test fun theLongestRestSkipsAGlanceAtTheClock() {
        val on = listOf(Span(at(18, 30), at(22, 30)), Span(at(22, 40), at(22, 50))).map { Span(it.start - 86_400_000, it.end - 86_400_000) } +
            Span(at(3), at(3) + 20_000) + Span(at(6, 50), at(7, 30))
        assertEquals(480.0, PhoneStates.rest(on, day, Fixtures.ZONE)!!.value, 1e-9)
        assertNull(PhoneStates.rest(on.take(1), day, Fixtures.ZONE))
    }
}
