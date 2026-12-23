package ai.ebbflow.touch

import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.MemoryStore
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.StoreContract
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SqliteStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `does what a store must`() = SqliteStore(folder.newFile()).use { StoreContract.check(it) }

    @Test fun `gives the same answers as memory, and again after opening the file once more`() {
        val zone = TimeZone.of("Asia/Kolkata"); val now = Instant.parse("2026-12-23T09:30:00Z")
        val made = SampleRecord.generate(120, LocalDate(2026, 12, 23), zone, until = now.toEpochMilliseconds())
        val file = folder.newFile()
        fun look(l: Ledger) = l.analyse().let { a -> listOf(a.snapshot?.changes, a.snapshot?.graph?.edges, a.perspectives.mapValues { it.value.reading() }, a.sources.edges.toSet(), a.counts, a.available) }
        fun ledger(s: ai.ebbflow.rhythm.RecordStore) = Ledger(s, "test", { zone }, { now })
        val memory = ledger(MemoryStore()).run { add(made.observations, made.labels); settleChanged(); look(this) }
        SqliteStore(file).use { ledger(it).run { add(made.observations, made.labels); settleChanged(); memory.zip(look(this)).forEach { (a, b) -> assertEquals(a, b) } } }
        SqliteStore(file).use { assertEquals(memory, look(ledger(it))) }
    }
}
