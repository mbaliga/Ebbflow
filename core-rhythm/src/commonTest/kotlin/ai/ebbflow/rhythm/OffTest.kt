package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Stopping a source, switching a sensitive signal off, and what a file then holds. */
class OffTest {
    private val zone = TimeZone.UTC; private val today = LocalDate(2026, 12, 23); private val hc = "import:healthconnect"
    private fun ledger() = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) })
    private fun weight(d: Int) = Observation.of("weight.kg", today.minusDays(d).atMs(8, 0, zone), 70.0 + d, "kg", Resolution.SESSION, hc, zone.id)
    private fun steps(d: Int) = Observation.of("steps", today.minusDays(d).atMs(9, 0, zone), 5000.0 + d, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(d).atMs(10, 0, zone), app = "a", device = "Watch", deviceKind = DeviceKind.WATCH)
    private val mood = Habit("m", "mood", "Mood", HabitHow.SCALE, since = "2026-12-01")
    private class Files : RepoSink { val all = LinkedHashMap<String, ByteArray>(); override fun write(path: String, bytes: ByteArray) { all[path] = bytes }; fun text() = all.entries.joinToString("\n") { it.key + it.value.decodeToString() } }
    private fun zip(l: Ledger, locked: Boolean): ByteArray { val out = BytesOut(); ZipSink(out).use { l.export(it, locked = locked) }; return out.bytes() }

    @Test fun aStoppedSourceComesBackWhole() {
        val l = ledger(); l.add((1..40).map(::steps)); l.settleChanged(); val before = l.analyse().days.days("steps")
        assertEquals(40, l.withdraw(listOf(hc))); assertTrue(l.analyse().days.days("steps").isEmpty())
        val open = Files(); l.export(open); assertFalse(open.text().contains("5001"), "a file anyone can open has nothing of a stopped source")
        assertEquals(40, l.resume(listOf(hc))); assertEquals(before, l.analyse().days.days("steps"))
        // Reading the last month again changes nothing about the older days.
        l.follow(hc, today.minusDays(29).startMs(zone), today.plusDays(1).startMs(zone), (1..29).map(::steps)); l.settleChanged()
        assertEquals(before, l.analyse().days.days("steps"))
    }

    @Test fun aBackupOfAStoppedSourceComesBackToo() {
        val old = ledger(); old.add((1..10).map(::steps)); old.withdraw(listOf(hc)); val file = zip(old, locked = true)
        val fresh = ledger(); val told = fresh.restore(BytesIn(file)); assertEquals(setOf(hc), told.stopped); assertTrue(fresh.analyse().days.days("steps").isEmpty(), "stopped stays stopped"); fresh.resume(listOf(hc)); assertEquals(10, fresh.analyse().days.days("steps").size)
        fresh.follow(hc, today.minusDays(29).startMs(zone), today.plusDays(1).startMs(zone), emptyList()); fresh.settleChanged(); assertEquals(10, fresh.analyse().days.days("steps").size)
        val reading = ledger(); reading.add(listOf(steps(0))); assertTrue(reading.restore(BytesIn(file)).stopped.isEmpty()); assertEquals(11, reading.analyse().days.days("steps").size, "it is being read here")
        val stopped = ledger(); stopped.restore(BytesIn(file), setOf(hc)); assertTrue(stopped.analyse().days.days("steps").isEmpty()); stopped.resume(listOf(hc)); assertEquals(10, stopped.analyse().days.days("steps").size)
    }

    @Test fun offIsNotReadNotShownAndInNoFile() {
        val l = ledger(); l.add((1..10).map(::steps)); l.add((1..10).map(::weight)); assertEquals(0, l.store.plainDays().count { it.key == "weight.kg" }, "off: not taken in")
        l.change { it.copy(open = setOf("weight.kg", "mood"), habits = listOf(mood)) }; l.add((1..10).map(::weight)); l.log(mood, today, 4.0)
        assertTrue("weight.kg" in l.analyse().days.keys)
        l.change { it.copy(open = emptySet()) }
        val a = l.analyse(); assertFalse("weight.kg" in a.days.keys); assertEquals(mapOf("weight.kg" to 10, "mood" to 1), a.kept); assertTrue(l.habits(a).rows.isEmpty())
        // The source is not asked, so nothing it holds can be taken for deleted.
        l.follow(hc, today.minusDays(29).startMs(zone), today.plusDays(1).startMs(zone), (1..10).map(::steps)); assertEquals(mapOf("weight.kg" to 10, "mood" to 1), l.analyse().kept)
        val open = Files(); l.export(open); assertEquals(emptyList(), open.text().lines().filter { "weight.kg" in it || "\"mood\"" in it }.map { it.take(200) }); assertFalse(open.text().contains("\"mood\""))
        val back = ledger(); back.change { it.copy(open = setOf("weight.kg", "mood")) }; back.restore(BytesIn(zip(l, locked = true)))
        assertEquals(setOf("mood", "steps"), back.analyse().days.keys.filter { it in setOf("mood", "steps", "weight.kg") }.toSet(), "a locked backup keeps what only the person knows")
        l.change { it.copy(open = setOf("weight.kg")) }; assertEquals(10, l.analyse().days.days("weight.kg").size, "on again: it is all there")
        assertEquals(0, l.dropKept("weight.kg"), "only what is off can be removed"); l.change { it.copy(open = emptySet()) }; assertEquals(10, l.dropKept("weight.kg")); assertEquals(mapOf("mood" to 1), l.analyse().kept)
    }

    @Test fun aRestoreKeepsBothAndSwitchesNothingOn() {
        val old = ledger(); val reading = Habit("r", "habit.r", "Reading", HabitHow.DONE, since = "2026-11-01")
        old.change { Mine(open = setOf("weight.kg", "mood"), habits = listOf(mood, reading), marks = listOf(Mark("t", "travel", "2026-12-02", "2026-12-04")), tests = listOf(SelfTest("s", "Walk", "steps", "sleep.minutes", 1, "2026-12-01", "10")), readers = setOf("some.app"), names = mapOf("steps" to "Paces")) }
        old.add((1..5).map(::weight)); old.log(mood, today, 3.0); old.log(reading, today); val file = zip(old, locked = true)
        val here = ledger(); val walk = Habit("w", "habit.w", "Walk", HabitHow.DONE, since = "2026-12-20"); here.change { it.copy(habits = listOf(walk), names = mapOf("steps" to "Steps today")) }
        repeat(2) {
            val s = here.restore(BytesIn(file)); assertEquals(mapOf("weight.kg" to 5, "mood" to 1), s.leftOut)
            val m = here.mine; assertEquals(listOf("w", "m", "r"), m.habits.map { it.id }); assertEquals(1, m.marks.size); assertEquals(1, m.tests.size); assertEquals("Steps today", m.names["steps"])
            assertTrue(m.open.isEmpty()); assertTrue(m.readers.isEmpty())
        }
        assertEquals(mapOf("mood" to 1), here.analyse().kept, "what was written down is kept, hidden")
        val fresh = ledger(); fresh.restore(BytesIn(file)); assertEquals(setOf("weight.kg", "mood"), fresh.mine.open); assertEquals(5, fresh.analyse().days.days("weight.kg").size)
    }

    @Test fun bodySignalsAreToldAgainstTheUsual() {
        assertEquals("Blood oxygen below usual", Say.unusual("spo2", "Blood oxygen", false)); assertEquals("Resting heart rate above usual", Say.unusual("hr.resting", "Resting heart rate", true))
        assertEquals("Below usual", Say.tag(Place.LOW, 12, timing = false, body = true)); assertEquals("Low", Say.tag(Place.LOW, 12, timing = false)); assertEquals("Few steps", Say.unusual("steps", "Steps", false))
    }
}
