package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * `beta-0.2-export.zip` was written by the beta's own exporter: three weeks of made-up readings from a watch
 * app and a phone app that recorded the same steps and the same nights.
 */
class BetaExportTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 10)
    private val rows = mutableListOf<Observation>()
    private val files = mutableListOf<BaselineFile>()
    private val summary = RepoImport().read(javaClass.getResourceAsStream("/beta-0.2-export.zip")!!, object : RepoImport.Keeper {
        override fun readings(rows: List<Observation>) { this@BetaExportTest.rows += rows }
        override fun baseline(file: BaselineFile) { files += file }
    })
    private fun told(all: List<Observation>) = Resolver(SourceOrder.of(all, SourceRules())).day(all, day).associate { it.resolved.key to it.resolved }
    private fun ms(h: Double) = day.atStartOfDay(zone).toInstant().toEpochMilli() + (h * 3_600_000).toLong()

    @Test fun aBetaRecordComesInWhole() {
        assertEquals(21 * (13 * 4 + 5), summary.readings)
        assertEquals(1, rows.count { !it.isActive })
        assertEquals(1, files.size)
    }

    @Test fun whatTheBetaCountedTwiceIsCountedOnce() {
        val r = told(rows); val watch = (8..20).sumOf { 300.0 + it }; val phone = (8..20).sumOf { 280.0 + it }
        assertTrue("${r.getValue("steps").value}", r.getValue("steps").value in setOf(watch, phone))
        assertEquals(430.0, r.getValue("sleep.minutes").value, 0.1)
        assertEquals(57.0, r.getValue("hr.resting").value, 0.1)
    }

    @Test fun theSameDayReadAgainInTheNewShapeAddsNothing() {
        // The new build names the watch and not only its app, so the same reading comes back with another id.
        val ref = SourceRef("com.google.android.apps.fitness.watch", "Pixel Watch 3", DeviceKind.WATCH)
        val steps = (8..20).map { Observation.of("steps", ms(it.toDouble()), 300.0 + it, "count", Resolution.SAMPLE, "import:healthconnect", zone.id, untilMs = ms(it + 1.0), device = ref.device, app = ref.app, deviceKind = ref.kind) }
        val night = Nights.rows(SleepSession(Span(ms(-0.1666667), ms(7.0)), ref, zone.id, emptyList()), "import:healthconnect", "t")
        val r = told(rows + steps + night)
        assertEquals((8..20).sumOf { 300.0 + it }, r.getValue("steps").value, 0.1)
        assertEquals(430.0, r.getValue("sleep.minutes").value, 1.0)
    }
}
