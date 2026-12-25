package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which kept normals an open file may hold: none from before something was hidden, and all of them where nothing is. */
class HiddenTest {
    private val zone = TimeZone.UTC; private val today = LocalDate(2026, 12, 23); private val hc = "import:healthconnect"
    private class Files : RepoSink {
        val all = LinkedHashMap<String, ByteArray>()
        override fun write(path: String, bytes: ByteArray) { all[path] = bytes }
        fun normals() = all.filterKeys { "baseline" in it }.values.map { BaselineFile.parse(it.decodeToString()) }
    }
    private fun zip(l: Ledger, locked: Boolean, state: (String) -> String = { it }): ByteArray {
        val out = BytesOut(); ZipSink(out).use { z -> l.export(object : RepoSink { override fun write(path: String, bytes: ByteArray) = z.write(path, if (path == EbbflowState.PATH) state(bytes.decodeToString()).encodeToByteArray() else bytes) }, locked = locked) }
        return out.bytes()
    }
    private fun of(key: String, d: Int, h: Int, v: Double, src: String = Mine.ME) = Observation.of(key, today.minusDays(d).atMs(h, 0, zone), v, Signals.kindOf(key).unit, Resolution.SESSION, src, zone.id)

    /** A phone, and how many days before [today] it is there. */
    private inner class Phone(var day: Int) {
        val l = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.minusDays(day).atMs(19, 0, zone)) })
        fun live(until: Int, rows: (Int) -> List<Observation>): Phone { while (day > until) { day--; l.add(rows(day)); l.settleChanged(); l.analyse() }; return this }
        fun open(): List<BaselineFile> { val f = Files(); l.export(f); return f.normals() }
        val kept get() = l.store.baselines()
        val hid get() = l.store.text("normals.hid")
    }
    private fun plain(d: Int) = listOf(of("steps", d, 9, 5000.0 + d, hc), of("flights", d, 8, 3.0, hc))
    private fun both(d: Int) = listOf(of("mood", d, 15, 1.0), of("steps", d, 9, 5000.0 + d, hc)) + if (d % 2 == 0) listOf(of("energy.felt", d, 9, 4.0)) else emptyList()

    @Test fun whoHidesNothingLosesNothing() {
        val p = Phone(60).live(0, ::plain); val all = p.kept.map { it.at }.toSet(); assertTrue(all.size > 6); assertTrue(p.open().map { it.at }.containsAll(all))
        // A backup from an earlier build, a move with an open file, and an earlier build's own record.
        val q = Phone(0); q.l.restore(BytesIn(zip(p.l, true) { it.replace("\"apart\"", "\"was\"") })); assertEquals(all, q.kept.map { it.at }.toSet()); assertTrue(q.open().map { it.at }.containsAll(all))
        val o = Phone(0); o.l.restore(BytesIn(zip(q.l, false))); assertTrue(o.kept.map { it.at }.containsAll(all))
        p.l.store.putText("normals.apart", null); p.l.analyse(); assertNull(p.hid); assertTrue(p.open().map { it.at }.containsAll(all))
        // Where it did hide something, when is not known.
        p.l.store.withdrawSource("import:x", 0); p.l.add(listOf(of("steps", 1, 9, 1.0, "import:x"))); p.l.store.withdrawSource("import:x", 0); p.l.store.putText("normals.apart", null); p.l.analyse(); assertEquals(1, p.open().size); assertEquals(all, p.kept.map { it.at }.toSet())
    }

    @Test fun anEarlierBuildsRecordLosesNoNormalToWhatIsOn() {
        fun old(l: Ledger, locked: Boolean) = zip(l, locked) { it.replace("\"apart\"", "\"was\"").replace("\"hid\"", "\"wash\"") }
        val p = Phone(60); p.l.change { it.copy(open = setOf("mood")) }; p.live(0, ::both); val n = p.kept.size; assertTrue(n > 6)
        for (locked in listOf(true, false)) { val q = Phone(0); q.l.restore(BytesIn(old(p.l, locked))); assertTrue(q.open().size >= n, "$locked"); assertTrue(q.open().any { it.signal("mood") != null }) }
        // Stopped there, read again here.
        p.l.withdraw(listOf(hc)); val q = Phone(0); q.l.restore(BytesIn(old(p.l, true))); assertEquals(1, q.open().size); q.l.resume(listOf(hc)); assertTrue(q.open().size >= n)
        // Off there: hidden until it is on.
        p.l.resume(listOf(hc)); p.l.change { it.copy(open = emptySet()) }; val r = Phone(0); r.l.restore(BytesIn(old(p.l, true))); assertTrue(r.open().none { it.signal("mood") != null }); assertEquals(1, r.open().size)
    }

    @Test fun aStopThatWasCutOffLeavesNothingBehind() {
        val p = Phone(40).live(10) { d -> listOf(of("steps", d, 9, 9000.0, hc), of("steps", d, 9, 100.0, "app:b"), of("caffeine.mg", d, 9, 80.0, hc)) }
        // Closed before the days were settled again.
        p.l.store.putText("settled.algo", null); p.l.store.withdrawSource(hc, today.minusDays(p.day).atMs(19, 0, zone)); p.l.store.putText("normals.hid", "${today.minusDays(p.day).atMs(19, 0, zone)} $hc")
        val again = Ledger(p.l.store, "t", { zone }, { Instant.fromEpochMilliseconds(today.minusDays(5).atMs(19, 0, zone)) }); again.analyse(); val f = Files(); again.export(f)
        assertTrue(f.normals().isNotEmpty() && f.normals().all { n -> n.signals.none { it.center > 100 } })
    }

    @Test fun daysOffAreNotDaysWithout() {
        val beer = Habit("b", "alcohol.drinks", "Alcohol", HabitHow.AMOUNT, since = "2026-09-24"); val key = "alcohol.drinks"
        fun zeros(p: Phone) = p.l.analyse().days.days(key).filterValues { it == 0.0 }.keys
        for (older in listOf(false, true)) {
            val p = Phone(90); p.l.change { it.copy(open = setOf(key)).adding(beer).adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "2026-09-24")) }
            p.live(60) { d -> listOf(of("water.ml", d, 8, 250.0)) + if (d % 2 == 0) listOf(of(key, d, 20, 10.0)) else emptyList() }
            val was = p.l.mine; val told = zeros(p); assertTrue(told.size > 10)
            // Off by mistake, and back: nothing happened.
            p.l.change { it.copy(open = emptySet()) }; p.l.change { it.copy(open = setOf(key)) }; assertEquals(was, p.l.mine); p.l.change { it.copy(open = emptySet()) }; p.l.change { was }; assertEquals(was, p.l.mine)
            p.l.change { it.copy(open = emptySet()) }; if (older) p.l.mine = p.l.mine.copy(habits = was.habits)
            p.live(10) { d -> listOf(of("water.ml", d, 8, 250.0)) }; p.l.change { it.copy(open = setOf(key)) }
            p.live(0) { d -> listOf(of("water.ml", d, 8, 250.0)) }
            val z = zeros(p); assertTrue(z.none { it > today.minusDays(60) && it < today.minusDays(10) }, "off: nobody knows, $older $z"); assertTrue(z.count { it >= today.minusDays(10) } > 5); assertTrue(z.containsAll(told - today.minusDays(60) - today.minusDays(61)))
        }
    }

    @Test fun aPauseIsStillAPauseAfterAnOlderBackup() {
        val h = Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "2026-10-01"); val then = Mine(habits = listOf(h))
        val now = Mine(habits = listOf(h.copy(since = "2026-12-01", earlier = listOf("2026-10-01/2026-10-20"))))
        assertEquals(listOf("2026-10-01/2026-10-20"), now.with(then).habits.single().earlier)
        assertEquals(listOf("2026-10-01/2026-12-01"), Mine(habits = listOf(h.copy(since = "2026-12-01"))).with(then).habits.single().earlier)
    }

    @Test fun aJoinedSensitiveSignalDoesNotTravelInTheOthersNormal() {
        val b = Phone(40); b.l.change { it.copy(open = setOf("mood"), merged = mapOf("mood" to "energy.felt")) }; b.live(0, ::both)
        val a = Phone(0); a.l.change { it.adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "2026-12-23")) }; assertTrue(a.l.mine.off("mood"))
        a.l.restore(BytesIn(zip(b.l, false)))
        (a.kept + a.open()).mapNotNull { it.signal("energy.felt") }.forEach { n -> assertEquals(4.0, n.center); assertNull(n.hourly[15]) }
        // Off, the other is itself again, and so is its normal.
        b.l.change { it.copy(open = emptySet()) }; b.day = 40; val c = Phone(60); c.l.change { it.copy(open = setOf("mood"), merged = mapOf("mood" to "energy.felt")) }; c.live(50, ::both); c.l.change { it.copy(open = emptySet()) }
        c.live(0) { d -> both(d).filter { it.key != "mood" } }; assertTrue(c.kept.count { it.signal("energy.felt")?.center == 4.0 } > 3)
    }

    @Test fun aBackupFromWhenASourceWasStoppedHidesNothingThatIsRead() {
        val p = Phone(60).live(10, ::plain); p.l.withdraw(listOf(hc)); val f = zip(p.l, true); p.day = 9; p.l.resume(listOf(hc)); p.live(0, ::plain)
        val before = p.open().size; assertTrue(before > 6); p.l.restore(BytesIn(f)); assertNull(p.hid); assertEquals(before, p.open().size)
        // On a new phone it stays stopped, and hidden.
        val q = Phone(0); q.l.restore(BytesIn(f)); assertTrue(q.open().isEmpty()); assertTrue(q.kept.isNotEmpty()); q.l.resume(listOf(hc)); assertTrue(q.open().size > 5)
    }

    @Test fun aClockThatWasAheadHidesNothingLess() {
        val p = Phone(30); p.l.add((0..80).flatMap { listOf(of("water.ml", it, 8, 250.0), of("water.ml", it, 10, 7777.0, hc)) }); p.l.settleChanged(); p.day = 2; p.l.analyse()
        p.day = 4; p.l.withdraw(listOf(hc)); assertEquals(listOf(250.0), p.open().map { it.signal("water.ml")?.center })
    }

    @Test fun aClockThatWasAheadHidesNothingLessOnANewPhone() {
        val p = Phone(30); p.l.add((0..80).flatMap { listOf(of("water.ml", it, 8, 250.0), of("water.ml", it, 10, 7777.0, hc)) }); p.l.settleChanged(); p.day = 2; p.l.analyse()
        p.day = 4; p.l.withdraw(listOf(hc)); val q = Phone(3); q.l.restore(BytesIn(zip(p.l, true))); assertTrue(q.open().none { it.signal("water.ml")!!.center > 250 })
    }

    @Test fun aDamagedFileDoesNoHarm() {
        val p = Phone(5).live(0, ::plain); var told = false
        val f = zip(p.l, true) { t -> t.replace(Regex("\"hid\": \\{\\s*\\}"), "\"hid\": {\"a\\\\nb c\": 5, \"far\": ${Long.MAX_VALUE}}").also { told = "far" in it } }
        assertTrue(told); val q = Phone(0); q.l.restore(BytesIn(f)); assertTrue(q.open().isNotEmpty()); q.l.change { it.copy(latitude = 1) }; assertNull(q.hid)
        q.l.store.putText("normals.hid", "x y\n12"); assertTrue(q.open().isNotEmpty())
    }
}
