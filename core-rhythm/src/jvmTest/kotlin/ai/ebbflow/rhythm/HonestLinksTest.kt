package ai.ebbflow.rhythm

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Real days are not independent: a busy week stays busy, weekends differ, and seasons drift. Two signals
 * that share nothing but that must not be drawn as linked, and a real effect must still be found.
 */
class HonestLinksTest {
    private val days = 89
    // Ten signals that no rule excludes from being compared with each other.
    private val keys = listOf("steps", "sleep.minutes", "hr.resting", "screen.minutes", "runout.listening.minutes")

    private fun made(rnd: Random): Map<String, DoubleArray> = keys.associateWith {
        var carry = rnd.nextGaussian()
        val weekend = rnd.nextGaussian(); val drift = rnd.nextGaussian() * 2
        DoubleArray(days) { i ->
            carry = 0.4 * carry + kotlin.math.sqrt(1 - 0.16) * rnd.nextGaussian()
            val dow = Fixtures.START.plusDays(i.toLong())
            100 + 10 * (carry + (if (Perspective.isWeekend(dow)) weekend else 0.0) + drift * i / days)
        }
    }

    private fun graph(values: Map<String, DoubleArray>): SignalGraph {
        val table = DayTable(values.mapValues { (_, v) -> v.withIndex().associateTo(java.util.TreeMap()) { (i, x) -> Fixtures.START.plusDays(i.toLong()) to x } })
        return GraphBuilder().build(table, Fixtures.START, Fixtures.START.plusDays(days - 1L))
    }

    @Test fun unrelatedSignalsAreRarelyLinked() {
        val rnd = Random(5)
        val people = 200
        val wrong = (1..people).count { graph(made(rnd)).edges.isNotEmpty() }
        assertTrue("$wrong of $people people were shown a link that is not there", wrong <= people * 0.12)
    }

    @Test fun aRealNextDayEffectIsStillFound() {
        val rnd = Random(6)
        val people = 100
        val found = (1..people).count {
            val v = made(rnd)
            val sleep = v.getValue("sleep.minutes"); val heart = v.getValue("hr.resting")
            for (i in 1 until days) heart[i] -= 1.0 * (sleep[i - 1] - 100)
            graph(v).edges.any { it.a == "sleep.minutes" && it.b == "hr.resting" && it.lag == 1 && it.effect < 0 }
        }
        assertTrue("found in $found of $people", found >= 70)
    }

    @Test fun signalsThatNeverVaryAreNotLinked() {
        val flat = mapOf("phone.dark.minutes" to DoubleArray(days) { 720.0 }, "sleep.awake.minutes" to DoubleArray(days) { 20.0 },
            // The same every week, so nothing is left once the weekday is taken out.
            "runout.listening.minutes" to DoubleArray(days) { if (it % 7 < 5) 60.0 else 10.0 }, "steps" to DoubleArray(days) { if (it % 7 < 5) 4000.0 else 9000.0 })
        assertTrue(graph(flat).edges.toString(), graph(flat).edges.isEmpty())
    }
}
