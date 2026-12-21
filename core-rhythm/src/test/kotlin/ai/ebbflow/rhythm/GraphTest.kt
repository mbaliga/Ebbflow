package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphTest {
    private val obs = Fixtures.season()
    private val graph = GraphBuilder().build(obs, Fixtures.START, Fixtures.START.plusDays(119))

    @Test fun findsThePlantedNextDayLink() {
        val edge = graph.edges.single { it.a == "sleep.minutes" && it.b == "hr.resting" && it.lag == 1 }
        assertTrue(edge.effect < -0.5)
        assertEquals("association", edge.grade)
        assertTrue(edge.conditionedOn.isEmpty())
        assertTrue(edge.ci[0] <= edge.effect && edge.effect <= edge.ci[1])
        assertTrue(edge.sentence { it }.startsWith("Associated with:"))
    }

    @Test fun doesNotInventLinksBetweenUnrelatedSignals() {
        // Steps and sleep are independent in the fixture; neither direction nor lag should appear.
        assertTrue(graph.edges.none { setOf(it.a, it.b) == setOf("steps", "sleep.minutes") })
    }

    @Test fun mechanicalPairsAreNotTested() {
        val day = Fixtures.START
        val obs = (0 until 30).flatMap { i ->
            val d = day.plusDays(i.toLong())
            val steps = 5000.0 + i * 100
            listOf(
                Fixtures.daily("steps", "count", d, steps),
                Fixtures.daily("distance", "m", d, steps * 0.75),
            )
        }
        val g = GraphBuilder().build(obs, day, day.plusDays(29))
        assertEquals(0, g.tested)
        assertTrue(g.edges.isEmpty())
    }

    @Test fun nodesCarryTheirCategory() {
        assertEquals(Category.HEART, graph.nodes.single { it.id == "hr.resting" }.category)
        assertEquals(Category.ACTIVITY, graph.nodes.single { it.id == "steps" }.category)
    }
}
