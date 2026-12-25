package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The drawing of the graph: it must be readable whatever the record holds, and it must not say what isn't so. */
class WebTest {
    private val zone = TimeZone.UTC; private val today = LocalDate(2026, 12, 23)
    private fun graph(days: Int): Pair<Analysis, LifeGraph> {
        val l = Ledger(MemoryStore(), "t", { zone }, { kotlinx.datetime.Instant.fromEpochMilliseconds(today.atMs(19, 0, zone)) })
        val r = SampleRecord.generate(days, today, zone, until = today.atMs(19, 0, zone)); l.mine = r.mine; l.add(r.observations, r.labels); l.settleChanged()
        val a = l.analyse(); return a to LifeGraph.of(a)
    }

    private fun check(w: Web, note: String) {
        for (c in w.cells.filter { it.named }) assertTrue(c.x - c.r > 0 && c.x + c.r < 1 && c.y - c.r > 0 && c.y + c.r < w.tall, "$note: ${c.id} is inside")
        val named = w.cells.filter { it.named }
        for (i in named.indices) for (j in i + 1 until named.size) assertTrue(hypot(named[i].x - named[j].x, named[i].y - named[j].y) > named[i].r + named[j].r, "$note: ${named[i].id} and ${named[j].id} don't touch")
        // A strand behind a third cell would look like two links that aren't there.
        for (s in w.strands) { val a = w.cell(s.a)!!; val b = w.cell(s.b)!!
            for (k in named) if (k.id != a.id && k.id != b.id) { val vx = b.x - a.x; val vy = b.y - a.y; val t = (((k.x - a.x) * vx + (k.y - a.y) * vy) / (vx * vx + vy * vy)).coerceIn(0f, 1f); assertTrue(hypot(k.x - a.x - vx * t, k.y - a.y - vy * t) > k.r * .9f, "$note: ${s.a} to ${s.b} passes behind ${k.id}") } }
    }

    @Test fun whatIsDrawnIsTrueAndReadable() {
        for (days in listOf(9, 30, 150)) {
            val (a, g) = graph(days); check(g.web, "life $days"); check(LifeGraph.sources(a) { it }.web, "sources $days")
            val shown = g.web.cells.flatMap { c -> listOf(c.id) + c.parts.map { it.id } }; assertEquals(g.nodes.map { it.id }.sorted(), shown.sorted(), "everything has its place once")
            assertEquals(g.web, LifeGraph.of(a).web, "the same graph, the same drawing")
        }
    }

    @Test fun largeTextStillFits() { val (_, g) = graph(150); check(Webs.of(g.nodes, g.edges + g.frames.last().links, 1.5f), "large") }

    @Test fun aTapPutsWhatComesFirstAboveAndWhatFollowsBelow() {
        val (_, g) = graph(150); val near = assertNotNull(Webs.around(g.web, "sleep.minutes") { it })
        val me = near.cell("sleep.minutes")!!; assertTrue(near.cell("screen.late.minutes")!!.y < me.y); assertTrue(near.cell("hr.resting")!!.y > me.y)
        for (s in near.strands) if (s.directed) assertTrue(near.cell(s.a)!!.y < near.cell(s.b)!!.y)
        // A part that is picked shows its own links, in the cell it belongs to.
        assertEquals("sleep.minutes", g.web.home("sleep.deep.minutes")?.id); assertTrue(Webs.around(g.web, "sleep.deep.minutes") { it }!!.all.all { s -> s.of.all { it.a == "sleep.deep.minutes" || it.b == "sleep.deep.minutes" } })
        assertEquals("sleep.minutes", near.at(me.x, me.y, .05f))
    }

    @Test fun namesBreakWhereTheyFitBest() { assertEquals(listOf("Resting", "heart rate"), Webs.wrap("Resting heart rate", 2)); assertEquals(listOf("Sleep"), Webs.wrap("Sleep", 3)) }
}
