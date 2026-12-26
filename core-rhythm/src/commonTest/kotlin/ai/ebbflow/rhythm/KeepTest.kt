package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What must not be lost, and what must not be told. */
class KeepTest {
    private val zone = TimeZone.UTC; private val today = LocalDate(2026, 12, 23); private val hc = "import:healthconnect"; private val phone = "import:usage"
    private fun ledger(day: LocalDate = today, hour: Int = 19) = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(day.atMs(hour, 0, zone)) })
    private fun steps(d: Int, v: Double = 5000.0, hour: Int = 9) = Observation.of("steps", today.minusDays(d).atMs(hour, 0, zone), v, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(d).atMs(hour + 1, 0, zone), app = "a", device = "Pixel Watch", deviceKind = DeviceKind.WATCH)
    private fun app(d: Int) = Observation.of("app.minutes:com.secret", today.minusDays(d).atMs(9, 0, zone), 20.0, "min", Resolution.SAMPLE, phone, zone.id)
    private class Files : RepoSink { val all = LinkedHashMap<String, String>(); override fun write(path: String, bytes: ByteArray) { all[path] = bytes.decodeToString() } }
    private fun zip(l: Ledger, locked: Boolean = true) = BytesOut().also { out -> ZipSink(out).use { l.export(it, locked = locked) } }.bytes()
    private fun from(d: Int) = today.minusDays(d).startMs(zone); private val end = today.plusDays(1).startMs(zone)

    @Test fun aNewPhonesEmptySourceTakesNothingFromARestoredRecord() {
        val old = ledger(); old.follow(hc, from(60), end, (0..60).map(::steps)); val file = zip(old)
        val new = ledger(); new.restore(BytesIn(file)); assertEquals(61, new.analyse().days.days("steps").size)
        new.follow(hc, from(29), end, emptyList()); new.settleChanged(); assertEquals(61, new.analyse().days.days("steps").size, "the new phone's source never had them")
        // What this phone reads from now on is followed as ever.
        val later = Observation.of("steps", today.atMs(17, 0, zone), 300.0, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.atMs(18, 0, zone), app = "a", device = "Pixel Watch", deviceKind = DeviceKind.WATCH)
        new.follow(hc, from(1), end, listOf(later)); new.settleChanged(); assertEquals(5300.0, new.analyse().days.days("steps")[today]); new.follow(hc, from(1), end, emptyList()); new.settleChanged(); assertEquals(5000.0, new.analyse().days.days("steps")[today])
    }

    @Test fun restoringAgainBringsBackWhatASourceTook() {
        val l = ledger(); l.follow(hc, from(30), end, (0..20).map(::steps)); val file = zip(l); l.follow(hc, from(30), end, emptyList()); l.settleChanged(); assertTrue(l.analyse().days.days("steps").isEmpty())
        l.restore(BytesIn(file)); assertEquals(21, l.analyse().days.days("steps").size)
    }

    @Test fun anOpenExportSaysNothingOfAStoppedSource() {
        val l = ledger(); l.add((1..40).map(::steps)); l.add((1..40).map(::app), mapOf("app.minutes:com.secret" to "Secret")); l.cover(phone, today.minusDays(40), today.minusDays(1)); l.settleChanged(); l.select("app.minutes:com.secret", true)
        l.rules = SourceRules(main = "device:pixel-watch"); l.change { it.copy(names = mapOf("app.minutes:com.secret" to "My secret"), words = listOf(LinkWord("app.minutes:com.secret", "steps", LinkWord.Say.NO)), habits = listOf(Habit("r", "habit.r", "Read", HabitHow.DONE, since = "2026-12-01"))) }
        l.log(l.mine.habits[0], today); l.analyse(); l.withdraw(listOf(phone, hc))
        val open = Files(); l.export(open, setOf("health", "usage")); val all = open.all.entries.joinToString("\n") { it.key + "\n" + it.value }
        for (word in listOf("secret", "Secret", "com.secret", "steps", "pixel-watch", phone, hc, "5000")) assertFalse(all.contains(word), "$word in ${open.all.filter { word in it.key || word in it.value }.keys}")
        assertTrue(all.contains("Read"), "what the person made is there")
        val locked = Files(); l.export(locked, locked = true); assertTrue(locked.all.values.any { it.contains("com.secret") })
    }

    @Test fun anUnfinishedDayChangesNothing() {
        fun at(hour: Int) = ledger(today, hour).apply { add((1..60).flatMap { d -> listOf(steps(d, 4000.0 + d % 7 * 30), steps(d, 4000.0 + d % 5 * 40, 17)) } + steps(0, 900.0, 7)); settleChanged() }.analyse().snapshot!!.changes.filter { it.key == "steps" }
        assertEquals(at(22), at(8))
    }

    @Test fun aHabitThatEndedIsOverAndCanBeginAgain() {
        val water = Habit("h-water", "habit.read", "Read", HabitHow.DONE, since = "2026-11-01"); val l = ledger(); l.change { it.adding(water) }
        for (d in listOf(40, 38, 36)) l.log(water, today.minusDays(d)); l.change { m -> m.copy(habits = m.habits.map { it.copy(ended = "2026-11-25") }) }
        assertEquals(LocalDate(2026, 11, 24), l.analyse().days.days("habit.read").keys.max(), "no zeros after its last day")
        l.change { it.adding(water.copy(since = "2026-12-20")) }; assertEquals(1, l.mine.habits.size); assertTrue(l.mine.habits[0].active); assertEquals("2026-12-20", l.mine.habits[0].since); assertEquals(3, l.analyse().days.days("habit.read").count { it.value > 0 })
    }

    @Test fun aDayWithoutADrinkCountsWhileItIsKept() {
        val l = ledger(); val h = Habit("h-alcohol", "alcohol.drinks", "Alcohol", HabitHow.AMOUNT, since = today.minusDays(28).toString()); l.change { it.adding(h).copy(open = setOf("alcohol.drinks")) }
        (1..27).filter { it % 7 in setOf(0, 2, 4, 5) }.forEach { l.log(h, today.minusDays(it), 3.0) }
        val days = l.table().days("alcohol.drinks"); assertEquals(25, days.size, "from the first drink written down to the last"); assertEquals(0.0, days[today.minusDays(3)])
        val other = Habit("own-read", "habit.read", "Read", HabitHow.DONE, since = today.minusDays(28).toString()); l.change { it.adding(other) }; l.log(other, today)
        l.table().days("alcohol.drinks").let { assertEquals(0.0, it[today.minusDays(1)], "they were there, and wrote no drink"); assertNull(it[today], "today is not over") }
        // From another app only, a day without says nothing.
        val o = ledger(); o.add((1..27 step 3).map { Observation.of("caffeine.mg", today.minusDays(it).atMs(9, 0, zone), 80.0, "mg", Resolution.SESSION, hc, zone.id) }); o.cover(hc, today.minusDays(27), today.minusDays(1)); assertEquals(9, o.table().days("caffeine.mg").size)
    }

    @Test fun aNewWatchIsNotANewYou() {
        val r = kotlin.random.Random(5); fun heart(back: Int, dev: String, plus: Double) = (7..21).map { h -> Observation.of("hr", today.minusDays(back).atMs(h, 0, zone), 70.0 + h % 5 + r.nextDouble() * 4 + plus, "bpm", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(h, 10, zone), device = dev, app = "a", deviceKind = DeviceKind.WATCH) }
        fun life(together: Int) = ledger(hour = 22).apply { add((13..90).flatMap { heart(it, "Old", 0.0) } + (0..12).flatMap { heart(it, "New", 6.0) } + (13 - together..12).flatMap { heart(it, "Old", 0.0) }); settleChanged() }.analyse()
        for (n in listOf(0, 6)) life(n).let { a -> for (d in listOf(today, today.minusDays(1))) assertFalse(a.views.today(d).headline.contains("eart rate"), "$n days together: ${a.views.today(d).headline}") }
        // A phone, then a watch beside it that counts half as much again: mornings are next to mornings as the watch would have told them.
        fun walk(back: Int, dev: String, kind: DeviceKind, by: Double) = (8..20).map { h -> Observation.of("steps", today.minusDays(back).atMs(h, 0, zone), (400 + (back * 7 + h) % 60) * by, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(h + 1, 0, zone), device = dev, app = "a", deviceKind = kind) }
        val a = ledger(hour = 14).apply { add((0..60).flatMap { walk(it, "P", DeviceKind.PHONE, 1.0).filter { o -> it > 0 || o.atMs < today.atMs(14, 0, zone) } } + (0..12).flatMap { walk(it, "W", DeviceKind.WATCH, 1.5).filter { o -> it > 0 || o.atMs < today.atMs(14, 0, zone) } }); settleChanged() }.analyse()
        assertEquals(1.5, a.days.shifts["steps"]!!.single().offset!!, 0.05); assertFalse(a.views.today().headline.contains("steps"), a.views.today().headline)
    }

    @Test fun aPauseInWritingIsNotAStop() {
        val l = ledger(); val h = Habit("h-caffeine", "caffeine.mg", "Coffee", HabitHow.AMOUNT, since = today.minusDays(56).toString()); l.change { it.adding(h) }
        for (d in 22..56) l.log(h, today.minusDays(d), 160.0); l.log(h, today, 160.0)
        val a = l.analyse(); assertTrue(a.days.days("caffeine.mg").none { it.value == 0.0 }); assertTrue(a.views.changes(listOf("caffeine.mg")).isEmpty())
    }

    @Test fun aWatchInADrawerIsNoEndOfWorkouts() {
        fun of(key: String, back: Int, hour: Int, v: Double, unit: String, min: Int, dev: String, kind: DeviceKind) = Observation.of(key, today.minusDays(back).atMs(hour, 0, zone), v, unit, if (key == "steps") Resolution.SAMPLE else Resolution.SESSION, hc, zone.id, untilMs = today.minusDays(back).atMs(hour, 0, zone) + min * 60_000L, device = dev, app = "a", deviceKind = kind)
        val l = ledger(hour = 22); l.add((0..70).flatMap { d -> listOf(of("steps", d, 10, 3000.0, "count", 40, "P", DeviceKind.PHONE)) } + (22..70).flatMap { d -> listOf(of("steps", d, 9, 2000.0, "count", 30, "W", DeviceKind.WATCH)) + if (d % 7 in 0..3) listOf(of("exercise.minutes", d, 18, 45.0, "min", 45, "W", DeviceKind.WATCH)) else emptyList() }); l.settleChanged()
        val a = l.analyse(); val days = a.days.days("exercise.minutes"); assertEquals(0.0, days[today.minusDays(25)] ?: days[today.minusDays(26)] ?: days[today.minusDays(27)]); assertTrue(days.lastKey() < today.minusDays(21), "${days.lastKey()}")
        assertTrue(a.views.changes(listOf("exercise.minutes")).isEmpty()); assertFalse(a.views.today(today.minusDays(2)).headline.contains("workout"))
    }

    @Test fun aNewWatchSaysNothingOfABodyInItsFirstDays() {
        val r = kotlin.random.Random(4); fun of(key: String, back: Int, v: Double, unit: String, dev: String) = Observation.of(key, today.minusDays(back).atMs(3, 0, zone), v + r.nextDouble(), unit, Resolution.SESSION, hc, zone.id, untilMs = today.minusDays(back).atMs(3, 30, zone), device = dev, app = "a", deviceKind = DeviceKind.WATCH)
        for (new in listOf(2, 9)) { val l = ledger(); l.add((0..80).flatMap { d -> val on = d > new; listOf(of("spo2", d, if (on) 96.5 else 94.5, "%", if (on) "Old" else "New"), of("breath.rate", d, if (on) 14.0 else 15.6, "per min", if (on) "Old" else "New"), of("hr.resting", d, if (on) 58.0 else 62.0, "bpm", if (on) "Old" else "New")) }); l.settleChanged()
            val v = l.analyse().views; assertFalse(v.today().headline.contains("sual ") && v.today().rows.any { it.place != Place.USUAL && it.place != Place.UNKNOWN }, v.today().headline); assertTrue(v.changes(listOf("spo2", "breath.rate", "hr.resting")).isEmpty()) }
    }

    @Test fun aFewStepsBeforeEightAreNotMany() {
        fun walk(back: Int, hour: Int, n: Double) = Observation.of("steps", today.minusDays(back).atMs(hour, 5, zone), n, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(hour, 9, zone))
        val l = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(6, 50, zone)) }); l.add((1..60).flatMap { d -> listOf(walk(d, 9, 3000.0 + d % 7 * 50), walk(d, 18, 3000.0)) } + walk(0, 6, 19.0)); l.settleChanged()
        assertFalse(l.analyse().views.today().headline.contains("Many"), l.analyse().views.today().headline)
    }

    @Test fun aFirstWatchCountsWhatThePhoneLeftOnTheDeskMissed() {
        fun of(back: Int, hour: Int, dev: String, kind: DeviceKind) = Observation.of("steps", today.minusDays(back).atMs(hour, 0, zone), 500.0 + (back * 13 + hour) % 40, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(hour + 1, 0, zone), device = dev, app = "a", deviceKind = kind)
        val l = ledger(hour = 22); l.add((0..70).flatMap { d -> listOf(9, 10, 17, 18, 19).map { of(d, it, "P", DeviceKind.PHONE) } } + (0..14).flatMap { d -> (9..19).map { of(d, it, "W", DeviceKind.WATCH) } }); l.settleChanged()
        val a = l.analyse(); assertEquals(11 / 5.0, a.days.shifts["steps"]!!.single().offset!!, 0.1); assertTrue(a.views.changes(listOf("steps")).isEmpty()); assertFalse(a.views.today().headline.contains("steps"), a.views.today().headline)
    }

    @Test fun aSilentWeekIsNoWeekWithout() {
        val l = ledger(); val h = Habit("h-caffeine", "caffeine.mg", "Coffee", HabitHow.AMOUNT, since = today.minusDays(56).toString()); l.change { it.adding(h) }
        for (d in 1..56) if (d !in 10..16) l.log(h, today.minusDays(d), 160.0)
        val a = l.analyse(); assertTrue(a.days.days("caffeine.mg").none { it.value == 0.0 }); assertTrue(a.views.changes(listOf("caffeine.mg")).isEmpty())
        // Someone who only writes on Sundays was there all the same.
        val s = ledger(); val b = Habit("h-read", "reading.minutes", "Reading", HabitHow.AMOUNT, since = today.minusDays(57).toString()); s.change { it.adding(b) }; for (d in 1..57 step 7) s.log(b, today.minusDays(d), 30.0)
        assertTrue(s.analyse().days.days("reading.minutes").count { it.value == 0.0 } > 40)
    }

    @Test fun aNightThatIsNotOverIsNotShort() {
        fun night(back: Int, from: Double, to: Double) = listOf(Observation.of(Nights.SESSION, today.minusDays(back).atMs(0, 0, zone) + (from * 3_600_000).toLong(), (to - from) * 60, "min", Resolution.SESSION, hc, zone.id, untilMs = today.minusDays(back).atMs(0, 0, zone) + (to * 3_600_000).toLong(), device = "W", app = "a", deviceKind = DeviceKind.WATCH))
        fun at(h: Int, m: Int, last: List<Observation>) = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(h, m, zone)) }).apply { add((1..40).flatMap { night(it, -1.0 + it % 4 * 0.1, 7.0 - it % 3 * 0.1) } + last); settleChanged() }.analyse().views.today()
        assertFalse(at(2, 30, night(0, -1.0, 2.0)).headline.contains("night", true) || at(2, 30, night(0, -1.0, 2.0)).headline.contains("sleep", true))
        at(9, 0, night(0, -1.0, 4.0)).let { v -> assertTrue(v.rows.single { it.key == "sleep.minutes" }.place in setOf(Place.LOW, Place.LOWEST), "by nine it is over: ${v.headline}") }; at(7, 5, night(0, -1.0, 5.0)).let { v -> assertTrue(v.rows.single { it.key == "sleep.minutes" }.place in setOf(Place.LOW, Place.LOWEST), "and once they are up: ${v.headline}") }
    }

    @Test fun aWatchLeftAtHomeIsNoLazyDay() {
        val r = kotlin.random.Random(3); fun of(back: Int, dev: String, kind: DeviceKind, by: Double) = (9..19).map { h -> Observation.of("steps", today.minusDays(back).atMs(h, 0, zone), (600 + (back * 31 + h * 7) % 50) * by, "count", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(h + 1, 0, zone), device = dev, app = "a", deviceKind = kind) }
        val worn = (0..80).associateWith { it > 2 && r.nextDouble() < 0.65 }
        val l = ledger(hour = 22); l.add((0..80).flatMap { d -> of(d, "P", DeviceKind.PHONE, 0.65) + if (worn.getValue(d)) of(d, "W", DeviceKind.WATCH, 1.0) else emptyList() }); l.settleChanged()
        val v = l.analyse().views; for (d in 0..10) assertFalse(v.today(today.minusDays(d)).headline.contains("steps"), "$d ${worn[d]} ${v.today(today.minusDays(d)).headline}")
        assertTrue(v.changes(listOf("steps")).isEmpty())
    }

    @Test fun aRunAloneIsNoRacingHeart() {
        fun beat(back: Int, h: Int, v: Double) = Observation.of("hr", today.minusDays(back).atMs(h, 0, zone), v, "bpm", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(h, 40, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH)
        val l = ledger(hour = 21); l.add((1..60).flatMap { d -> (7..21).map { beat(d, it, 68.0 + (d + it) % 5 + if (it == 18) 60 else 0) } } + beat(0, 18, 140.0)); l.settleChanged()
        assertFalse(l.analyse().views.today().headline.contains("eart rate"), l.analyse().views.today().headline)
    }

    @Test fun anOrdinaryWorkoutIsNotBig() {
        fun work(back: Int, min: Double) = Observation.of("exercise.minutes", today.minusDays(back).atMs(18, 0, zone), min, "min", Resolution.SESSION, hc, zone.id, untilMs = today.minusDays(back).atMs(18, 0, zone) + (min * 60_000).toLong(), device = "Pixel Watch", app = "a", deviceKind = DeviceKind.WATCH)
        fun said(min: Double): String { val l = ledger(hour = 22); l.add((0..80).map { steps(it, 5000.0 + it % 9 * 30) } + (1..80).filter { it % 5 == 1 }.map { work(it, 30.0 + it % 3) } + work(0, min)); l.settleChanged(); return l.analyse().views.today().headline }
        assertFalse(said(30.0).contains("workout")); assertTrue(said(90.0).contains("Big workout"), said(90.0))
    }

    @Test fun aWatchChargedAtNightIsNoFasterHeart() {
        val r = kotlin.random.Random(6)
        fun heart(back: Int, hours: Iterable<Int>) = hours.map { h -> Observation.of("hr", today.minusDays(back).atMs(h, 0, zone), (if (h < 7 || h == 23) 56.0 else 72.0) + r.nextDouble() * 6 + back % 4, "bpm", Resolution.SAMPLE, hc, zone.id, untilMs = today.minusDays(back).atMs(h, 30, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH) }
        for ((was, now) in listOf((0..23) to (7..22), (7..22) to (0..23), (0..23) to (0..6))) {
            val l = ledger(); l.add((41..110).flatMap { heart(it, was) } + (1..40).flatMap { heart(it, now) }); l.settleChanged(); val a = l.analyse()
            assertTrue(a.views.changes(listOf("hr")).isEmpty(), "$was to $now: ${a.views.changes(listOf("hr"))}")
            assertEquals(a.resolved["hr"]!!.getValue(today.minusDays(1)).value, a.views.row("hr", today.minusDays(1), Like(Like.By.ALL)).value, "the number is what was told")
        }
    }

    @Test fun aDayWithoutAWordIsForgottenAndNotWithout() {
        val l = ledger(); val c = Habit("h-caffeine", "caffeine.mg", "Coffee", HabitHow.AMOUNT, since = today.minusDays(60).toString()); val e = Habit("h-energy", "energy.felt", "Energy", HabitHow.SCALE, since = today.minusDays(60).toString()); l.change { it.adding(c).adding(e) }
        for (d in 1..60) if (d % 5 != 0) { l.log(e, today.minusDays(d), 3.0); if (d % 7 != 1) l.log(c, today.minusDays(d), 160.0) }
        val days = l.table().days("caffeine.mg"); assertNull(days[today.minusDays(5)], "nothing was written"); assertEquals(0.0, days[today.minusDays(8)], "they were there and had none")
    }

    @Test fun forgettingToWriteIsNoLink() {
        val r = kotlin.random.Random(9); val l = ledger(); val hs = listOf("habit.stretch" to "Stretch", "habit.floss" to "Floss").map { (k, n) -> Habit("own-$n", k, n, HabitHow.DONE, since = today.minusDays(84).toString()) }; hs.forEach { h -> l.change { it.adding(h) } }
        for (d in 1..84) if (r.nextDouble() < 0.7) hs.forEach { if (r.nextDouble() < 0.8) l.log(it, today.minusDays(d)) }
        assertTrue(l.analyse().links.none { setOf(it.a, it.b) == hs.map { h -> h.key }.toSet() })
    }

    @Test fun oneMainDeviceForEachKind() {
        val rules = SourceRules().leading("w1", listOf("w1", "w2")).leading("p2", listOf("p1", "p2")); assertTrue(rules.isMain("w1") && rules.isMain("p2"))
        rules.leading("w2", listOf("w1", "w2")).let { assertTrue(it.isMain("w2") && it.isMain("p2")); assertFalse(it.isMain("w1")) }
    }

    @Test fun darkThemeIsNotCountedTwice() {
        val l = ledger(); val d = today.minusDays(3)
        fun dark(hour: Int, src: String) = Observation.of("phone.dark.minutes", d.atMs(hour, 0, zone), 60.0, "min", Resolution.SESSION, src, zone.id, untilMs = d.atMs(hour + 1, 0, zone))
        l.add((8..19).map { dark(it, "looks") }); l.add((12..19).map { dark(it, "log") }); l.giveWay("looks", "phone.dark.minutes", d.atMs(12, 0, zone))
        assertEquals(12 * 60.0, l.table().days("phone.dark.minutes")[d])
    }

    @Test fun aRestoredHabitKeepsTheDaysItWasNotDone() {
        val here = Habit("own-read", "habit.read", "Read", HabitHow.DONE, since = "2026-12-20"); val old = here.copy(id = "h-read", since = "2026-10-20", earlier = listOf("2026-08-01/2026-08-09"))
        val both = Mine(habits = listOf(here)).with(Mine(habits = listOf(old)), today = LocalDate(2026, 12, 20)); val h = both.habits.single()
        assertEquals("own-read", h.id); assertEquals("2026-12-20", h.since); assertEquals(listOf("2026-08-01/2026-08-09", "2026-10-20/2026-12-20"), h.earlier)
        assertTrue(h.keptOn(LocalDate(2026, 11, 3))); assertFalse(h.keptOn(LocalDate(2026, 9, 3))); assertEquals(both, both.with(Mine(habits = listOf(old)), LocalDate(2026, 12, 20)), "twice changes nothing"); assertEquals(both, both.with(both, LocalDate(2026, 12, 20)))
    }

    @Test fun aDayWhoseLogBreaksOffTakesItsTotal() {
        val l = ledger(); val d = today.minusDays(12)
        fun use(day: LocalDate, hour: Int, min: Double, src: String) = Observation.of("phone.screen.minutes", day.atMs(hour, 0, zone), min, "min", if (src == "u.day") Resolution.DAY else Resolution.SESSION, src, zone.id)
        l.add(listOf(use(d, 9, 40.0, "u"), use(d, 12, 180.0, "u.day"), use(d.minusDays(1), 9, 55.0, "u")))
        l.preferTotal("u.day", "u", d); l.preferTotal("u.day", "u", d.minusDays(1)); l.preferHours("u.day", "u")
        val days = l.table().days("phone.screen.minutes"); assertEquals(180.0, days[d]); assertEquals(55.0, days[d.minusDays(1)], "no total, so the hours stay")
    }

    @Test fun aScaleHoldsOneAnswerADay() {
        val l = ledger(); l.change { it.copy(open = setOf("mood")) }; val h = Habit("m", "mood", "Mood", HabitHow.SCALE, since = "2026-12-01")
        l.log(h, today, 5.0); val was = l.logged(h, today); val o = l.log(h.copy(at = 21 * 60), today, 1.0); assertEquals(1.0, l.table().days("mood")[today])
        l.store.withdraw(listOf(o.id), 1, Reconcile.BY_PERSON); l.unretract(was); assertEquals(5.0, l.table().days("mood")[today], "and undo brings the first one back")
    }

    @Test fun keptMeansKeptToThePlan() {
        val t = SelfTest("t", "Walk", null, "steps", 1, "2026-12-01", "1001", did = mapOf(0 to true, 1 to false, 2 to true, 3 to false)); val r = SelfTests.result(t.copy(plan = "1001" + "10".repeat(20)), DayTable(emptyMap()), today); assertEquals(2, r.kept); assertEquals(4, r.answered)
    }

    @Test fun aTestOnSomethingOffIsNotShown() {
        val l = ledger(); val t = SelfTest("t", "Quiet", null, "mood", 0, "2026-12-20", "10".repeat(14), remind = 540); l.change { it.copy(open = setOf("mood"), tests = listOf(t)) }; assertEquals(1, l.analyse().testViews.size)
        l.change { it.copy(open = emptySet()) }; assertTrue(l.analyse().testViews.isEmpty()); assertTrue(Nudges.ahead(l.mine, today.atMs(8, 0, zone), zone).isEmpty())
    }

    @Test fun damagedChoicesAreSaidAndNothingIsHalfRestored() {
        val l = ledger(); l.add((1..5).map(::steps)); val out = BytesOut(); ZipSink(out).use { z -> l.export(object : RepoSink { override fun write(path: String, bytes: ByteArray) = z.write(path, if (path == EbbflowState.PATH) "{\"mine\": 3}".encodeToByteArray() else bytes) }, locked = true) }
        val fresh = ledger(); assertFailsWith<NotARecord> { fresh.restore(BytesIn(out.bytes())) }; assertEquals(null, fresh.store.span())
    }

    @Test fun aSwitchMovesOnlyItself() {
        val l = ledger(); l.add((1..20).map(::steps)); l.add((1..20).map(::app)); l.select("steps", false); l.select("steps", true); l.withdraw(listOf(hc))
        val water = (1..20).map { Observation.of("water.ml", today.minusDays(it).atMs(9, 0, zone), 200.0, "ml", Resolution.SAMPLE, "import:x", zone.id) }; l.add(water); assertTrue("water.ml" in l.analyse().selected, "a signal that arrives later is followed")
        l.select("app.minutes:com.secret", true); l.select("water.ml", false); l.resume(listOf(hc)); assertEquals(setOf("app.minutes:com.secret", "steps"), l.analyse().selected)
        val moved = ledger(); moved.restore(BytesIn(zip(l))); assertEquals(l.analyse().selected, moved.analyse().selected)
        val old = ledger(); old.add((1..20).map(::steps)); old.add(water); old.settleChanged(); old.chosen = setOf("steps"); assertEquals(setOf("steps"), old.analyse().selected); old.select("steps", false); assertTrue(old.analyse().selected.isEmpty(), "an older choice is kept as it was")
    }

    @Test fun noAppMayReadAfterARestoreUntilAskedAgain() { val l = ledger(); l.change { it.copy(readers = setOf("x")) }; val f = ledger(); f.restore(BytesIn(zip(l))); assertTrue(f.mine.readers.isEmpty()) }

    @Test fun everyIdeaThatIsOfferedCanBeSeenAndANightComesTheDayAfter() {
        assertEquals(1, SelfTests.lag("sleep.minutes")); assertEquals(1, SelfTests.lag("hr.resting")); assertEquals(1, SelfTests.lag("hrv.rmssd")); assertEquals(0, SelfTests.lag("mood")); assertEquals(0, SelfTests.lag("steps"))
        val l = ledger(); l.add((0..40).map(::steps)); l.settleChanged()
        val ideas = SelfTests.ideas(l.analyse()); assertTrue(ideas.isNotEmpty()); assertTrue(ideas.none { it.from == "alcohol.drinks" })
        ideas.forEachIndexed { i, x -> l.change { m -> m.copy(tests = m.tests + SelfTest("t$i", x.change, x.from, x.results[0], SelfTests.lag(x.results[0]), today.plusDays(1).toString(), SelfTests.plan(28))) } }
        assertEquals(ideas.size, l.analyse().testViews.size)
    }

    @Test fun twoRemindersAtOneTimeBothCome() {
        val m = Mine(habits = listOf("a", "b").map { Habit(it, "own.$it", it, HabitHow.DONE, remind = true, at = 20 * 60, since = today.toString()) })
        val eight = today.atMs(20, 0, zone); val late = eight + 7 * 60_000
        assertEquals(listOf("a", "b"), Nudges.due(m, eight, late, zone) { _, _ -> false }.map { it.id }.sorted())
        assertEquals(listOf("b"), Nudges.due(m, eight, late, zone) { h, _ -> h.id == "a" }.map { it.id })
        assertTrue(Nudges.ahead(m, late, zone).all { it.atMs > late })
    }

    @Test fun aWalkThatWasFoundIsNotAnyStepOfTheDay() {
        fun walk(back: Int, hour: Int, n: Double) = Observation.of("steps", today.minusDays(back).atMs(hour, 10, zone), n, "count", Resolution.SAMPLE, hc, zone.id)
        val l = ledger(); l.add((1..20).map { walk(it, 12, 300.0) } + (11..20).map { walk(it, 7, 3000.0) }); l.settleChanged()
        val h = Habit("found-x", "steps", "Walk", HabitHow.AUTOMATIC, at = 7 * 60 + 30, found = true, since = today.minusDays(20).toString()); l.change { it.copy(habits = listOf(h)) }
        val a = l.analyse(); assertEquals(true, Habits.happened(h, a, today.minusDays(12))); assertEquals(false, Habits.happened(h, a, today.minusDays(3)))
        assertEquals(0, l.habits(a).rows.single().weeks.last())
    }

    @Test fun aSwitchTouchedHereWinsAndTheRestComesFromTheFile() {
        val old = ledger(); old.add((1..20).map(::steps)); val water = (1..20).map { Observation.of("water.ml", today.minusDays(it).atMs(9, 0, zone), 200.0, "ml", Resolution.SAMPLE, "import:x", zone.id) }
        old.add(water); old.settleChanged(); old.select("water.ml", false)
        val new = ledger(); new.add((1..5).map(::app)); new.settleChanged(); new.select("app.minutes:com.secret", true); new.restore(BytesIn(zip(old)))
        assertEquals(setOf("app.minutes:com.secret", "steps"), new.analyse().selected)
    }

    @Test fun anHourStartsWhenTheClockOnTheWallSaysSo() {
        val india = TimeZone.of("Asia/Kolkata"); val d = today; val on = d.atMs(23, 40, india); val off = d.plusDays(1).atMs(0, 20, india)
        val rows = PhoneStates.screen(listOf(ScreenEvent(on, ScreenEvent.Type.ON), ScreenEvent(off, ScreenEvent.Type.OFF)), on - 1000, off + 1000, india.id)
        assertEquals(2, rows.size)
    }

    @Test fun aSyncThatWasCutOffIsTakenUpAgain() {
        val store = MemoryStore(); fun open() = Ledger(store, "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) })
        val l = open(); l.add(listOf(steps(1, 3000.0))); l.settleChanged(); l.follow(hc, from(2), end, listOf(steps(1, 3000.0), steps(1, 6000.0, 15)))
        // Closed here, before the day was worked out. The next one opens with nothing new to read.
        val next = open(); next.follow(hc, from(2), end, listOf(steps(1, 3000.0), steps(1, 6000.0, 15))); next.settleChanged()
        assertEquals(9000.0, next.analyse().days.days("steps")[today.minusDays(1)])
    }

    @Test fun aWalkInThisHourIsNotFewSteps() {
        fun walk(back: Int, hour: Int, minute: Int, n: Double) = Observation.of("steps", today.minusDays(back).atMs(hour, minute, zone), n, "count", Resolution.SAMPLE, hc, zone.id)
        val l = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(8, 50, zone)) })
        l.add((1..60).flatMap { d -> listOf(walk(d, 8, 5, 4000.0 + d % 7 * 20), walk(d, 7, 0, 100.0 + d % 5), walk(d, 15, 0, 3000.0)) } + walk(0, 8, 5, 4300.0)); l.settleChanged()
        val v = l.analyse().views; val t = v.today(); assertFalse(t.headline.contains("Few"), t.headline); assertTrue(v.row("steps", today, t.choices[t.chosen].like).off >= 0.0)
        val still = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(12, 10, zone)) }); still.add((1..60).flatMap { d -> listOf(walk(d, 8, 5, 4000.0 + d % 7 * 20)) } + walk(0, 8, 5, 150.0) + walk(0, 8, 55, 50.0)); still.settleChanged()
        assertTrue(still.analyse().views.row("steps", today, t.choices[t.chosen].like).off < 0.0)
    }

    @Test fun theClockThatIsMovedMovesNoFirstLook() {
        val berlin = TimeZone.of("Europe/Berlin"); val d = LocalDate(2026, 3, 29); val a = d.atMs(7, 0, berlin)
        val r = Evenings.rows(listOf(Span(a, a + 600_000), Span(d.atMs(23, 0, berlin), d.atMs(23, 30, berlin))), d, berlin)
        assertEquals(420.0, r.first { it.key == "phone.first" }.value); assertEquals(1410.0, r.first { it.key == "phone.last" }.value)
    }

    @Test fun aTestOfSomethingThatIsOffIsInNoGraph() {
        val l = ledger(); l.add((1..40).map(::steps)); l.settleChanged(); l.change { it.copy(tests = listOf(SelfTest("t", "No alcohol", "alcohol.drinks", "steps", 1, today.minusDays(3).toString(), SelfTests.plan(28)))) }
        assertTrue(LifeGraph.of(l.analyse()).nodes.none { it.id == "test:t" }); l.change { it.copy(open = setOf("alcohol.drinks")) }; assertTrue(LifeGraph.of(l.analyse()).nodes.any { it.id == "test:t" })
    }

    @Test fun aPhoneThatWasNotReadSinceNineSaysNothingOfTheAfternoon() {
        fun walk(back: Int, hour: Int, n: Double) = Observation.of("steps", today.minusDays(back).atMs(hour, 10, zone), n, "count", Resolution.SAMPLE, hc, zone.id)
        val store = MemoryStore(); fun at(h: Int) = Ledger(store, "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(h, 5, zone)) })
        at(9).apply { add((1..60).flatMap { d -> listOf(walk(d, 8, 1000.0 + d % 7 * 10), walk(d, 12, 4000.0 + d % 5 * 20)) } + walk(0, 8, 1028.0) + walk(0, 19, 20.0)); readUntil(hc, today.atMs(9, 0, zone), body = true); settleChanged() }
        listOf(9, 13, 20).forEach { h -> assertFalse(at(h).analyse().views.today().headline.contains("Few"), "at $h") }
        at(20).readUntil(hc, today.atMs(20, 0, zone), body = true); assertTrue(at(20).analyse().views.today().headline.contains("Few"))
    }

    @Test fun whatIsKeptIsToldAlsoWhenItsSourceIsStopped() {
        val l = ledger(); l.change { it.copy(open = setOf("weight.kg")) }; l.add((1..5).map { Observation.of("weight.kg", today.minusDays(it).atMs(8, 0, zone), 70.0, "kg", Resolution.SESSION, hc, zone.id) })
        l.change { it.copy(open = emptySet()) }; l.withdraw(listOf(hc)); assertEquals(mapOf("weight.kg" to 5), l.analyse().kept); assertEquals(5, l.dropKept("weight.kg")); assertTrue(l.analyse().kept.isEmpty())
    }

    @Test fun aTestThatWasNotKeptToFindsNothing() {
        val plan = SelfTests.plan(28); val first = today.minusDays(40); val days = DayTable(mapOf("steps" to (0..40).associate { first.plusDays(it) to 5000.0 + (if (plan.getOrNull(it) == '1') 2000.0 else 0.0) + it % 3 * 40 }))
        val t = SelfTest("t", "Evening walk", null, "steps", 0, first.toString(), plan); SelfTests.result(t, days, today).let { assertEquals(Verdict.TOO_FEW, it.verdict, "nobody said a word about it"); assertTrue(it.silent) }
        assertTrue(SelfTests.result(t.copy(did = mapOf(0 to true)), days, today).silent)
        assertEquals(Verdict.TOO_FEW, SelfTests.result(t.copy(did = (0..27).associateWith { false }), days, today).verdict); assertEquals(Verdict.LIKELY, SelfTests.result(t.copy(did = (0..27).associateWith { plan[it] == '1' }), days, today).verdict)
    }

    @Test fun aGapInTheEveningIsNotTheNight() {
        val d = today; val on = listOf(Span(d.minusDays(1).atMs(18, 0, zone), d.minusDays(1).atMs(18, 20, zone)), Span(d.minusDays(1).atMs(23, 50, zone), d.atMs(0, 30, zone)), Span(d.atMs(5, 0, zone), d.atMs(5, 20, zone)))
        val r = PhoneStates.rest(on, d, zone)!!; assertEquals(d, Series.localDate(r)); assertEquals(270.0, r.value)
    }

    @Test fun aHabitTakenUpAgainKeepsTheDaysItWasMissed() {
        val l = ledger(); val h = Habit("own", "habit.stretch", "Stretch", HabitHow.DONE, since = today.minusDays(28).toString()); l.change { it.copy(habits = listOf(h)) }
        (0..6).forEach { l.log(h, today.minusDays(28 - it * 2)) }; l.change { m -> m.copy(habits = m.habits.map { it.copy(ended = today.minusDays(13).toString()) }) }
        val before = l.analyse().days.days("habit.stretch").size; l.change { it.adding(h.copy(since = today.toString())) }
        assertEquals(15, before); assertEquals(before, l.analyse().days.days("habit.stretch").size); assertEquals(listOf("${today.minusDays(28)}/${today.minusDays(13)}"), l.mine.habits.single().earlier)
    }

    @Test fun wordsForAScaleAndNoSignOnNothing() {
        assertEquals("Heavy", Say.value("cycle.flow", 4.0)); assertEquals("None", Say.value("cycle.flow", 0.0)); assertEquals("Okay", Say.value("mood", 3.0)); assertEquals("3.4", Say.value("mood", 3.4)); assertEquals("+1", Say.size("mood", 1.0))
        assertEquals("0 min", Say.size("sleep.minutes", -0.3)); assertEquals("−12 min", Say.size("sleep.minutes", -12.0))
        val l = ledger(); val h = Habit("p", "cycle.flow", "Period", HabitHow.SCALE, since = today.toString()); l.change { it.copy(open = setOf("cycle.flow"), habits = listOf(h)) }; l.log(h, today, 0.0); assertEquals(true, Habits.happened(h, l.analyse(), today))
    }

    @Test fun nothingSensitiveStandsOutside() {
        val l = ledger(); l.change { it.copy(open = setOf("mood")) }; l.add((0..60).map { Observation.of("mood", today.minusDays(it).atMs(9, 0, zone), if (it == 0) 1.0 else 4.0 + it % 2, "of 5", Resolution.SESSION, Mine.ME, zone.id) } + (0..60).map(::steps)); l.settleChanged()
        val t = l.analyse().views.today(); assertTrue(t.headline.contains("Mood"), t.headline); assertFalse(t.outside.contains("Mood", true), t.outside)
    }

    @Test fun aWatchThatIsOffSaysNothingOfTheAfternoon() {
        fun beat(back: Int, hour: Int) = Observation.of("hr", today.minusDays(back).atMs(hour, 10, zone), (if (hour < 11) 60.0 else 80.0) + back % 3, "bpm", Resolution.SAMPLE, hc, zone.id, app = "a", device = "Pixel Watch", deviceKind = DeviceKind.WATCH)
        fun walk(back: Int, hour: Int, n: Double) = Observation.of("steps", today.minusDays(back).atMs(hour, 10, zone), n + back % 4 * 10, "count", Resolution.SAMPLE, hc, zone.id, app = "a", device = "Pixel Watch", deviceKind = DeviceKind.WATCH)
        val l = ledger(hour = 17); l.add((2..60).flatMap { d -> (0..22).map { beat(d, it) } + walk(d, 8, 2000.0) + walk(d, 14, 5000.0) } + (0..10).map { beat(1, it) } + walk(1, 8, 7000.0) + (0..9).map { beat(0, it) } + walk(0, 8, 2010.0)); l.readUntil(hc, today.atMs(17, 0, zone), body = true); l.settleChanged()
        val v = l.analyse().views; val t = v.today(); assertFalse(t.headline.contains("below") || t.headline.contains("Few"), t.headline)
        val y = v.today(today.minusDays(1)); assertFalse(y.headline.contains("Heart"), y.headline)
    }

    @Test fun anAppWithTwoScreensIsOneVisit() {
        val t = today.atMs(9, 0, zone); fun e(pkg: String?, s: Int, type: UsageEvent.Type) = UsageEvent(pkg, t + s * 1000L, type)
        val chat = UsageSessions.sessions(listOf(e("chat", 0, UsageEvent.Type.FRONT), e("chat", 10, UsageEvent.Type.BACK), e("chat", 10, UsageEvent.Type.FRONT), e("chat", 610, UsageEvent.Type.BACK), e("mail", 611, UsageEvent.Type.FRONT), e("mail", 620, UsageEvent.Type.BACK),
            e("mail", 700, UsageEvent.Type.FRONT), e("mail", 710, UsageEvent.Type.BACK), e(null, 711, UsageEvent.Type.DARK), e("mail", 712, UsageEvent.Type.FRONT), e("mail", 720, UsageEvent.Type.BACK)), t - 1000, t + 3_600_000)
        assertEquals(610_000L, chat.filter { it.pkg == "chat" }.sumOf { it.span.length }); assertEquals(1, chat.count { it.pkg == "chat" && it.startedHere }); assertEquals(3, chat.count { it.pkg == "mail" && it.startedHere })
    }

    @Test fun aRestoreThatWasCutOffIsSettledTheNextTime() {
        val old = ledger(); old.add((0..60).map(::steps)); old.settleChanged(); val file = zip(old)
        val store = MemoryStore(); val l = Ledger(store, "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) }); l.settleChanged()
        // What the store holds when the app is closed right after the readings are in: all of it, and nothing settled.
        l.restore(BytesIn(file)); store.settle(store.bodyDays(), emptyList()); store.putText("settled.algo", null)
        val next = Ledger(store, "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) }); next.settleChanged(); assertEquals(61, next.analyse().days.days("steps").size)
    }

    @Test fun anEarlierWeekCanBeLookedAtAndPutRight() {
        val l = ledger(); val h = Habit("own", "habit.read", "Read", HabitHow.DONE, since = today.minusDays(20).toString()); l.change { it.copy(habits = listOf(h)) }; val monday = today.minusDays(today.dayOfWeek.isoDayNumber - 1 + 7); val sunday = monday.plusDays(6)
        l.log(h, sunday); val w = HabitsView.week(l.analyse(), monday).single(); assertEquals(Cell.DONE, w.week[6]); assertEquals(Cell.MISSED, w.week[0]); assertEquals("1 day", w.text)
        l.unlog(h, sunday); assertEquals(Cell.MISSED, HabitsView.week(l.analyse(), monday).single().week[6])
    }
}
