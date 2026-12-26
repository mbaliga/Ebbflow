package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** What every [RecordStore] must do. Run it against an empty store of your own. */
object StoreContract {
    private val zone = TimeZone.of("Asia/Kolkata")
    private val day = LocalDate(2026, 12, 1)
    private fun at(d: Int, h: Int) = day.plusDays(d).atMs(h, 0, zone)
    private fun of(key: String, d: Int, h: Int, v: Double, src: String = "import:t", res: Resolution = Resolution.SAMPLE, device: String? = null) =
        Observation.of(key, at(d, h), v, "x", res, src, zone.id, untilMs = at(d, h) + 60_000, device = device, app = device?.let { "app.$it" }, deviceKind = device?.let { DeviceKind.WATCH })

    fun check(s: RecordStore) {
        val d0 = day.toEpochDay()
        val steps = of("steps", 0, 9, 100.0, device = "Watch A"); val more = of("steps", 1, 9, 50.0, device = "Watch A")
        val a = of("screen.minutes", 0, 9, 10.0, "import:u"); val b = of("screen.minutes", 0, 10, 20.0, "import:u"); val period = of("screen.minutes", 0, 11, 500.0, "import:u", Resolution.PERIOD)
        val run = Observation.of("exercise.session:running", at(2, 7), 30.0, "min", Resolution.SESSION, "import:t", zone.id, untilMs = at(2, 7) + 1_800_000)
        s.insert(listOf(steps, more, a, b, period, run)); s.insert(listOf(steps.copy(value = 999.0)))
        assertEquals(listOf(100.0), s.between(d0, d0).filter { it.key == "steps" }.map { it.value }, "insert keeps what is there")
        assertEquals(d0..d0 + 2, s.span())
        assertEquals(listOf(steps, more, run).map { it.id }, s.body(d0, d0 + 2).map { it.id })
        assertEquals(setOf(d0, d0 + 1, d0 + 2), s.bodyDays().toSet())
        assertEquals("device:watch-a", s.bodySeen(d0, d0).single().ref.deviceId)
        val total = s.plainDays().single()
        assertEquals(listOf(30.0, 15.0), listOf(total.sum, total.mean))
        assertEquals(RecordStore.KeySource("screen.minutes", "import:u", 1), s.plainSources().single())
        assertEquals(2, s.plainReadings(listOf("screen.minutes", "none"), d0, d0).size)
        assertEquals(mapOf("import:t" to 3L, "import:u" to 3L), s.counts())
        assertEquals(at(0, 11), s.latestAt("import:u")); assertNull(s.latestAt("none"))

        val fixed = a.copy(id = "fixed", value = 12.0, supersedes = a.id)
        s.replace(listOf(b.copy(value = 25.0), fixed))
        assertEquals(37.0, s.plainDays().single().sum, "a newer reading takes the place of the one it supersedes")
        s.withdraw(listOf(fixed.id), 5, Reconcile.BY_SOURCE)
        assertEquals(listOf("fixed"), s.withdrawnAmong(listOf("fixed", b.id)))
        assertEquals(Reconcile.BY_SOURCE, s.between(d0, d0).single { it.id == "fixed" }.retractedBy)
        assertEquals(2, s.withdrawSource("import:t", 6).let { it - 1 }); assertEquals(0, s.withdrawSource("import:t", 7))
        assertEquals(emptyList(), s.body(d0, d0 + 2))
        assertEquals(3, s.resumeSource("import:t")); assertEquals(3, s.body(d0, d0 + 2).size, "a stopped source comes back whole"); assertEquals(0, s.resumeSource("import:t"))
        s.resumeSource("import:u"); assertEquals(listOf("fixed"), s.withdrawnAmong(listOf("fixed")), "what the source took back stays gone")

        assertFailsWith<IllegalStateException> { s.together { s.insert(listOf(of("water.ml", 0, 8, 250.0, "me"))); error("stop") } }
        assertNull(s.latestAt("me"), "nothing is left of work that failed")

        s.cover("import:u", listOf(d0, d0 + 1)); s.cover("import:u", listOf(d0 + 1, d0 + 2))
        assertEquals(setOf(d0, d0 + 1, d0 + 2), s.coverage().getValue("import:u").toSet())
        val told = Resolver(SourceOrder.of(listOf(steps))).day(listOf(steps), day).map { it.resolved }
        s.settle(listOf(d0), told); assertEquals(told, s.settled()); s.settle(listOf(d0), emptyList()); assertEquals(emptyList(), s.settled())
        s.putLabels(mapOf("k" to "One")); s.putLabels(mapOf("k" to "Two")); assertEquals(mapOf("k" to "Two"), s.labels())
        s.putText("n", "text"); assertEquals("text", s.text("n")); s.putText("n", null); assertNull(s.text("n"))
        val normals = listOf("weight.kg", "steps").map { SignalNormal(it, it, "kg", Category.ACTIVITY, DailyRollup.LAST, NormalStatus.OK, 28, 1.0, 70.0, 69.0, 71.0, 0.5) }
        fun file(id: String, at: String, over: String?) = BaselineFile(id = id, at = "${at}T10:00:00Z", ver = BaselineFile.Version("t"), window = BaselineFile.Window("2026-01-01", at, 28), minDays = 14, supersedes = over, signals = normals)
        s.keepBaseline(file("one", "2026-01-28", null)); s.keepBaseline(file("two", "2026-02-04", "one")); s.thinBaselines(listOf("weight.kg"))
        val thin = s.baselines(); assertEquals(listOf("2026-02-04", "2026-01-28"), thin.map { it.window.until }); assertEquals(true, thin.all { f -> f.signals.map { it.key } == listOf("steps") && f.id != "one" && f.id != "two" }); assertEquals(thin[1].id, thin[0].supersedes)
        s.dropBaselines(thin.map { it.id }); assertEquals(emptyList(), s.baselines())
        s.insert(listOf(of("weight.kg", 0, 8, 70.0, "import:t"))); assertEquals(1, s.drop(listOf("weight.kg"))); assertEquals(emptyList(), s.between(d0, d0 + 2).filter { it.key == "weight.kg" })
        s.clear(); assertNull(s.span()); assertEquals(emptyMap(), s.labels())
    }
}
