package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The graph as a river: it must be readable whatever the record holds, and it must not say what isn't so. */
class RiverTest {
    private val zone = TimeZone.UTC; private val today = LocalDate(2026, 12, 23)
    private fun graph(days: Int): Pair<Analysis, LifeGraph> {
        val l = Ledger(MemoryStore(), "t", { zone }, { Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) })
        val r = SampleRecord.generate(days, today, zone, until = today.atMs(19, 0, zone)); l.mine = r.mine; l.add(r.observations, r.labels); l.settleChanged()
        val a = l.analyse(); return a to LifeGraph.of(a)
    }

    private fun check(r: River, note: String) {
        assertTrue(r.top > 0 && r.bottom < r.tall && r.bottom - r.top > .15f, note)
        for (i in r.left.indices) assertTrue(r.left[i] > -.01f && r.right[i] < 1.01f && r.right[i] - r.left[i] > .15f, "$note: the band is there")
        for (s in r.streams) { assertTrue(s.from >= 0 && s.to <= r.tall && s.from < s.to, "$note: ${s.id} is inside"); for (i in s.left.indices) assertTrue(s.left[i] > -.02f && s.right[i] < 1.02f, "$note: ${s.id} keeps to the picture at $i") }
        // Two streams are never on top of each other, apart from where they run together at the band.
        for (y in listOf(.03f, r.tall - .03f, (r.top + r.bottom) / 2)) { val here = r.streams.filter { y in it.from..it.to && it.rightAt(y) - it.leftAt(y) > .01f }.sortedBy { it.leftAt(y) }; here.zipWithNext { a, b -> assertTrue(a.rightAt(y) <= b.leftAt(y) + 1e-4f, "$note: ${a.id} and ${b.id} at $y") } }
        for (s in r.streams.filter { it.run != Run.BESIDE }) { val y = if (s.run == Run.IN) .1f else r.tall - .1f; assertTrue(s.rightAt(y) - s.leftAt(y) > if (s.more > 0) .06f else .15f, "$note: room for the name of ${s.id}") }
    }

    @Test fun everyThingHasARiverThatFits() {
        for (days in listOf(9, 30, 150, 400)) { val (_, g) = graph(days); val mains = Rivers.mains(g); assertTrue(mains.isNotEmpty(), "$days")
            for (n in g.nodes) for (type in listOf(1f, 1.5f)) for (page in 0..2) check(Rivers.of(g, n.id, type = type, page = Run.entries.associateWith { page }), "${n.id} after $days days at $type, page $page") }
    }

    /** In only when it comes first, out only when it follows. What moves on the same day is neither. */
    @Test fun theDirectionIsTheRecords() {
        val (_, g) = graph(150)
        for (id in Rivers.mains(g)) for (s in Rivers.of(g, id).streams) { val j = s.join ?: continue
            when (s.run) { Run.IN -> assertTrue(j.directed && j.b == id); Run.OUT -> assertTrue(j.directed && j.a == id); Run.BESIDE -> assertTrue(!j.directed && j.of.first().lag == 0) } }
        val sleep = Rivers.of(g, "sleep.minutes"); assertEquals(Run.IN, sleep.streams.first { it.id == "screen.late.minutes" }.run); assertEquals(Run.BESIDE, sleep.streams.first { it.id == "energy.felt" }.run); assertEquals(Run.OUT, sleep.streams.first { it.id == "hr.resting" }.run)
    }

    /** Whatever does not fit is counted, and turning the page brings every one of them. */
    @Test fun nothingIsLeftOut() {
        val (_, g) = graph(150)
        for (id in Rivers.mains(g)) for (type in listOf(1f, 1.5f)) {
            val all = Rivers.joins(g, keep = id).filter { it.a == id || it.b == id }.map { it.other(id) }.toSet(); val seen = HashSet<String>()
            for (p in 0..12) { val r = Rivers.of(g, id, type = type, page = Run.entries.associateWith { p }); seen += r.streams.filter { it.more == 0 }.map { it.id }; assertEquals(all.size, r.streams.count { it.more == 0 } + r.streams.sumOf { it.more }, "$id at $type, page $p") }
            assertEquals(all, seen, id)
        }
        // Every link is on the river of one of the names above it.
        val mains = Rivers.mains(g).toSet(); for (j in Rivers.joins(g).filter { it.of.first().relation == Relation.LINK }) assertTrue(j.a in mains && j.b in mains)
    }

    @Test fun aNewRecordHasAPlaceAndNoLinks() {
        val (_, g) = graph(9); val r = Rivers.of(g, Rivers.mains(g).first()); assertEquals("sleep.minutes", r.main); assertTrue(r.streams.none { it.join?.of?.first()?.relation == Relation.LINK })
    }

    @Test fun surerInkReachesFurther() {
        val (_, g) = graph(150); val s = Rivers.of(g, "sleep.minutes").streams.filter { it.run == Run.IN && it.more == 0 }
        for (a in s) for (b in s) if (a.strength > b.strength) assertTrue(a.reach > b.reach)
        val one = s.first(); assertEquals(1f, one.ink(one.to)); assertEquals(0f, one.ink(one.from)); var last = 1f; for (i in 0..50) { val now = one.ink(one.to - (one.to - one.from) * i / 50); assertTrue(now <= last + 1e-4f); last = now }
    }

    @Test fun theSourcesRunIntoWhatTheyTell() {
        val (a, _) = graph(150); val g = LifeGraph.sources(a) { it }; val mains = Rivers.mains(g); assertEquals("sleep.minutes", mains.first())
        val r = Rivers.of(g, "sleep.minutes"); assertTrue(r.streams.size >= 2 && r.streams.all { it.run == Run.IN }); assertTrue(r.streams.none { it.id.startsWith("decider:") })
        val watch = Rivers.of(g, "device:sample-watch"); assertTrue(watch.streams.any { it.run == Run.OUT }); for (m in mains) check(Rivers.of(g, m), m)
    }

    /** Steps and deep sleep may be surer than steps and sleep. The number on the river of sleep is still that of sleep. */
    @Test fun aPartsNumberNeverStandsForTheWhole() {
        val (_, g) = graph(150); val f = g.frames.last(); val steps = LifeEdge("steps", "sleep.minutes", Relation.LINK, Step.E1, .2f, 1); val deep = LifeEdge("steps", "sleep.deep.minutes", Relation.LINK, Step.E3, .6f, 1)
        fun join(links: List<LifeEdge>) = Rivers.joins(g.copy(edges = emptyList(), frames = listOf(f.copy(links = links)))).single()
        assertEquals(steps, join(listOf(deep, steps)).own); assertEquals(join(listOf(steps)).strength, join(listOf(deep, steps)).strength); assertEquals(null, join(listOf(deep)).own)
    }

    @Test fun whatIsKnownOnlyOfNowIsNotToldOfThen() { val (_, g) = graph(150); assertTrue(Rivers.joins(g).any { it.of.first().relation == Relation.TRUE_ON }); assertTrue(Rivers.joins(g, g.frames.first()).none { it.of.first().relation == Relation.TRUE_ON }) }

    @Test fun aPartHasItsOwnRiver() { val (_, g) = graph(150); val r = Rivers.of(g, "sleep.deep.minutes"); assertNotNull(r.streams.firstOrNull { it.id == "screen.late.minutes" }); assertTrue(r.streams.none { it.id == "sleep.minutes" }) }
}
