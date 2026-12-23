package ai.ebbflow.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlinx.datetime.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class RepoImportTest {
    private val obs = Fixtures.season().take(200) +
        Fixtures.daily("steps", "count", Fixtures.START, 3.0).copy(retractedAtMs = 5, retractedBy = Reconcile.BY_PERSON)
    private val state = EbbflowState(labels = mapOf("app.minutes:x" to "X"), selected = setOf("steps"), off = setOf("liftoff"),
        coverage = mapOf("bocal" to EbbflowState.ranges(listOf(1L, 2, 3, 7))))

    private fun zip(rows: List<Observation> = obs): ByteArray = ByteArrayOutputStream().also { out ->
        ZipSink(out).use { RepoExport("t", Fixtures.ZONE) { Instant.fromEpochMilliseconds(0) }.export(it, rows, emptyList(), emptyList(), null, state) }
    }.toByteArray()

    private fun edit(bytes: ByteArray, change: (String, ByteArray) -> Pair<String, ByteArray>?): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> ZipInputStream(bytes.inputStream()).use { i ->
            while (true) { val e = i.nextEntry ?: break; change(e.name, i.readBytes())?.let { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        } }
    }.toByteArray()

    private class Kept : RepoImport.Keeper {
        val rows = mutableListOf<Observation>(); var state: EbbflowState? = null
        override fun readings(rows: List<Observation>) { this.rows += rows }
        override fun state(state: EbbflowState) { this.state = state }
    }

    @Test fun whatWasExportedComesBackWhole() {
        val kept = Kept(); val sum = RepoImport().read(zip().inputStream(), kept)
        assertEquals(obs.size, sum.readings)
        assertEquals(obs.sortedBy { it.id }, kept.rows.sortedBy { it.id })
        assertEquals(state, kept.state)
        assertEquals(listOf(1L, 2, 3, 7), EbbflowState.days(kept.state!!.coverage.getValue("bocal")))
    }

    @Test fun anythingElseIsRefused() {
        fun refused(b: ByteArray) = assertThrows(NotARecord::class.java) { RepoImport().read(b.inputStream()) }
        refused("hello".toByteArray())
        refused(edit(zip()) { n, b -> if (n == "manifest.json") null else n to b })
        refused(edit(zip()) { n, b -> if (n.endsWith("data.jsonl")) n to String(b).replaceFirst("\"value\":", "\"value\":1").toByteArray() else n to b })
        refused(edit(zip()) { n, b -> if (n.startsWith("local/metrics")) "../$n" to b else n to b })
        refused(zip().let { it.copyOf(it.size / 2) })
        refused(zip(SampleRecord.generate(3, Fixtures.START, Fixtures.ZONE).observations))
    }

    @Test fun aFileThatUnpacksWithoutEndIsStopped() {
        val bomb = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write("{\"format\":1}".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("local/streams/2026/a/data.jsonl")); repeat(200) { z.write(ByteArray(100_000)) }; z.closeEntry() } }.toByteArray()
        assertThrows(NotARecord::class.java) { RepoImport(RepoImport.Limits(totalBytes = 1_000_000)).read(bomb.inputStream()) }
        assertTrue(bomb.size < 1_000_000)
    }
}
