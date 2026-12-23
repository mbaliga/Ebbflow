package ai.ebbflow.ios

import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.MemoryStore
import ai.ebbflow.rhythm.RecordStore
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.StoreContract
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class SqlStoreTest {
    @Test fun `keeps the engine's contract`() = StoreContract.check(SqlStore(JdbcSql()))

    @Test fun `gives the same answers as the store in memory`() {
        val zone = TimeZone.of("Asia/Kolkata"); val now = Instant.parse("2026-12-23T11:00:00Z")
        val sample = SampleRecord.generate(90, LocalDate(2026, 12, 23), zone, until = now.toEpochMilliseconds())
        fun run(s: RecordStore) = Ledger(s, "t", { zone }, { now }).let { l -> l.add(sample.observations, sample.labels); l.settleChanged(); l.analyse() }
        val a = run(MemoryStore()); val b = run(SqlStore(JdbcSql()))
        assertEquals(a.available, b.available); assertEquals(a.readings, b.readings)
        assertEquals(a.snapshot?.changes, b.snapshot?.changes); assertEquals(a.snapshot?.graph, b.snapshot?.graph)
        assertEquals(a.resolved, b.resolved); assertEquals(a.perspectives, b.perspectives)
        for (k in a.available) {
            val x = a.days.days(k); val y = b.days.days(k)
            assertEquals(x.keys, y.keys, k); x.forEach { (d, v) -> assertEquals(v, y.getValue(d), 1e-9, "$k $d") }
        }
    }
}
