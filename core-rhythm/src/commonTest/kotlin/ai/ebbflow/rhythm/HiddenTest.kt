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

    /** Every way back: a day is zero only where some phone was asked about it, and always there. */
    @Test fun aBackupKnowsNothingOfTheDaysAfterIt() {
        val key = "alcohol.drinks"; val on = setOf(key); val beer = Habit("b", key, "Alcohol", HabitHow.AMOUNT, since = "2026-09-24")
        fun water(d: Int) = listOf(of("water.ml", d, 8, 250.0))
        fun zeros(p: Phone) = p.l.analyse().days.days(key).filterValues { it == 0.0 }.keys.map { (today.toEpochDay() - it.toEpochDay()).toInt() }.toSet()
        fun debug100(l: Ledger) = zip(l, true) { it.replace("\"apart\"", "\"was\"") }
        fun lived(until: Int) = Phone(90).apply { l.change { it.copy(open = on).adding(beer).adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "2026-09-24")) }; live(until) { d -> water(d) + if (d > 60) listOf(of(key, d, 20, 1.0)) else emptyList() } }
        // The last drink was sixty days ago. On a phone where it is off first, and then on.
        val all = (1..60).toSet(); val file = zip(lived(0).l, true); val a = Phone(0); a.l.change { it.adding(Habit("x", "habit.x", "X", HabitHow.DONE, since = "2026-12-23")) }; a.l.restore(BytesIn(file)); assertTrue(a.l.mine.off(key)); a.l.change { it.copy(open = on) }; assertEquals(all, zeros(a))
        // Off for the last forty days there, on here without the habit; with the habit; and as the last test build wrote it.
        val p = lived(40); val early = zip(p.l, true); val kept = p.l.mine.habits; p.l.change { it.copy(open = emptySet()) }; p.live(20, ::water); val off = zip(p.l, true)
        val hers = p.l.mine; p.l.mine = hers.copy(habits = kept); val old = debug100(p.l); p.l.mine = hers; p.l.change { it.copy(open = on) }; p.live(0, ::water); val late = zip(p.l, true)
        assertEquals((41..60).toSet() + (1..20), zeros(p))
        for (f in listOf(off, old)) for (mine in listOf(false, true)) { val q = Phone(0); q.l.change { m -> m.copy(open = on).let { if (mine) it.adding(beer.copy(id = "own", since = "2026-12-13")) else it } }; q.l.add((0..12).flatMap(::water)); q.l.settleChanged(); q.l.restore(BytesIn(f)); assertEquals(if (f === old) emptySet() else (41..60).toSet(), zeros(q).filter { it > 20 }.toSet(), "$mine: the last test build did not write down when it went off, so only up to the last drink") }
        // An older backup, then a newer one, and the other way round.
        for (order in listOf(listOf(early, late), listOf(late, early), listOf(early, off, late))) { val q = Phone(0); order.forEach { q.l.restore(BytesIn(it)) }; assertEquals((41..60).toSet() + (1..20), zeros(q)) }
        // Ended and taken up again the same day, then off and on by mistake.
        val e = lived(5); e.l.change { m -> m.copy(habits = m.habits.map { if (it.id == "b") it.copy(ended = today.minusDays(5).toString()) else it }) }; e.l.change { it.adding(beer.copy(since = today.minusDays(5).toString())) }
        e.l.change { m -> m.copy(habits = m.habits.map { if (it.id == "b") it.copy(ended = today.minusDays(5).toString()) else it }) }; e.l.change { it.adding(beer.copy(since = today.minusDays(5).toString())) }
        e.l.change { it.copy(open = emptySet()) }; e.l.change { it.copy(open = on) }; e.live(0, ::water); assertEquals(all, zeros(e))
    }

    @Test fun aPhoneThatLayIdleWasNotAsked() {
        val key = "caffeine.mg"; fun water(d: Int) = listOf(of("water.ml", d, 8, 250.0))
        fun zeros(p: Phone) = p.l.analyse().days.days(key).filterValues { it == 0.0 }.keys.map { (today.toEpochDay() - it.toEpochDay()).toInt() }
        fun coffee(from: Int) = Habit("c", key, "Coffee", HabitHow.AMOUNT, since = "${today.minusDays(from)}")
        // Its nightly backup went on while another phone was used.
        val old = Phone(40); old.l.change { it.adding(coffee(40)) }; old.live(10) { d -> water(d) + if (d % 3 == 0) listOf(of(key, d, 9, 80.0)) else emptyList() }; val told = zeros(old); assertTrue(told.size > 15); old.day = 0
        val new = Phone(10); new.l.change { it.adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "${today.minusDays(10)}")) }; new.live(0, ::water); new.l.restore(BytesIn(zip(old.l, true)))
        assertEquals(told.filter { it > 10 }.toSet(), zeros(new).filter { it != 10 }.toSet())
        // And the old one in use again.
        old.l.restore(BytesIn(zip(new.l, true))); assertEquals(told.filter { it > 10 }.toSet(), zeros(old).filter { it != 10 }.toSet())
    }

    @Test fun oneTapOnAnIdlePhoneSaysNothingOfTheDaysBefore() {
        val key = "caffeine.mg"; fun water(d: Int) = listOf(of("water.ml", d, 8, 250.0))
        fun zeros(p: Phone) = p.l.analyse().days.days(key).filterValues { it == 0.0 }.keys.map { (today.toEpochDay() - it.toEpochDay()).toInt() }.toSet()
        for (ended in listOf(false, true)) for (back in listOf(false, true)) {
            val old = Phone(40); old.l.change { it.adding(Habit("c", key, "Coffee", HabitHow.AMOUNT, since = "${today.minusDays(40)}")) }; old.live(30) { d -> water(d) + if (d % 3 == 0) listOf(of(key, d, 9, 80.0)) else emptyList() }; val told = zeros(old) - 30
            val new = Phone(30); new.l.change { it.adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "${today.minusDays(30)}")) }; new.live(0, ::water)
            old.day = 0; old.l.add(water(0)); if (ended) old.l.change { m -> m.copy(habits = m.habits.map { it.copy(ended = "$today") }) }
            val at = if (back) old.apply { l.restore(BytesIn(zip(new.l, true))) } else new.apply { l.restore(BytesIn(zip(old.l, true))) }
            assertEquals(told, zeros(at) - 30, "$ended $back")
        }
    }

    @Test fun aPhonesOwnBackupChangesNothing() {
        val p = Phone(40); p.l.change { it.adding(Habit("c", "caffeine.mg", "Coffee", HabitHow.AMOUNT, since = "${today.minusDays(40)}")).adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "${today.minusDays(40)}")) }
        val first = zip(p.l, true); p.live(10) { d -> if (d % 4 == 0) listOf(of("water.ml", d, 8, 250.0), of("caffeine.mg", d, 9, 80.0)) else emptyList() }; val mid = zip(p.l, true); p.live(0) { d -> if (d % 5 == 0) listOf(of("water.ml", d, 8, 250.0)) else emptyList() }
        val was = p.l.mine; val days = p.l.analyse().days.days("caffeine.mg"); for (f in listOf(first, mid, zip(p.l, true), zip(p.l, false))) { p.l.restore(BytesIn(f)); assertEquals(was, p.l.mine); assertEquals(days, p.l.analyse().days.days("caffeine.mg")) }
    }

    /** Coffee is written down when there is one, every third day, and something else on another phone. The days between are days without. */
    @Test fun whoWritesNowAndThenWasThereAllAlong() {
        val key = "caffeine.mg"; val coffee = Habit("c", key, "Coffee", HabitHow.AMOUNT, since = "${today.minusDays(40)}"); val water = coffee.copy(id = "w", key = "water.ml")
        fun now(d: Int) = if (d % 3 == 0) listOf(of(key, d, 9, 80.0)) else emptyList()
        fun days(p: Phone) = p.l.analyse().days.days(key)
        for (same in listOf(false, true)) {
            val a = Phone(40); a.l.change { it.adding(coffee) }; a.live(0, ::now); val b = Phone(40); b.l.change { it.adding(if (same) coffee else water) }
            b.live(0) { d -> if (same) (if (d % 4 == 1) listOf(of(key, d, 12, 80.0)) else emptyList()) else listOf(of("water.ml", d, 8, 250.0)) }
            val was = days(a); assertTrue(was.count { it.value == 0.0 } > 20); a.l.restore(BytesIn(zip(b.l, true)))
            assertEquals(was.filter { (d, v) -> v == 0.0 && (!same || (days(b)[d] ?: 0.0) == 0.0) }.keys, days(a).filterValues { it == 0.0 }.keys, "$same")
        }
        // The old phone has mood each day, and it is off on the new one: the person was there all the same.
        val o = Phone(40); o.l.change { it.copy(open = setOf("mood")).adding(coffee) }; o.live(0) { d -> listOf(of("mood", d, 20, 3.0)) + if (d % 10 == 0) listOf(of(key, d, 9, 80.0)) else emptyList() }
        val n = Phone(30); n.l.change { it.adding(water) }; n.live(0) { d -> if (d % 3 == 0) listOf(of("water.ml", d, 8, 250.0)) else emptyList() }; n.l.restore(BytesIn(zip(o.l, true))); n.l.change { it.copy(open = setOf("mood")) }
        assertEquals(days(o).filterValues { it == 0.0 }.keys, days(n).filterValues { it == 0.0 }.keys)
    }

    /** Coffee every third day, and a month of something written daily since: that says nothing about the days before it. */
    @Test fun writingDailyLaterChangesNothingAboutTheDaysBefore() {
        val key = "caffeine.mg"; val p = Phone(90); p.l.change { it.adding(Habit("c", key, "Coffee", HabitHow.AMOUNT, since = "${today.minusDays(90)}")) }
        fun coffee(d: Int) = if (d % 3 == 0) listOf(of(key, d, 9, 80.0)) else emptyList()
        fun zeros(q: Phone) = q.l.analyse().days.days(key).filterValues { it == 0.0 }.keys
        p.live(45, ::coffee); val was = zeros(p) - today.minusDays(45); assertTrue(was.size > 25); val file = zip(p.l, true)
        for (until in listOf(20, 0)) { p.live(until) { d -> coffee(d) + of("water.ml", d, 8, 250.0) }; assertTrue(zeros(p).containsAll(was), "$until") }
        val n = Phone(44); n.l.change { it.adding(Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "${today.minusDays(44)}")) }; n.live(0) { d -> listOf(of("water.ml", d, 8, 250.0)) }; n.l.restore(BytesIn(file)); assertTrue(zeros(n).containsAll(was))
    }

    @Test fun aFullPhoneStillOpens() {
        val p = Phone(40).live(0, ::plain); p.l.store.putText("settled.algo", null); p.l.store.putText("normals.apart", null); val steps = p.l.analyse().days.days("steps")
        p.l.store.putText("settled.algo", null); p.l.store.putText("normals.apart", null)
        val full = object : RecordStore by p.l.store { override fun putText(name: String, text: String?) = throw IllegalStateException("full"); override fun settle(days: Collection<Long>, rows: List<Resolved>) = throw IllegalStateException("full"); override fun keepBaseline(file: BaselineFile) = throw IllegalStateException("full") }
        assertEquals(steps, Ledger(full, "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) }).analyse().days.days("steps"))
    }

    @Test fun aPauseIsStillAPauseAfterAnOlderBackup() {
        val h = Habit("w", "water.ml", "Water", HabitHow.AMOUNT, since = "2026-10-01"); val then = Mine(habits = listOf(h))
        val now = Mine(habits = listOf(h.copy(since = "2026-12-01", earlier = listOf("2026-10-01/2026-10-20"))))
        assertEquals(listOf("2026-10-01/2026-10-20"), now.with(then, today, LocalDate(2026, 10, 10)).habits.single().earlier)
        assertEquals(listOf("2026-10-01/2026-12-10"), Mine(habits = listOf(h.copy(since = "2026-12-20"))).with(then, today, LocalDate(2026, 12, 10)).habits.single().earlier)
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
