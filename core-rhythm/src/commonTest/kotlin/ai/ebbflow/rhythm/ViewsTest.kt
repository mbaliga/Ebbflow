package ai.ebbflow.rhythm

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewsTest {
    private val zone = TimeZone.of("Asia/Kolkata")
    private val monday = LocalDate(2026, 12, 21)
    private fun ledger(day: LocalDate = monday, hour: Int = 18) = Ledger(MemoryStore(), "test", { zone }, { Instant.fromEpochMilliseconds(day.atMs(hour, 30, zone)) })
    private fun steps(day: LocalDate, h: Int, v: Double) = Observation.of("steps", day.atMs(h, 0, zone), v, "count", Resolution.SAMPLE, "import:x", zone.id, untilMs = day.atMs(h, 50, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH)
    private fun rest(day: LocalDate, v: Double) = Observation.of("hr.resting", day.atMs(8, 0, zone), v, "bpm", Resolution.DAY, "import:x", zone.id, device = "W", app = "a", deviceKind = DeviceKind.WATCH)
    private fun Ledger.with(rows: List<Observation>) = apply { add(rows); settleChanged() }

    @Test fun aMondayIsReadAgainstMondays() {
        val l = ledger().with((0..70).flatMap { i -> val d = monday.minusDays(i); listOf(steps(d, 9, if (d.dayOfWeek == DayOfWeek.MONDAY) 4000.0 + 10 * i else 9000.0)) } + steps(monday, 12, 2000.0))
        val t = l.analyse().views.today()
        assertEquals(listOf("Mondays", "Weekdays"), t.choices.map { it.label }); assertEquals(10, t.choices[0].days)
        val row = t.rows.single { it.key == "steps" }
        assertEquals(Place.HIGHEST, row.place); assertEquals("Highest of 11", row.tag); assertEquals("6,000", row.text)
        assertEquals("Many steps", t.headline)
        assertTrue(row.aloud.contains("next to 10 Mondays"), row.aloud)
        assertEquals(Place.USUAL, l.analyse().views.today(like = Like(Like.By.WEEK_PART)).rows.single { it.key == "steps" }.place)
    }

    @Test fun aMorningIsComparedWithMornings() {
        val l = ledger(hour = 11).with((0..9).flatMap { w -> val d = monday.minusWeeks(w); listOf(steps(d, 9, 3000.0 + w)) + if (w > 0) listOf(steps(d, 17, 6000.0)) else emptyList() })
        val t = l.analyse().views.today(); val row = t.rows.single { it.key == "steps" }
        assertEquals(11, t.upToHour); assertEquals(3000.0, row.strip.at); assertTrue(row.strip.dots.all { it.v < 3100 })
        assertEquals("9,006", l.analyse().views.row("steps", monday.minusWeeks(6), Like(Like.By.WEEKDAY)).text)
    }

    @Test fun aPulseAtNoonIsComparedWithNoons() {
        fun beat(d: LocalDate, h: Int, v: Double) = Observation.of("hr", d.atMs(h, 0, zone), v, "bpm", Resolution.SAMPLE, "import:x", zone.id, untilMs = d.atMs(h, 15, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH)
        // Mornings are calm and evenings are not: at noon only the calm half of today is there.
        val l = ledger(hour = 12).with((0..11).flatMap { w -> val d = monday.minusWeeks(w); (5..11).map { beat(d, it, 60.0 + w % 4 + if (w == 0) 2 else 0) } + if (w > 0) (15..20).map { beat(d, it, 95.0) } else emptyList() })
        val row = l.analyse().views.today().rows.single { it.key == "hr" }
        assertEquals(Place.USUAL, row.place); assertTrue(row.strip.dots.all { it.v < 65 }); assertEquals(62.0, row.strip.at)
    }

    @Test fun sickDaysAreNotSlowMondays() {
        val l = ledger().with((0..80).map { rest(monday.minusDays(it), if (it in 7..12) 70.0 else 55.0 + it % 3) })
        l.mine = Mine(marks = listOf(Mark("c", "ill", monday.minusDays(12).toString(), monday.minusDays(7).toString())))
        val v = l.analyse().views
        assertTrue(v.likeness.days(monday, Like(Like.By.WEEKDAY)).none { it == monday.minusDays(7) })
        assertEquals(Like(Like.By.KIND, "ill"), v.likeness.choices(monday.minusDays(7)).first())
        assertEquals("Illness", v.today(monday.minusDays(7)).kinds.single().label)
    }

    @Test fun fewDaysSayNothing() {
        val l = ledger().with((0..3).map { rest(monday.minusWeeks(it), 50.0 + it) })
        val row = l.analyse().views.today().rows.single()
        assertNull(row.tag); assertNull(row.strip.box); assertEquals(3, row.strip.dots.size)
        assertEquals("Nothing recorded yet", ledger().analyse().views.today().headline)
    }

    @Test fun wordsAreShort() {
        assertEquals("6 h 12", Say.value("sleep.minutes", 372.0)); assertEquals("45 min", Say.value("sleep.minutes", 45.0)); assertEquals("8 h", Say.minutes(480.0))
        assertEquals("6 hours 12 minutes", Say.aloud("sleep.minutes", 372.0)); assertEquals("23:40", Say.value("sleep.midpoint", -20.0)); assertEquals("00:20", Say.value("phone.last", 1460.0))
        assertEquals("123,456", Say.number(123456.0)); assertEquals("−18 min", Say.size("sleep.minutes", -18.0)); assertEquals("+1,200", Say.size("steps", 1200.0)); assertEquals("54 bpm", Say.value("hr", 54.2))
        assertEquals("7 to 12 Dec", Say.days(LocalDate(2026, 12, 7), LocalDate(2026, 12, 12), monday)); assertEquals("Mon Wed", Say.weekdays(listOf(3, 1))); assertEquals("6.2 km", Say.value("distance", 6200.0))
        Verdict.entries.size; Step.entries.forEach { assertTrue(Say.step(it).split(' ').size <= 3); assertTrue(Say.stepInfo(it).split(' ').size <= 25) }
        Rule.entries.forEach { assertTrue(Say.rule(it).split(' ').size <= 25) }
    }

    private fun sampled(days: Int = 150) = ledger().apply { val s = SampleRecord.generate(days, monday, zone, until = monday.atMs(18, 30, zone)); mine = s.mine; add(s.observations, s.labels); settleChanged() }

    @Test fun samplesFillEveryScreen() {
        val l = sampled(); val a = l.analyse(); val v = a.views
        val t = v.today(); assertTrue(t.headline.split(' ').size <= 8, t.headline); assertTrue(t.rows.size >= 12); assertTrue(t.rows.take(t.first).count { it.value != null } >= 5)
        val w = v.weeks(); assertTrue(w.changes.isNotEmpty()); assertEquals(2, w.marks.size); assertTrue(w.traces.all { it.days.size == 84 && it.low.size == 84 })
        val y = v.year("steps"); assertEquals(6, y.months.size); assertEquals(7, y.week.size)
        val m = v.measure("steps"); assertEquals(24, m.hours.size); assertTrue(m.usualHours.filterNotNull().isNotEmpty())
        val test = a.testViews.single(); assertEquals(Verdict.LIKELY, test.verdict, test.aloud); assertTrue(test.effect!!.startsWith("+"))
        assertTrue(a.links.any { it.step >= Step.E2 }, a.linkViews.joinToString("\n") { it.aloud })
        val h = l.habits(a); assertEquals(4, h.rows.size); assertTrue(h.found.any { it.key == "steps" }, h.found.toString())
        val g = LifeGraph.of(a); assertTrue(g.frames.size in 4..6); assertTrue(g.nodes.map { it.kind }.toSet().containsAll(setOf(Thing.SIGNAL, Thing.STATE, Thing.EVENT, Thing.CONTEXT, Thing.TEST)), g.nodes.groupBy { it.kind }.keys.toString())
        assertEquals(g.nodes.size, g.map.cells.size)
        val s = LifeGraph.sources(a) { it }; assertTrue(s.nodes.any { it.kind == Thing.RULE }); assertEquals(s.nodes.size, s.map.cells.size)
        // Everything crosses to another language as it is.
        kotlinx.serialization.json.Json.encodeToString(TodayView.serializer(), t); kotlinx.serialization.json.Json.encodeToString(LifeGraph.serializer(), g)
    }

    @Test fun cellsFillTheOrganismAndNeverOverlap() {
        val nodes = (0 until 24).map { LifeNode("n$it", Thing.SIGNAL, "N$it", Category.entries[it % 5], (it % 4) / 4f) }
        val m = Cells.map(nodes, (0 until 20).map { LifeEdge("n$it", "n${(it * 7) % 24}", Relation.LINK, Step.E1, 0.5f) })
        assertEquals(24, m.cells.size); assertEquals(m, Cells.map(nodes, (0 until 20).map { LifeEdge("n$it", "n${(it * 7) % 24}", Relation.LINK, Step.E1, 0.5f) }))
        fun area(p: List<Float>): Double { var s = 0.0; for (i in p.indices step 2) { val k = (i + 2) % p.size; s += p[i].toDouble() * p[k + 1] - p[k].toDouble() * p[i + 1] }; return abs(s) / 2 }
        val sum = m.cells.sumOf { area(it.corners) }; val box = m.tall * 0.99 * 0.99
        assertTrue(sum > 0.8 * box && sum < box, "$sum of $box")
        assertTrue(m.cells.all { area(it.corners) > 0.004 }, m.cells.minOf { area(it.corners) }.toString())
        assertTrue(m.cells.all { m.at(it.x, it.y) == it.id })
    }

    @Test fun aYoungRecordIsComparedWithWhatItHas() {
        fun young(n: Int) = ledger(hour = 20).with((1..n).map { val d = monday.minusDays(it); Observation.of("steps", d.atMs(9, 0, zone), 5000.0 + it, "count", Resolution.SAMPLE, "import:x", zone.id, untilMs = d.atMs(9, 30, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH) }).analyse()
        assertEquals("All days", young(5).views.today().let { it.choices[it.chosen].label }); assertEquals("Weekdays", young(12).views.today().let { it.choices[it.chosen].label })
        assertEquals("5 days recorded", young(5).views.today(monday.minusDays(1)).headline, "nothing is usual yet")
        val g = LifeGraph.of(young(10)); assertEquals(g.nodes.map { it.id }.toSet(), g.frames.last().alive.toSet(), "everything there is has its name")
    }

    @Test fun wordsShownAreWordsAPersonReads() {
        val today = monday.plusDays(2); val now = today.atMs(19, 0, zone); val l = Ledger(MemoryStore(), "t", { zone }, { kotlinx.datetime.Instant.fromEpochMilliseconds(now) })
        val r = SampleRecord.generate(150, today, zone, until = now); l.mine = r.mine; l.add(r.observations, r.labels); l.settleChanged(); val a = l.analyse()
        val said = a.linkViews.flatMap { it.accounted + listOfNotNull(it.explainedBy, it.reason, it.title, it.aloud) } + a.views.today().rows.flatMap { listOfNotNull(it.label, it.text, it.tag, it.aloud) }
        assertTrue(said.none { ':' in it.replace(Regex("\\d:\\d"), "") || '_' in it }, said.filter { ':' in it }.take(3).toString())
        val shown = a.views.main(); assertTrue("phone.screen.minutes" in shown && "screen.minutes" !in shown, "one line for one thing: $shown")
        assertEquals("next to Wednesdays", "next to " + Say.inline("Wednesdays")); assertEquals("weekdays", Say.inline("Weekdays"))
    }

    @Test fun aNewWatchIsNotUsualYet() {
        // Months with one watch, three days with another, and never both: today's short night can't be held against anything.
        val today = monday.plusDays(1); val now = today.atMs(20, 0, zone)
        fun night(d: Int, watch: String, min: Double) = today.minusDays(d).let { day -> Observation.of("sleep.minutes", day.atMs(0, 0, zone), min, "min", Resolution.SESSION, "import:x", zone.id, untilMs = day.atMs(0, 0, zone) + (min * 60_000).toLong(), device = watch, app = "a", deviceKind = DeviceKind.WATCH) }
        val l = Ledger(MemoryStore(), "t", { zone }, { kotlinx.datetime.Instant.fromEpochMilliseconds(now) })
        l.add((4..90).map { night(it, "Old", 440.0 + it % 5 * 6) } + (0..3).map { night(it, "New", if (it == 0) 230.0 else 441.0) }); l.settleAll()
        val t = l.analyse().views.today(); assertTrue("sual" !in t.headline, t.headline)
    }
}
