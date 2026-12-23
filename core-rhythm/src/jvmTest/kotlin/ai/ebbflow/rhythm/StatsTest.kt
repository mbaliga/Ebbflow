package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {
    @Test fun medianAndQuantiles() {
        assertEquals(3.0, Stats.median(listOf(5.0, 1.0, 3.0)), 1e-9)
        assertEquals(2.5, Stats.median(listOf(1.0, 2.0, 3.0, 4.0)), 1e-9)
        assertEquals(1.9, Stats.quantile(listOf(1.0, 10.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0), 0.1), 1e-9)
    }

    @Test fun madIgnoresOneWildDay() {
        val calm = listOf(10.0, 11.0, 9.0, 10.0, 10.0, 11.0, 9.0)
        assertEquals(Stats.mad(calm), Stats.mad(calm.dropLast(1) + 500.0), 1e-9)
    }

    @Test fun spearmanHandlesTiesAndMonotoneCurves() {
        val x = (1..20).map { it.toDouble() }
        assertEquals(1.0, Stats.spearman(x, x.map { it * it * it })!!, 1e-9)
        assertEquals(-1.0, Stats.spearman(x, x.map { -it })!!, 1e-9)
        assertEquals(listOf(1.5, 1.5, 3.0), Stats.ranks(listOf(2.0, 2.0, 5.0)))
    }

    @Test fun erfcMatchesKnownValues() {
        assertEquals(1.0, Stats.erfc(0.0), 1e-7)
        assertEquals(0.157299207, Stats.erfc(1.0), 1e-6)
        assertEquals(1.842700793, Stats.erfc(-1.0), 1e-6)
    }

    @Test fun benjaminiHochbergKeepsOnlyStrongOnes() {
        val keep = Stats.benjaminiHochberg(listOf(0.001, 0.02, 0.04, 0.5, 0.9), 0.1)
        assertEquals(listOf(true, true, true, false, false), keep)
        assertTrue(Stats.benjaminiHochberg(emptyList(), 0.1).isEmpty())
    }
}
