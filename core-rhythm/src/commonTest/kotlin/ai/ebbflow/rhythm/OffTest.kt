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

    private fun felt(key: String, d: Int, h: Int, v: Double) = Observation.of(key, today.minusDays(d).atMs(h, 0, zone), v, Signals.kindOf(key).unit, Resolution.SESSION, Mine.ME, zone.id)

    @Test fun aSignalThatIsOffAddsNothingToTheOneItWasJoinedWith() {
        // Energy is always 4, at nine. Mood is always 1, at three, joined into it and then switched off.
        fun lived(open: Set<String>): Ledger { val l = ledger(); l.change { it.copy(open = setOf("mood")) }
            l.add((0..40).map { felt("energy.felt", it, 9, 4.0) } + (0..80).map { felt("mood", it, 15, 1.0) }); l.settleChanged()
            l.change { it.copy(merged = mapOf("mood" to "energy.felt")) }; l.analyse(); l.change { it.copy(open = open) }; return l }
        val off = lived(emptySet()); val a = off.analyse(); val n = a.snapshot!!.baseline.signal("energy.felt")!!
        assertEquals(setOf(4.0), n.hourly.filterNotNull().toSet()); assertEquals(4.0, n.center); assertEquals(41, a.days.days("energy.felt").size)
        assertTrue(a.soFar["energy.felt"].orEmpty().values.all { it == 4.0 }); assertEquals(emptyList(), off.hours(listOf("mood"), today.minusDays(9), today))
        val file = Files(); off.export(file); val bad = file.all.filterKeys { "baseline" in it || "metrics" in it || "streams" in it }.values.joinToString("\n") { it.decodeToString() }
        assertFalse("mood" in file.text(), "not even its name"); assertFalse(Regex("\"v\":1(\\.0)?[,}]").containsMatchIn(bad), "none of its values")
        // On, the two are one, and only what is worked out afresh holds both.
        val on = lived(setOf("mood")); assertEquals(81, on.analyse().days.days("energy.felt").size); assertTrue(on.store.baselines().none { b -> b.signals.any { it.key == "energy.felt" } }, "no normal of the two is put on record")
    }

    @Test fun aSignalJoinedIntoOneThatIsOffIsItselfAgain() {
        val l = ledger(); l.change { it.copy(open = setOf("mood")) }; l.add((0..40).map { felt("energy.felt", it, 9, 4.0) }); l.settleChanged(); l.change { it.copy(merged = mapOf("energy.felt" to "mood")) }
        assertEquals(41, l.analyse().days.days("mood").size); l.change { it.copy(open = emptySet()) }
        val a = l.analyse(); assertTrue("energy.felt" in a.available && "energy.felt" in a.days.keys && "mood" !in a.days.keys)
        val f = Files(); l.export(f); assertTrue(f.all.keys.none { "mood" in it }); assertTrue(f.all.keys.any { "energy.felt" in it })
        l.change { it.copy(open = setOf("mood")) }; assertEquals(41, l.analyse().days.days("mood").size, "on again: one again")
    }

    private fun Files.normals() = all.filterKeys { "baseline" in it }.values.map { BaselineFile.parse(it.decodeToString()) }
    /** A backup as builds before this one wrote it. */
    private fun older(l: Ledger): ByteArray { val out = BytesOut(); ZipSink(out).use { z -> l.export(object : RepoSink { override fun write(path: String, bytes: ByteArray) = z.write(path, if (path == EbbflowState.PATH) bytes.decodeToString().replace("\"apart\"", "\"was\"").encodeToByteArray() else bytes) }, locked = true) }; return out.bytes() }

    @Test fun normalsThatEarlierBuildsKeptOfTwoTogetherGo() {
        val l = ledger(); l.change { it.copy(open = setOf("mood")) }; l.add((0..40).flatMap { listOf(felt("energy.felt", it, 9, 4.0), felt("mood", it, 15, 1.0)) } + (0..40).map(::steps)); l.settleChanged(); l.analyse()
        fun kept(x: Ledger) = x.store.baselines().any { b -> b.signal("energy.felt") != null }
        assertTrue(kept(l)); val good = zip(l, locked = true)
        // Joined and split at once: normals that were never of both stay.
        l.change { it.copy(merged = mapOf("mood" to "energy.felt")) }; l.change { it.copy(merged = emptyMap()) }; assertTrue(kept(l))
        // As an earlier build left it: the first look takes them out.
        l.mine = l.mine.copy(merged = mapOf("mood" to "energy.felt")); val old = older(l); l.store.putText("normals.apart", null); l.analyse(); assertFalse(kept(l)); assertTrue(l.store.baselines().any { it.signal("steps") != null })
        val back = ledger(); back.restore(BytesIn(old)); assertFalse(kept(back)); assertTrue(back.store.baselines().any { it.signal("steps") != null })
        val whole = ledger(); whole.restore(BytesIn(good)); assertTrue(kept(whole))
    }

    @Test fun signalsJoinedOneAfterTheOtherHideWhatIsOffToo() {
        val calm = Habit("c", "habit.calm", "Calm", HabitHow.SCALE, since = "2026-11-01", ended = "2026-12-22")
        val l = ledger(); l.change { it.copy(open = setOf("mood"), habits = listOf(calm), merged = mapOf("mood" to "energy.felt", "energy.felt" to "habit.calm")) }
        l.add((0..60).map { felt("mood", it, 15, 1.0) } + (0..20).map { felt("habit.calm", it, 9, 5.0) } + (0..40).map(::steps)); l.settleChanged()
        assertEquals(setOf("energy.felt", "habit.calm"), l.mine.mixed); assertEquals(61, l.analyse().days.days("habit.calm").size); assertTrue(l.store.baselines().none { it.signal("habit.calm") != null })
        l.change { it.copy(open = emptySet()) }; assertEquals(21, l.analyse().days.days("habit.calm").size); val f = Files(); l.export(f); assertEquals(setOf(5.0), f.normals().mapNotNull { it.signal("habit.calm")?.center }.toSet())
        // Joined through one that is off, the rest still finds each other, and all of it is there when it is on again.
        val m = Mine(merged = mapOf("energy.felt" to "mood", "habit.calm" to "energy.felt")); assertEquals(mapOf("habit.calm" to "energy.felt"), m.joins)
        assertEquals(mapOf("habit.calm" to "mood", "energy.felt" to "mood"), m.copy(open = setOf("mood")).joins); assertEquals(1, Mine(merged = mapOf("a" to "b", "b" to "a")).joins.size)
    }

    @Test fun theNormalsOfAStoppedSourceAreInNoOpenFile() {
        val l = ledger(); val water = Habit("w", "water.ml", "Water", HabitHow.AMOUNT, step = 250.0, since = "2026-11-01")
        fun drunk(d: Int) = Observation.of("water.ml", today.minusDays(d).atMs(10, 0, zone), 7777.0, "ml", Resolution.SESSION, hc, zone.id, app = "a")
        fun other(d: Int) = Observation.of("steps", today.minusDays(d).atMs(18, 0, zone), 2000.0, "count", Resolution.SAMPLE, "app:t", zone.id, untilMs = today.minusDays(d).atMs(19, 0, zone), app = "t", device = "Phone", deviceKind = DeviceKind.PHONE)
        l.change { it.copy(habits = listOf(water)) }; l.add((0..40).flatMap { listOf(steps(it), other(it), drunk(it)) }); (0..40).forEach { l.log(water, today.minusDays(it), 250.0) }; l.settleChanged(); l.analyse()
        assertEquals(8027.0, l.store.baselines().first().signal("water.ml")!!.center); l.withdraw(listOf(hc)); l.settleChanged()
        val f = Files(); l.export(f); assertFalse("8027" in f.text() || "7777" in f.text()); assertFalse("Watch" in f.normals().joinToString { it.toJson() } || "watch" in f.normals().joinToString { it.toJson() })
        assertEquals(setOf(250.0), f.normals().mapNotNull { it.signal("water.ml")?.center }.toSet()); assertEquals(setOf(2000.0), f.normals().mapNotNull { it.signal("steps")?.center }.toSet())
        l.resume(listOf(hc)); assertEquals(8027.0, l.store.baselines().last().signal("water.ml")!!.center, "hidden, not lost")
    }

    @Test fun aNormalFromBeforeSomethingWasHiddenStaysHere() {
        // Two months of normals, one a week or so, each made on its day.
        var day = 60; val clock = { Instant.fromEpochMilliseconds(today.minusDays(day).atMs(19, 0, zone)) }; val l = Ledger(MemoryStore(), "t", { zone }, clock)
        l.change { it.copy(open = setOf("mood")) }
        fun live(until: Int) { while (day > until) { day--; l.add(listOfNotNull(steps(day), felt("mood", day, 15, 1.0 + day % 3), felt("mindful.minutes", day, 7, 10.0).takeIf { day !in 22..39 }, Observation.of("practice.minutes", today.minusDays(day).atMs(8, 0, zone), 777.0, "min", Resolution.SESSION, "app:b", zone.id).takeIf { day >= 16 })); l.settleChanged(); l.analyse() } }
        fun out(): List<BaselineFile> { val f = Files(); l.export(f); return f.normals() }
        live(40); val before = out(); assertTrue(before.size >= 3 && before.any { it.signal("mood") != null })
        // Joined for a while and split again, then the other's source is stopped: nothing of it is left under this one's name.
        l.change { it.copy(merged = mapOf("practice.minutes" to "mindful.minutes")) }; live(22); l.change { it.copy(merged = emptyMap()) }; live(16); assertTrue(out().any { it.signal("mindful.minutes")!!.center > 100 })
        l.withdraw(listOf("app:b")); assertEquals(1, out().size); live(5); assertTrue(out().size >= 2 && out().all { it.signal("mindful.minutes")!!.center == 10.0 && it.signal("practice.minutes") == null })
        l.resume(listOf("app:b")); assertTrue(out().size > 6, "read again: they are all back")
        // Off: no id is left that was made with it, and none that names one.
        val ids = l.store.baselines().filter { it.signal("mood") != null }.map { it.id }; l.change { it.copy(open = emptySet()) }; val f = Files(); l.export(f); assertTrue(ids.none { it in f.text() }); assertEquals(1, f.normals().size)
        val back = ledger(); back.restore(BytesIn(zip(l, locked = true))); val g = Files(); back.export(g); assertTrue(g.normals().size <= 1); assertTrue(back.store.baselines().size > 6)
        l.dropKept("mood"); assertTrue(l.store.baselines().none { n -> n.id in ids || n.supersedes in ids || n.signal("mood") != null }); assertTrue(l.store.baselines().size > 6); assertEquals(1, out().size)
    }

    @Test fun whatIsOffSaysNothingAboutOtherDays() {
        val rare = Habit("r", "habit.r", "Reading", HabitHow.DONE, since = "2026-09-20")
        fun days(withMood: Boolean): Set<LocalDate> { val l = ledger(); l.change { it.copy(open = setOf("mood"), habits = listOf(rare, mood.copy(since = "2026-09-20")), latitude = 17) }
            l.add((0..4).map { felt("habit.r", it * 20, 9, 1.0) } + if (withMood) (0..100).map { felt("mood", it, 15, 1.0) } else emptyList()); l.settleChanged(); l.change { it.copy(open = emptySet()) }; val t = l.analyse().days; return t.days("habit.r").keys + t.days(Signals.DAY_LENGTH.key).keys }
        assertEquals(days(false), days(true))
    }

    @Test fun aDeviceKeepsTheNameItWasGiven() {
        val l = ledger(); l.add((1..10).map(::steps)); l.settleChanged(); val id = l.store.bodySeen(0, Long.MAX_VALUE).first().ref.deviceId
        l.change { it.copy(names = mapOf(id to "Left wrist", "device:gone" to "Old one", "mood" to "Spirits")) }
        val f = Files(); l.export(f); val state = f.all.getValue("local/ebbflow/state.json").decodeToString()
        assertTrue("Left wrist" in state); assertFalse("Old one" in state || "Spirits" in state)
    }

    @Test fun howFarADayWasReadNeverGoesBackNorAhead() {
        fun at(h: Int) = today.atMs(h, 0, zone)
        fun soFar(vararg marks: Long): Int { val l = ledger(); l.add((0..20).flatMap { d -> (8..17).map { h -> Observation.of("phone.unlocks", today.minusDays(d).atMs(h, 0, zone), 1.0, "count", Resolution.SAMPLE, "import:usage", zone.id) } }); l.settleChanged(); marks.forEach { l.readUntil("import:usage", it) }; return l.analyse().hourOf["phone.unlocks"]!! }
        assertEquals(15, soFar(at(15))); assertEquals(15, soFar(at(15), at(9)), "an older word changes nothing"); assertEquals(19, soFar(at(15), at(23) + 9 * 3_600_000L), "a clock that was ahead read up to now")
    }
}
