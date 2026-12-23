package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LedgerTest {
    private val zone = TimeZone.of("Asia/Kolkata")
    private val today = LocalDate(2026, 12, 20)
    private fun ledger(store: RecordStore = MemoryStore()) = Ledger(store, "test", { zone }, { Instant.fromEpochMilliseconds(today.atMs(18, 30, zone)) })
    private fun sampled(days: Int = 60) = ledger().apply {
        val s = SampleRecord.generate(days, today, zone, until = today.atMs(18, 30, zone))
        // Restoring refuses made-up readings, so they are passed off as real ones here.
        add(s.observations.map { it.copy(src = "import:test") }, s.labels); settleChanged()
    }
    private fun zip(l: Ledger) = BytesOut().also { out -> ZipSink(out).use { l.export(it) } }.bytes()
    private fun steps(h: Int, v: Double, device: String, kind: DeviceKind, day: LocalDate = today) = Observation.of("steps", day.atMs(h, 0, zone), v, "count", Resolution.SAMPLE, "import:x", zone.id,
        untilMs = day.atMs(h, 50, zone), device = device, app = "a.$device", deviceKind = kind)

    @Test fun theMemoryStoreKeepsTheContract() = StoreContract.check(MemoryStore())

    @Test fun aRecordMovesToAnotherPhoneWhole() {
        val a = sampled(); a.mine = Mine(marks = listOf(Mark("1", "travel", "2026-12-01", "2026-12-03"))); a.select("spo2", true)
        a.rules = SourceRules(main = "device:sample-ring")
        val file = zip(a); val b = ledger()
        val seen = Ledger.check(BytesIn(file)); val summary = b.restore(BytesIn(file))
        assertEquals(seen, summary)
        val x = a.analyse(); val y = b.analyse()
        assertEquals(x.days.keys, y.days.keys)
        for (k in x.days.keys) assertEquals(x.days.days(k), y.days.days(k), k)
        assertEquals(x.snapshot!!.changes, y.snapshot!!.changes); assertEquals(x.snapshot!!.graph, y.snapshot!!.graph)
        assertEquals(a.mine, b.mine); assertEquals(a.rules, b.rules)
        b.restore(BytesIn(file)); assertEquals(x.readings, b.analyse().readings)
    }

    @Test fun aReadingDeletedAtItsSourceLeavesTheTotal() {
        val l = ledger(); val from = today.startMs(zone); val until = today.plusDays(1).startMs(zone)
        val w = steps(9, 4000.0, "Watch", DeviceKind.WATCH); val p = steps(9, 3700.0, "Phone", DeviceKind.PHONE); val e = steps(12, 900.0, "Watch", DeviceKind.WATCH)
        l.follow("import:x", from, until, listOf(w, p, e)); l.settleChanged()
        assertEquals(4900.0, l.table().days("steps")[today])
        l.follow("import:x", from, until, listOf(w.copy(value = 4100.0), p)); l.settleChanged()
        assertEquals(4100.0, l.table().days("steps")[today])
        assertEquals(1, l.withdraw(listOf("import:x")).let { it - 1 })
        assertTrue(l.table().days("steps").isEmpty())
        l.follow("import:x", from, until, listOf(w, p)); l.settleChanged()
        assertTrue(l.table().days("steps").isEmpty(), "what the person withdrew stays withdrawn")
    }

    @Test fun anotherOrderChangesThePastAndCanBeSeenFirst() {
        val l = sampled(30); val phone = SourceRules(order = listOf(DeviceKind.PHONE))
        val seen = l.preview(phone).single { it.key == "steps" }
        val before = l.table().days("steps").getValue(today.minusDays(1))
        assertTrue(seen.changed > 20)
        l.rules = phone
        assertTrue(l.table().days("steps").getValue(today.minusDays(1)) < before)
    }

    @Test fun aBrokenFileLeavesTheRecordAlone() {
        val file = zip(sampled(20)); val l = ledger()
        assertFailsWith<NotARecord> { l.restore(BytesIn(file.copyOf(file.size / 2))) }
        assertEquals(0L, l.analyse().readings); assertNotNull(l.analyse())
    }
}
