package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.baseline.app.ingest.FeedSource.FeedRow
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.Resolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FeedRowTest {
    private val runout = FeedSource.PRODUCERS.first { it.name == "Runout" }
    private val hour = 1_766_400_000_000L
    private fun row(key: String = "runout.listening.minutes", value: Double = 42.0, until: Long? = hour + 3_600_000L, res: String = "sample") =
        FeedRow("abc123", key, hour, until, value, "min", res, "Asia/Kolkata", "runout/1", null, null)

    @Test fun aGoodRowBecomesAReadingMarkedWithItsApp() {
        val o = FeedSource.toObservation(runout, "com.runout.app", row())
        assertNotNull(o)
        o!!
        assertEquals("app:com.runout.app", o.src)
        assertEquals("com.runout.app", o.device)
        assertEquals("feed-com.runout.app-abc123", o.id)
        assertEquals(Resolution.SAMPLE, o.res)
        assertEquals(42.0, o.value, 0.0)
    }

    @Test fun anAppCanOnlyWriteItsOwnKeys() {
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(key = "steps")))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(key = "liftoff.launches")))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(key = "runout")))
    }

    @Test fun impossibleRowsAreDropped() {
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(value = -1.0)))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(value = Double.NaN)))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(until = hour - 1)))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(until = hour + 48 * 3_600_000L)))
        assertNull(FeedSource.toObservation(runout, "com.runout.app", row(res = "week")))
    }

    @Test fun declaredSignalsStayInsideTheApp() {
        val ok = FeedSource.parseSignal(runout, "runout.sessions", "Listening sessions", "count", "context", "sum")
        assertEquals(Category.CONTEXT, ok?.category)
        assertNull(FeedSource.parseSignal(runout, "sleep.minutes", "Sleep", "min", "sleep", "sum"))
        assertEquals("runout.x", FeedSource.parseSignal(runout, "runout.x", "  ", "", "nonsense", "nonsense")?.label)
    }
}
