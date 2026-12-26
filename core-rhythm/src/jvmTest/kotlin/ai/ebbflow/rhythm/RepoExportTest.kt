package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlinx.datetime.Instant
import java.util.zip.ZipInputStream

class RepoExportTest {
    private class MapSink : RepoSink {
        val files = sortedMapOf<String, String>()
        override fun write(path: String, bytes: ByteArray) { files[path] = String(bytes) }
    }

    private val obs = Fixtures.season()
    private val engine = RhythmEngine("test")
    private val snap = engine.analyse(obs, listOf("steps", "sleep.minutes", "hr.resting"),
        Fixtures.START.plusDays(119), Fixtures.ZONE, Instant.parse("2026-12-29T00:00:00Z"))

    private fun export(sink: RepoSink) = RepoExport("0.2.0", Fixtures.ZONE) { Instant.parse("2026-12-29T00:00:00Z") }
        .export(sink, obs, listOf(snap.baseline), snap.changes, snap.graph)

    @Test fun writesTheRepoLayout() {
        val sink = MapSink().also(::export)
        assertTrue(sink.files.containsKey("manifest.json"))
        assertTrue(sink.files.containsKey("local/streams/2026/2026-09-import-healthconnect/stream.md"))
        assertTrue(sink.files.containsKey("local/streams/2026/2026-09-import-healthconnect/data.jsonl"))
        assertTrue(sink.files.containsKey("local/metrics/steps.jsonl"))
        assertTrue(sink.files.containsKey("local/baseline/${snap.baseline.id}.json"))
        assertTrue(sink.files.containsKey("derived/ebbflow/graph/edges.jsonl"))
        assertTrue(sink.files.keys.all { it == "manifest.json" || it.startsWith("local/") || it.startsWith("derived/") })
    }

    @Test fun everyObservationIsExportedOnce() {
        val sink = MapSink().also(::export)
        val rows = sink.files.filterKeys { it.endsWith("data.jsonl") }.values.sumOf { it.lines().count { l -> l.isNotBlank() } }
        assertEquals(obs.size, rows)
        val stepsDays = sink.files.getValue("local/metrics/steps.jsonl").lines().count { it.isNotBlank() }
        assertEquals(120, stepsDays)
    }

    @Test fun sidecarDescribesItsData() {
        val sink = MapSink().also(::export)
        val sidecar = sink.files.getValue("local/streams/2026/2026-09-import-healthconnect/stream.md")
        assertTrue(sidecar.contains("schema: stream/1"))
        assertTrue(sidecar.contains("class: private"))
        assertTrue(sidecar.contains("keys: [hr.resting, sleep.minutes, steps]"))
    }

    @Test fun zipHoldsTheSameFiles() {
        val bytes = ByteArrayOutputStream()
        ZipSink(bytes).use(::export)
        val names = mutableListOf<String>()
        ZipInputStream(bytes.toByteArray().inputStream()).use { z -> while (true) { names += (z.nextEntry ?: break).name } }
        assertEquals(MapSink().also(::export).files.keys.toList(), names.sorted())
    }

    @Test fun snapshotHasTodayAndBaseline() {
        assertEquals("2026-12-28", snap.baseline.window.until)
        assertTrue(snap.today.containsKey("steps"))
        assertTrue(engine.needsNewBaseline(null, listOf("steps"), Fixtures.START))
    }
}
