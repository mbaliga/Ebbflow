package ai.ebbflow.touch

import ai.ebbflow.touch.imports.CannotRead
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The core as the window sees it: questions in, answers out. */
class CoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = TimeZone.of("Asia/Kolkata")
    private var now = Instant.parse("2026-12-23T11:30:00Z") // five in the afternoon, a Wednesday
    private fun core(home: File = folder.newFolder()) = Core(home, File(home, "cache").apply { mkdirs() }, { zone }, { now })
    private fun Core.ask(op: String, args: String = "{}") = ask(op, Json.parseToJsonElement(args).jsonObject)
    private operator fun JsonElement.get(k: String) = jsonObject.getValue(k)
    private fun JsonElement.list(k: String) = this[k].jsonArray.toList()
    private val JsonElement.text get() = jsonPrimitive.content
    private fun refuses(code: String, f: () -> Unit) = try { f(); fail("expected $code") } catch (e: Exception) { assertEquals(code, Core.codeOf(e)) }

    /** Thirteen Wednesdays and the days between, a watch and a phone counting the same walks. */
    private fun table(): File = folder.newFile().apply { writeText(buildString {
        appendLine("signal,start,end,value,device,kind")
        for (i in 90 downTo 0) {
            val day = java.time.LocalDate.of(2026, 12, 23).minusDays(i.toLong())
            for (h in listOf(9, 18)) { appendLine("steps,${day}T%02d:00,${day}T%02d:30,${3000 + i * 10},Watch A,watch".format(h, h)); appendLine("steps,${day}T%02d:00,${day}T%02d:30,${2800 + i * 10},Phone B,phone".format(h, h)) }
            appendLine("hr.resting,${day}T07:00,${day}T07:00,${60 + i % 5},Watch A,watch")
        }
    }) }

    @Test fun `a file becomes a day in perspective, told by the watch`() = core().use { c ->
        assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean)
        val file = table().path
        assertEquals("table", c.ask("look", """{"file":"$file"}""")["kind"].text)
        assertTrue(c.ask("bring", """{"file":"$file"}""")["added"].jsonPrimitive.int > 400)
        assertEquals("the same file again adds nothing", 0, c.ask("bring", """{"file":"$file"}""")["added"].jsonPrimitive.int)
        val day = c.ask("day", """{"day":"2026-12-22"}""")
        val steps = day.list("signals").first { it["key"].text == "steps" }
        assertEquals(6020.0, steps["value"].jsonPrimitive.double, 1.0)
        assertEquals(12, steps["days"].list("days").size)
        assertEquals("Lowest of 13", steps["tag"].text)
        assertEquals(listOf("weekday", "week_part"), day.list("likes").map { it["id"].text })
        assertEquals("Weekdays", c.ask("day", """{"day":"2026-12-22","like":"week_part"}""").let { d -> d.list("likes").first { it["id"].text == d["like"].text }["label"].text })
        assertEquals(listOf("watch", "phone"), day["lines"].list("devices").map { it["kind"].text })
        assertEquals(1, day["lines"].list("overlaps").size.coerceAtMost(1))
        val signal = c.ask("signal", """{"key":"steps","day":"2026-12-22"}""")
        assertEquals(7, signal.list("weekdays").size); assertEquals(12, signal.list("days").size); assertEquals(24, signal.list("days")[0].list("hours").size)
        assertEquals(listOf("Watch A", "Phone B"), signal.list("sources").map { it["name"].text })
        // Today is compared up to this hour: only the morning walk has happened.
        assertEquals(17, c.ask("day")["hour"].jsonPrimitive.int)
    }

    @Test fun `another order is shown first and then kept`() = core().use { c ->
        c.ask("bring", """{"file":"${table().path}"}""")
        val rules = c.ask("sources")["rules"].jsonObject
        val phone = JsonObject(rules + ("order" to Json.parseToJsonElement("""["phone","watch"]""")))
        val seen = c.ask("preview", """{"rules":$phone}""").list("changes").first { it["label"].text == "Steps" }
        assertEquals(90, seen["days"].jsonPrimitive.int)
        assertEquals("nothing is kept by looking", rules, c.ask("sources")["rules"].jsonObject)
        c.ask("rules", """{"rules":$phone}""")
        assertEquals(5620.0, c.ask("day", """{"day":"2026-12-22"}""").list("signals").first { it["key"].text == "steps" }["value"].jsonPrimitive.double, 1.0)
    }

    @Test fun `habits are ticked, taken back and counted`() = core().use { c ->
        c.ask("habit", """{"label":"Stretch","how":"done","daysAWeek":4}""")
        fun stretch() = c.ask("habits").list("habits").single()
        val key = stretch()["key"].text
        val id = c.ask("log", """{"key":"$key"}""")["id"].text
        assertEquals(1.0, stretch()["value"].jsonPrimitive.double, 0.0); assertEquals(1, stretch()["week"].jsonPrimitive.int)
        c.ask("unlog", """{"id":"$id"}"""); assertEquals(0.0, stretch()["value"].jsonPrimitive.double, 0.0)
        c.ask("log", """{"key":"$key"}"""); assertEquals("ticked again after taking it back", 1.0, stretch()["value"].jsonPrimitive.double, 0.0)
        // Two days on, and nothing ticked since: nobody knows. With a tick on either side the day between is a no.
        now = Instant.parse("2026-12-24T05:00:00Z"); c.ask("hello"); now = Instant.parse("2026-12-25T05:00:00Z"); c.ask("hello")
        val grid = stretch().list("grid"); val at = stretch()["todayAt"].jsonPrimitive.int
        assertEquals("1.0", grid[at - 2].text); assertEquals("null", grid[at - 1].toString()); assertEquals("null", grid[at].toString())
        c.ask("log", """{"key":"$key"}"""); assertEquals("0.0", stretch().list("grid")[at - 1].text)
        c.ask("log", """{"key":"$key","day":"2026-12-24"}"""); assertEquals("1.0", stretch().list("grid")[at - 1].text)
        assertEquals(371, c.ask("year").list("days").size)
        refuses("future") { c.ask("log", """{"key":"$key","day":"2026-12-26"}""") }
        c.ask("habit.end", """{"id":"${stretch()["id"].text}"}"""); assertEquals(0, c.ask("habits").list("habits").size)
    }

    @Test fun `amounts add up and a scale takes the newest when asked to`() = core().use { c ->
        c.ask("habit", """{"label":"Water","key":"water.ml","how":"amount","step":250}""")
        c.ask("log", """{"key":"water.ml","value":250,"day":"2026-12-20"}"""); c.ask("log", """{"key":"water.ml","value":250,"day":"2026-12-20"}""")
        assertEquals("500 ml", c.ask("day", """{"day":"2026-12-20"}""").list("habits").single()["text"].text)
        c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}""")
        c.ask("log", """{"key":"mood","value":2,"instead":true}"""); now = Instant.parse("2026-12-23T11:31:00Z"); c.ask("log", """{"key":"mood","value":4,"instead":true}""")
        assertEquals(4.0, c.ask("habits").list("habits").first { it["key"].text == "mood" }["value"].jsonPrimitive.double, 0.0)
        assertTrue("logging it is a yes to a sensitive signal", c.ask("signals").list("sensitive").first { it["key"].text == "mood" }["on"].jsonPrimitive.boolean)
    }

    @Test fun `a locked backup opens on another phone and only with its passphrase`() {
        val file = core().use { a ->
            a.ask("bring", """{"file":"${table().path}"}"""); a.ask("habit", """{"label":"Stretch"}"""); a.ask("mark", """{"kind":"travel","from":"2026-12-01","until":"2026-12-03"}""")
            refuses("short") { a.ask("backup", """{"pass":"short"}""") }
            File(a.ask("backup", """{"pass":"correct horse battery"}""")["file"].text).copyTo(File(folder.newFolder(), "b.age"))
        }
        core().use { b ->
            assertEquals("locked", b.ask("look", """{"file":"$file"}""")["kind"].text)
            refuses("locked") { b.ask("bring", """{"file":"$file"}""") }
            refuses("pass") { b.ask("bring", """{"file":"$file","pass":"wrong horse battery"}""") }
            assertTrue(b.ask("hello")["empty"].jsonPrimitive.boolean)
            b.ask("bring", """{"file":"$file","pass":"correct horse battery"}""")
            assertEquals("Stretch", b.ask("habits").list("habits").single()["label"].text)
            assertEquals("Travel", b.ask("day", """{"day":"2026-12-02"}""").list("marks").single()["label"].text)
            assertEquals(6020.0, b.ask("day", """{"day":"2026-12-22"}""").list("signals").first { it["key"].text == "steps" }["value"].jsonPrimitive.double, 1.0)
            val cut = File(folder.newFolder(), "cut.age").apply { writeBytes(file.readBytes().copyOf((file.length() / 2).toInt())) }
            refuses("damaged") { b.ask("bring", """{"file":"$cut","pass":"correct horse battery"}""") }
        }
    }

    @Test fun `the sample never touches the record`() {
        val home = folder.newFolder()
        core(home).use { c ->
            c.ask("habit", """{"label":"Mine"}"""); c.ask("sample", """{"on":true}""")
            assertTrue(c.ask("day").list("signals").size > 10)
            assertTrue(c.ask("links").list("links").isNotEmpty()); assertTrue(c.ask("graph", """{"sources":true}""").list("nodes").any { it["kind"].text == "source" })
            val l = c.ask("links").list("links")[0]
            val link = c.ask("link", """{"a":${l["a"]},"b":${l["b"]},"lag":${l["lag"]}}"""); assertEquals(3, link.list("groups").size); assertEquals(listOf("Recorded", "Moves together", "Holds up", "Predicts", "Likely cause"), link.list("climbs").map { it["label"].text })
            c.ask("word", """{"a":${l["a"]},"b":${l["b"]},"say":"forget"}""")
            assertFalse(c.ask("links").list("links").any { it["a"] == l["a"] && it["b"] == l["b"] }); assertEquals(1, c.ask("links").list("aside").size)
            refuses("sample") { c.ask("export") }
            c.ask("sample", """{"on":false}"""); assertEquals("Mine", c.ask("habits").list("habits").single()["label"].text)
        }
        assertFalse(File(home, "sample.db").exists())
    }

    @Test fun `a source taken out can be put back, or brought in again`() = core().use { c ->
        val file = table().path; c.ask("bring", """{"file":"$file"}""")
        fun days() = c.ask("day", """{"day":"2026-12-22"}""").list("signals").size
        c.ask("remove", """{"src":"import:table"}"""); assertEquals(0, days())
        c.ask("putback", """{"src":"import:table"}"""); assertEquals(2, days())
        c.ask("remove", """{"src":"import:table"}"""); c.ask("bring", """{"file":"$file"}"""); assertEquals(2, days())
        assertEquals(2, c.ask("weeks").list("signals").size); assertEquals(371, c.ask("year", """{"key":"steps"}""").list("days").size)
        val g = c.ask("graph"); assertEquals(listOf("Now", "Nov", "Oct"), g.list("months").map { it["label"].text })
val old = c.ask("graph", """{"month":${g.list("months")[1]["id"]}}"""); assertEquals("a month back opens on the same thing", g.jsonObject["main"], old.jsonObject["main"])
    }

    @Test fun `the graph is a river of one thing, and every stream can be read, gone to and turned`() = core().use { c ->
        c.ask("sample", """{"on":true}""")
        fun river(q: String = "{}") = c.ask("graph", q).jsonObject
        fun streams(g: JsonObject) = g.getValue("river").list("streams")
        val g = river(); val main = g.getValue("main").jsonObject["id"]!!.text; assertEquals(main, g.list("names")[0]["id"].text); assertTrue(streams(g).isNotEmpty()); assertEquals("names only until asked", 0, g.list("joined").size)
        assertTrue(streams(g).all { it["aloud"].text.isNotBlank() && it.jsonObject.getValue("left").jsonArray.size == it.jsonObject.getValue("right").jsonArray.size })
        // Every link is listed once: with the main thing, or as another.
        val on = river("""{"main":"$main","lit":true}"""); fun pair(l: JsonElement) = l["a"].text to l["b"].text
        val with = on.list("joined").mapNotNull { it.jsonObject["link"] }.map(::pair) + on.list("parts").map(::pair); val rest = on.list("links").map(::pair); assertTrue(with.isNotEmpty()); assertEquals(0, with.intersect(rest.toSet()).size); assertTrue(rest.none { main in listOf(it.first, it.second) })
        assertEquals(c.ask("links").list("links").map(::pair).toSet(), (with + rest).toSet()); assertEquals(c.ask("links").list("links").size, g.list("links").size)
        for (n in g.list("nodes").map { it["id"].text }) { val r = river("""{"main":"$n","lit":true}"""); val every = r.list("joined").mapNotNull { it.jsonObject["link"] }.map(::pair) + r.list("parts").map(::pair) + r.list("links").map(::pair); assertEquals("twice at $n", every.distinct().size, every.size) }
        val next = streams(g).first { it["more"].text == "0" }["id"].text; assertTrue("the way back is a stream too", streams(river("""{"main":"$next"}""")).any { it["id"].text == main || it["more"].text != "0" })
        // Months gone by hold no numbers.
        val old = river("""{"main":"$main","month":${g.list("months")[2]["id"]}}"""); assertTrue(streams(old).none { "does" in it.jsonObject }); assertTrue("links" !in old)
        // Large text shows fewer, never none, and a turn brings the others.
        val large = """"main":"$main","type":"1.5""""; val a = streams(river("{$large}")); val b = streams(river("""{$large,"turn.in":"1","turn.out":"1","turn.beside":"1"}""")); assertTrue(a.size <= streams(g).size); if (a.any { it["more"].text != "0" }) assertFalse(a.map { it["id"] } == b.map { it["id"] })
        val told = river("""{"sources":true}"""); assertTrue(streams(told).all { "ring" in it["label"].text || "phone" in it["label"].text }); assertTrue(told.list("others").isNotEmpty()); assertTrue(told.list("joined").any { it["word"].text.startsWith("Leads") })
        assertEquals("gone, so it opens where it always does", main, river("""{"main":"nothing"}""").getValue("main").jsonObject["id"]!!.text)
    }

    @Test fun `a link that was put away runs in no river, and comes back`() = core().use { c ->
        c.ask("sample", """{"on":true}""")
        fun joined(x: String, y: String) = c.ask("graph", """{"main":"$x","lit":true}""").let { g -> (g.list("joined").mapNotNull { it.jsonObject["link"] } + g.list("parts") + g.list("links")).any { it["a"].text == x && it["b"].text == y } to g.jsonObject.getValue("river").list("streams").any { it["id"].text == y } }
        for (say in listOf("no", "forget")) { val l = c.ask("links").list("links").first { l -> joined(l["a"].text, l["b"].text) == (true to true) }; val x = l["a"].text; val y = l["b"].text
            c.ask("word", """{"a":"$x","b":"$y","say":"$say"}"""); assertEquals("$say $x $y", false to false, joined(x, y)); c.ask("word", """{"a":"$x","b":"$y"}"""); assertEquals(true to true, joined(x, y)) }
    }

    @Test fun `a signal that is off or hidden is not in the river`() = core().use { c ->
        c.ask("sample", """{"on":true}"""); fun all() = c.ask("graph").let { g -> (g.list("nodes") + g.list("names")).map { it["id"].text } + g.jsonObject.getValue("river").list("streams").map { it["id"].text } }
        val key = c.ask("graph").jsonObject.getValue("river").list("streams").first { it["more"].text == "0" && !it["id"].text.contains(":") }["id"].text; assertTrue(key in all())
        c.ask("hide", """{"key":"$key","on":true}"""); assertFalse(key in all()); c.ask("hide", """{"key":"$key","on":false}"""); assertTrue(key in all())
    }

    @Test fun `a habit seen in the days can be kept or turned down`() = core().use { c ->
        c.ask("bring", """{"file":"${table().path}"}""")
        val found = c.ask("habits").list("found"); assertEquals(listOf("Every day"), found.map { it["days"].text }.distinct()); assertEquals(2, found.size)
        c.ask("found", """{"id":${found[0]["id"]},"keep":true}"""); c.ask("found", """{"id":${found[1]["id"]}}""")
        val now = c.ask("habits"); assertEquals(0, now.list("found").size); assertEquals("automatic", now.list("habits").single()["how"].text)
    }

    @Test fun `yesterday's answer can be given the next morning, and a signal that is off hides its test`() = core().use { c ->
        val id = c.ask("test.new", """{"change":"Evening walk","result":"mood","days":28}""")["id"].text; fun view() = c.ask("test", """{"id":"$id"}""").jsonObject
        refuses("gone") { view() }; c.ask("select", """{"key":"mood","on":true}""")
        now = Instant.parse("2026-12-24T06:00:00Z"); c.ask("hello"); assertTrue("today" in view()); assertFalse("late" in view())
        now = Instant.parse("2026-12-25T06:00:00Z"); c.ask("hello"); assertEquals("2026-12-24", view().getValue("lateDay").text); assertFalse("did" in view())
        c.ask("test.did", """{"id":"$id","did":true,"day":"2026-12-24"}"""); assertFalse("late" in view()); assertFalse("today is still to answer", "did" in view())
        c.ask("select", """{"key":"mood","on":false}"""); refuses("gone") { view() }; assertEquals(0, c.ask("habits").list("tests").size)
        c.ask("select", """{"key":"mood","on":true}"""); assertFalse("back, with its answer", "late" in view()); now = Instant.parse("2026-12-23T11:30:00Z")
    }

    @Test fun `no page of the file keeps a copy of what was deleted`() {
        // Pages are split and joined as readings come and go; only a record of some size shows it.
        for (seed in 1..4) { val home = folder.newFolder(); val r = java.util.Random(seed.toLong()); val keys = listOf("mood", "weight.kg", "alcohol.drinks")
            core(home).use { c -> keys.forEach { c.ask("habit", """{"label":"$it","key":"$it"}""") }; c.ask("habit", """{"label":"Tea"}""")
                for (i in 60 downTo 0) (keys + "habit.tea").forEach { k -> if (r.nextInt(3) > 0) c.ask("log", """{"key":"$k","day":"${java.time.LocalDate.of(2026, 12, 23).minusDays(i.toLong())}","value":2}""") }
                keys.forEach { k -> c.ask("select", """{"key":"$k","on":false}"""); c.ask("drop", """{"key":"$k"}"""); assertFalse(k, home.listFiles()!!.filter { it.name.startsWith("record.db") }.any { k in it.readText(Charsets.ISO_8859_1) }) } } }
    }

    private fun csv(name: String, rows: List<String>) = File(folder.newFolder(), name).apply { writeText("signal,start,end,value,device,kind\n" + rows.joinToString("\n")) }
    @Test fun `an older file, or a clock that was ahead, doesn't change how far today was read`() {
        fun day(i: Int) = java.time.LocalDate.of(2026, 12, 23).minusDays(i.toLong())
        fun row(i: Int, h: String, v: Int) = "mindful.minutes,${day(i)}T$h:00,${day(i)}T$h:15,$v,W,watch"
        core().use { c -> c.ask("bring", """{"file":"${csv("new.csv", (60 downTo 1).flatMap { listOf(row(it, "08", 10 + it % 3), row(it, "12", 10), row(it, "21", 10)) } + row(0, "08", 1) + row(0, "16", 1))}"}""")
            fun said() = c.ask("day")["headline"].text
            val was = said(); assertTrue(was, was.startsWith("Low")); c.ask("bring", """{"file":"${csv("old.csv", listOf(row(200, "08", 80)))}"}"""); assertEquals(was, said()) }
        core().use { c -> val t = now.toEpochMilliseconds(); val h = 3_600_000L; val was = now
            for (i in 40 downTo 1) { val x = t - i * 24 * h; now = Instant.fromEpochMilliseconds(x + 4 * h); c.ask("steps", """{"from":${x - 8 * h},"until":${x - 7 * h},"n":${3000 + i * 7}}"""); c.ask("steps", """{"from":${x - 2 * h},"until":${x - h},"n":3000}""") }
            now = was; c.ask("steps", """{"from":${t - 2 * h},"until":$t,"n":100}"""); val few = c.ask("day")["headline"].text; assertTrue(few, "steps" in few.lowercase())
            now = Instant.fromEpochMilliseconds(t + 14 * h); c.ask("steps", """{"from":${t + 13 * h},"until":${t + 14 * h},"n":10}""")
            now = Instant.fromEpochMilliseconds(t + 600_000); c.ask("steps", """{"from":$t,"until":${t + 600_000},"n":10}"""); assertEquals(few, c.ask("day")["headline"].text); now = was }
    }

    @Test fun `what another phone's source said about something off is left out and named, and a source goes with all of its readings`() {
        val made = File(folder.newFolder(), "s.db"); val zip = File(folder.newFolder(), "a.zip"); val src = "import:healthconnect"; val t = now.toEpochMilliseconds()
        SqliteStore(made).use { s -> val l = ai.ebbflow.rhythm.Ledger(s, "android", { zone }, { now }); l.change { it.copy(open = setOf("weight.kg")) }
            fun o(k: String, i: Int, u: String) = ai.ebbflow.rhythm.Observation.of(k, t - i * 86_400_000L, 70.0, u, ai.ebbflow.rhythm.Resolution.SAMPLE, src, zone.id, algo = "x", device = "Scale Z")
            l.add((1..9).map { o("weight.kg", it, "kg") } + (1..9).map { o("steps", it, "count") }); val gone = (20..25).map { o("steps", it, "count") }; l.add(gone); s.withdraw(gone.map { it.id }, t, ai.ebbflow.rhythm.Reconcile.BY_SOURCE); l.settleAll()
            zip.outputStream().use { f -> ai.ebbflow.rhythm.ZipSink(f).use { l.export(it, locked = true) } } }
        val home = folder.newFolder()
        core(home).use { c -> c.ask("habit", """{"label":"Tea"}"""); val r = c.ask("bring", """{"file":"$zip"}"""); assertEquals(listOf("Weight"), r.list("left").map { it.text }); assertEquals(0, r.list("kept").size)
            c.ask("select", """{"key":"weight.kg","on":true}"""); assertEquals(0, c.ask("bring", """{"file":"$zip"}""").list("left").size); c.ask("select", """{"key":"weight.kg","on":false}""")
            assertEquals(listOf("Weight"), c.ask("backup", """{"pass":"correct horse battery"}""").list("left").map { it.text }); assertEquals(9, c.sensitive("weight.kg")["kept"].jsonPrimitive.int)
            c.ask("remove", """{"src":"$src"}"""); c.ask("forget", """{"src":"$src"}""") }
        SqliteStore(File(home, "record.db")).use { s -> assertEquals(0, s.held("steps")) }; assertFalse("Scale Z" in File(home, "record.db").readText(Charsets.ISO_8859_1))
    }

    @Test fun `a habit joined to another shows its days, and a word typed in turns nothing sensitive on`() = core().use { c ->
        c.ask("habit", """{"label":"Tea"}"""); c.ask("habit", """{"label":"Green tea"}"""); c.ask("join", """{"key":"habit.green-tea","to":"habit.tea"}"""); c.ask("log", """{"key":"habit.green-tea"}""")
        assertEquals(listOf("1.0", "1.0"), c.ask("habits").list("habits").map { it["value"].text }); assertEquals(listOf("1", "1"), c.ask("habits").list("habits").map { it["week"].text })
        c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); c.ask("habit.end", """{"id":"h-mood"}"""); c.ask("select", """{"key":"mood","on":false}""")
        assertEquals("a habit alone can be deleted too", 0, c.sensitive("mood")["kept"].jsonPrimitive.int); c.ask("habit", """{"label":"Mood","how":"done"}"""); assertFalse(c.sensitive("mood")["on"].jsonPrimitive.boolean)
        c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); assertTrue(c.sensitive("mood")["on"].jsonPrimitive.boolean); assertEquals("the one from before", 1, c.ask("habits").list("habits").count { it["key"].text == "mood" })
        c.ask("select", """{"key":"mood","on":false}"""); c.ask("drop", """{"key":"mood"}"""); assertFalse("kept" in c.sensitive("mood").jsonObject); refuses("off") { c.ask("signal", """{"key":"mood"}""") }
    }

    private fun day(i: Int) = java.time.LocalDate.of(2026, 12, 23).minusDays(i.toLong()).toString()
    @Test fun `days a signal was off are no days without`() = core().use { c -> val was = now; fun at(i: Int) { now = was - (i * 24).hours; c.ask("hello") }
        at(40); c.ask("habit", """{"label":"Tea"}"""); c.ask("habit", """{"label":"Smoking","key":"smoking.count","how":"amount"}""")
        for (i in 40 downTo 0) { at(i); c.ask("log", """{"key":"habit.tea"}"""); if (i == 25) c.ask("select", """{"key":"smoking.count","on":false}"""); if (i == 5) c.ask("select", """{"key":"smoking.count","on":true}"""); if (i > 25 || i in 3..5) c.ask("log", """{"key":"smoking.count","value":10}""") }
        val h = c.ask("habits").list("habits").single { it["label"].text == "Smoking" }; val grid = h.list("grid"); val t = h["todayAt"].jsonPrimitive.int
        assertEquals("before", "10.0", grid[t - 30].text); for (i in 6..25) assertEquals("off, $i days ago", "null", grid[t - i].toString()); assertEquals("since", "0.0", grid[t - 1].text); assertEquals("8", h["seen28"].text)
        now = was + 48.hours; c.ask("select", """{"key":"smoking.count","on":false}"""); val file = File(c.ask("backup", """{"pass":"correct horse battery"}""")["file"].text).copyTo(File(folder.newFolder(), "b.age")); now = was + 240.hours
        core().use { b -> b.ask("bring", """{"file":"$file","pass":"correct horse battery"}"""); b.ask("select", """{"key":"smoking.count","on":true}"""); b.ask("log", """{"key":"habit.tea"}"""); val x = b.ask("habits").list("habits").single { it["label"].text == "Smoking" }; val at = x["todayAt"].jsonPrimitive.int; assertEquals("null", x.list("grid")[at - 5].toString()); assertEquals("10.0", x.list("grid")[at - 13].text) }
        now = was; c.ask("select", """{"key":"smoking.count","on":true}""")
        c.ask("select", """{"key":"smoking.count","on":false}"""); c.ask("select", """{"key":"smoking.count","on":true}"""); assertEquals("off and on in one day changes nothing", "8", c.ask("habits").list("habits").single { it["label"].text == "Smoking" }["seen28"].text)
    }

    @Test fun `what was joined and is off tells nothing, and nothing typed for it stands under the other`() = core().use { c ->
        c.ask("habit", """{"label":"Cigarettes","how":"amount"}"""); c.ask("habit", """{"label":"Smoking","key":"smoking.count","how":"amount"}"""); val own = c.ask("habits").list("habits").first { it["label"].text == "Cigarettes" }["key"].text
        fun shown() = c.ask("habits").list("habits").map { it["value"].text }
        assertFalse("not offered", "smoking" in c.ask("thing", """{"key":"$own"}""").toString())
        for ((key, to) in listOf(own to "smoking.count", "smoking.count" to own)) {
            c.ask("join", """{"key":"$key","to":"$to"}"""); c.ask("log", """{"key":"$own","value":2}"""); c.ask("log", """{"key":"smoking.count","value":7}"""); c.ask("log", """{"key":"smoking.count","value":9,"day":"${day(1)}"}""")
            c.ask("select", """{"key":"smoking.count","on":false}"""); assertEquals(listOf("2.0"), shown()); assertEquals(1, c.sensitive("smoking.count")["kept"].jsonPrimitive.int / 2)
            val out = zipped(File(c.ask("export")["file"].text)); assertFalse("smoking" in out); assertTrue(own in out); assertFalse("9.0" in out)
            c.ask("select", """{"key":"smoking.count","on":true}"""); assertEquals("joined again", 1, c.ask("thing", """{"key":"$to"}""").list("joined").size)
            c.ask("clear", """{"key":"$own"}"""); c.ask("join", """{"key":"$key"}""")
        }
        c.ask("log", """{"key":"$own","value":2}"""); c.ask("join", """{"key":"$own","to":"smoking.count"}"""); c.ask("select", """{"key":"smoking.count","on":false}"""); c.ask("drop", """{"key":"smoking.count"}"""); assertEquals("its own days stay", listOf("2.0"), shown())
    }

    @Test fun `the last of two that were one takes all of their days along`() { for (first in listOf("tea", "green-tea")) { val home = folder.newFolder(); core(home).use { c ->
        listOf("Tea", "Green tea").forEach { c.ask("habit", """{"label":"$it"}""") }; c.ask("log", """{"key":"habit.tea","day":"${day(3)}"}"""); c.ask("log", """{"key":"habit.green-tea","day":"${day(2)}"}"""); c.ask("join", """{"key":"habit.green-tea","to":"habit.tea"}""")
        c.ask("habit.end", """{"id":"h-$first"}"""); c.ask("habit.forget", """{"id":"h-$first"}"""); c.ask("habit", """{"label":"${if (first == "tea") "Tea" else "Green tea"}"}"""); val new = c.ask("habits").list("habits").first { it["id"].text !in listOf("h-tea", "h-green-tea") || it["of28"].text == "0" }; assertEquals("a new one starts empty", "0", new["of28"].text)
        listOf(new["id"].text, "h-tea", "h-green-tea").distinct().forEach { id -> runCatching { c.ask("habit.end", """{"id":"$id"}"""); c.ask("habit.forget", """{"id":"$id"}""") } }
        assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean) }; SqliteStore(File(home, "record.db")).use { s -> assertEquals(0, s.held("habit.tea") + s.held("habit.green-tea")) } } }

    @Test fun `ready-made habits that were one go for good too, and a split brings nothing deleted back`() = core().use { c ->
        c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); c.ask("habit", """{"label":"Stress","key":"stress.felt","how":"scale"}"""); c.ask("log", """{"key":"mood","value":4,"day":"${day(2)}"}"""); c.ask("log", """{"key":"stress.felt","value":2,"day":"${day(1)}"}""")
        c.ask("join", """{"key":"mood","to":"stress.felt"}"""); val ids = c.ask("habits").list("habits").map { it["id"].text }
        c.ask("habit.end", """{"id":"${ids[0]}"}"""); c.ask("habit.forget", """{"id":"${ids[0]}"}"""); assertEquals("its day is the other's", "4.0", c.ask("habit.on", """{"id":"${ids[1]}","day":"${day(2)}"}""")["value"].text)
        assertEquals(0, c.ask("thing", """{"key":"stress.felt"}""").list("joined").size); c.ask("habit.end", """{"id":"${ids[1]}"}"""); c.ask("habit.forget", """{"id":"${ids[1]}"}"""); assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean)
    }

    @Test fun `an amount goes where its day counts, whichever was first`() = core().use { c -> fun values() = c.ask("habits").list("habits").map { it["value"].text }
        listOf("Soda", "Cola", "Ran").forEach { c.ask("habit", """{"label":"$it","how":"${if (it == "Ran") "done" else "amount"}"}""") }; c.ask("log", """{"key":"habit.soda","value":1}"""); now = now + 1.hours; c.ask("log", """{"key":"habit.cola","value":1}""")
        assertFalse("a tick is not offered", "habit.ran" in c.ask("thing", """{"key":"habit.soda"}""").toString()); c.ask("join", """{"key":"habit.soda","to":"habit.cola"}""")
        c.ask("log", """{"key":"habit.cola","value":1}"""); assertEquals(listOf("2.0", "2.0"), values().take(2)); c.ask("log", """{"key":"habit.soda","value":1}"""); assertEquals(listOf("3.0", "3.0"), values().take(2)); now = now - 1.hours
    }

    @Test fun `days off on one of two phones stay unknown after a restore`() { val was = now; fun at(i: Int) { now = was - (i * 24).hours }
        fun made(off: Boolean) = core().use { a -> at(40); a.ask("habit", """{"label":"Tea"}"""); a.ask("habit", """{"label":"Smoking","key":"smoking.count","how":"amount"}""")
            for (i in 40 downTo 20) { at(i); a.ask("log", """{"key":"habit.tea"}"""); if (i > 30) a.ask("log", """{"key":"smoking.count","value":9}""") else if (i == 30 && off) a.ask("select", """{"key":"smoking.count","on":false}""") }
            File(a.ask("backup", """{"pass":"correct horse battery"}""")["file"].text).copyTo(File(folder.newFolder(), "b.age")) }
        for (off in listOf(true, false)) { val file = made(off); core().use { b -> at(5); b.ask("habit", """{"label":"Tea"}"""); if (off) b.ask("habit", """{"label":"Smoking","key":"smoking.count","how":"amount"}""")
            for (i in 5 downTo 0) { at(i); b.ask("log", """{"key":"habit.tea"}""") }; b.ask("bring", """{"file":"$file","pass":"correct horse battery"}"""); if (!off) b.ask("select", """{"key":"smoking.count","on":true}""")
            val h = b.ask("habits").list("habits").single { it["label"].text == "Smoking" }; val g = h.list("grid"); val t = h["todayAt"].jsonPrimitive.int
            assertEquals("9.0", g[t - 35].text); assertEquals("off there or unread here", "null", g[t - 15].toString()); assertEquals("known up to the day of the backup: $off", if (off) "null" else "0.0", g[t - 25].toString()) } }
        now = was }

    @Test fun `a found habit beside a typed one replaces nothing, and a habit that goes leaves tests of something else`() { val home = folder.newFolder(); core(home).use { c ->
        c.ask("habit", """{"label":"Reading","key":"reading.minutes","how":"amount","step":15}"""); c.ask("habit", """{"label":"Reading","key":"reading.minutes","how":"automatic","id":"found-x"}""")
        repeat(2) { c.ask("log", """{"key":"reading.minutes","value":15}"""); now = now + 1.hours }; assertEquals("30.0", c.ask("habits").list("habits").first()["value"].text); now = now - 2.hours
        c.ask("habit", """{"label":"Coffee","key":"caffeine.mg","how":"amount"}"""); c.ask("test.new", """{"change":"No caffeine late","from":"caffeine.mg","result":"reading.minutes"}"""); c.ask("test.new", """{"change":"Walk","result":"caffeine.mg"}""")
        val id = c.ask("habits").list("habits").single { it["label"].text == "Coffee" }["id"].text; c.ask("habit.end", """{"id":"$id"}"""); c.ask("habit.forget", """{"id":"$id"}"""); assertEquals(listOf("No caffeine late"), c.ask("habits").list("tests").map { it["title"].text })
        c.ask("bring", """{"file":"${table().path}"}"""); c.ask("remove", """{"src":"import:table"}"""); c.ask("forget", """{"src":"import:table"}""") }
        assertFalse("import:table" in File(home, "record.db").readText(Charsets.ISO_8859_1))
    }

    @Test fun `days that were handed over stay when the old habit is made anew or brought back`() = core().use { c -> val stop = """{"id":"h-green-tea"}"""
        listOf("Tea", "Green tea").forEach { c.ask("habit", """{"label":"$it"}""") }; c.ask("log", """{"key":"habit.green-tea","day":"${day(2)}"}"""); val file = File(c.ask("export")["file"].text).copyTo(File(folder.newFolder(), "x.zip"))
        c.ask("join", """{"key":"habit.green-tea","to":"habit.tea"}"""); c.ask("habit.end", stop); c.ask("habit.forget", stop); c.ask("bring", """{"file":"$file"}""")
        assertEquals("both have their day", listOf("1.0", "1.0"), listOf("h-tea", "h-green-tea").map { c.ask("habit.on", """{"id":"$it","day":"${day(2)}"}""")["value"].text })
    }

    @Test fun `a found walk is done on the days of that walk only`() = core().use { c ->
        fun rows(i: Int) = listOfNotNull("steps,${day(i)}T07:30,${day(i)}T08:00,3000,W,watch".takeIf { i > 14 }, "steps,${day(i)}T13:00,${day(i)}T13:20,900,W,watch")
        c.ask("bring", """{"file":"${csv("a.csv", (70 downTo 15).flatMap(::rows))}"}"""); now = now - (15 * 24).hours
        val f = c.ask("habits").list("found").first { "07:" in it["label"].text }; c.ask("found", """{"id":"${f["id"].text}","keep":true}"""); now = now + (15 * 24).hours
        c.ask("bring", """{"file":"${csv("b.csv", (14 downTo 1).flatMap(::rows))}"}"""); val h = c.ask("habits").list("habits").single(); assertTrue(h["label"].text, "07:" in h["label"].text)
        assertEquals("14", h["of28"].text); assertEquals("28", h["seen28"].text); val t = h["todayAt"].jsonPrimitive.int; assertEquals("0.0", h.list("grid")[t - 3].text); assertEquals("1.0", h.list("grid")[t - 20].text)
        assertEquals("", c.ask("habit.on", """{"id":"${h["id"].text}","day":"${day(20)}"}""")["text"].text)
    }

    @Test fun `added again to be counted another way is another habit, and days not done go along to the other`() = core().use { c -> val was = now
        now = was - (20 * 24).hours; c.ask("habit", """{"label":"Headache","how":"done"}"""); c.ask("habit", """{"label":"Run"}"""); for (i in 20 downTo 0 step 2) { now = was - (i * 24).hours; if (i == 4) c.ask("habit", """{"label":"Running"}"""); c.ask("log", """{"key":"habit.headache"}"""); if (i % 4 == 0) c.ask("log", """{"key":"habit.run"}""") }
        val run = c.ask("habits").list("habits").single { it["label"].text == "Run" }; c.ask("join", """{"key":"habit.run","to":"habit.running"}"""); c.ask("habit.end", """{"id":"h-run"}"""); c.ask("habit.forget", """{"id":"h-run"}""")
        val on = c.ask("habits").list("habits").single { it["label"].text == "Running" }; assertEquals(listOf(run["of28"].text, run["seen28"].text), listOf(on["of28"].text, on["seen28"].text)); assertTrue(on["of28"].text != on["seen28"].text)
        c.ask("habit.end", """{"id":"h-headache"}"""); c.ask("habit", """{"label":"Headache","how":"scale"}"""); val x = c.ask("habits"); assertEquals("habit.headache-2", x.list("habits").single { it["label"].text == "Headache" }["key"].text); assertEquals("h-headache", x.list("ended").single()["id"].text)
        now = was }

    @Test fun `a device left out for one signal can be used again, until its file is taken out`() = core().use { c -> c.ask("bring", """{"file":"${table().path}"}""")
        fun steps() = c.ask("sources").list("shared").firstOrNull { it["key"].text == "steps" }
        val w = c.ask("sources").list("devices").first { it["name"].text == "Watch A" }["id"].text; val both = steps()!!.list("devices").map { it.text }.toSet(); assertEquals(2, both.size)
        val rules = c.ask("sources")["rules"].jsonObject; c.ask("rules", """{"rules":${JsonObject(rules + ("measures" to Json.parseToJsonElement("""{"steps":{"first":[],"overlap":"lead","left_out":["$w"]}}""")))}}""")
        assertEquals(both, steps()!!.list("devices").map { it.text }.toSet()); c.ask("remove", """{"src":"import:table"}"""); assertEquals(null, steps())
    }

    @Test fun `a link with another reason stays in sight, and one that can't be is set aside`() = core().use { c -> c.ask("sample", """{"on":true}"""); fun ids(k: String): List<Pair<String, String>> = c.ask("links").list(k).map { it["a"].text to it["b"].text }
        val (a, b) = ids("links").first(); c.ask("word", """{"a":"$a","b":"$b","say":"reason","reason":"training"}"""); assertTrue(a to b in ids("links") + ids("explained"))
        c.ask("word", """{"a":"$a","b":"$b","say":"no"}"""); assertFalse(a to b in ids("links") + ids("explained")); assertTrue(a to b in ids("aside"))
        assertTrue("habits have a year too", "habit.evening-walk" in c.ask("year").list("keys").map { it["id"].text })
    }

    @Test fun `a file that ends in the middle of a walk takes nothing back`() { val t = now.toEpochMilliseconds(); val q = 900_000L
        fun o(at: Int, v: Double, src: String) = ai.ebbflow.rhythm.Observation.of("steps", t + at * q, v, "count", ai.ebbflow.rhythm.Resolution.SAMPLE, src, zone.id, untilMs = t + (at + 1) * q, algo = "x")
        for ((src, kept) in listOf("import:gadgetbridge" to 1, "import:table" to 2)) SqliteStore(File(folder.newFolder(), "g.db")).use { s -> s.insert(listOf(o(0, 500.0, src), o(1, 800.0, src), o(9, 100.0, src)))
            assertEquals("older, cut off", kept, s.grown(listOf(o(0, 500.0, src), o(1, 300.0, src))).size); assertEquals("newer", 3, s.grown(listOf(o(0, 400.0, src), o(1, 900.0, src), o(9, 120.0, src))).size) }
    }

    @Test fun `the names of apps go with what told of them`() { val home = folder.newFolder(); val made = File(folder.newFolder(), "s.db"); val zip = File(folder.newFolder(), "a.zip"); val src = "import:usage"; val app = "app.minutes.org.example.notes"; val t = now.toEpochMilliseconds()
        SqliteStore(made).use { s -> val l = ai.ebbflow.rhythm.Ledger(s, "android", { zone }, { now }); l.add((1..9).map { ai.ebbflow.rhythm.Observation.of(app, t - it * 86_400_000L, 20.0, "min", ai.ebbflow.rhythm.Resolution.DAY, src, zone.id, algo = "x") }, mapOf(app to "Private Notes")); l.settleAll()
            zip.outputStream().use { f -> ai.ebbflow.rhythm.ZipSink(f).use { l.export(it, locked = true) } } }
        core(home).use { c -> c.ask("bring", """{"file":"$zip"}"""); c.ask("rename", """{"key":"$app","name":"ZZnotes"}"""); c.ask("remove", """{"src":"$src"}"""); c.ask("forget", """{"src":"$src"}""") }
        val raw = File(home, "record.db").readText(Charsets.ISO_8859_1); for (w in listOf("org.example", "Private Notes", "ZZnotes", "import:usage", "touch.unwiped")) assertFalse(w, w in raw)
    }

    @Test fun `a table that was put right counts, and undo brings back only what was just taken out`() = core().use { c -> fun row(i: Int, v: Int) = "steps,${day(i)}T09:00,${day(i)}T09:30,$v,W,watch"
        fun n(i: Int) = c.ask("day", """{"day":"${day(i)}"}""").list("signals").firstOrNull { it["key"].text == "steps" }?.jsonObject?.let { it["value"] as? kotlinx.serialization.json.JsonPrimitive }?.double
        c.ask("bring", """{"file":"${csv("a.csv", listOf(row(3, 50000), row(1, 4000)))}"}"""); c.ask("bring", """{"file":"${csv("b.csv", listOf(row(3, 5000)))}"}"""); assertEquals(5000.0, n(3)!!, 1.0)
        c.ask("remove", """{"src":"import:table"}"""); c.ask("bring", """{"file":"${csv("c.csv", listOf(row(2, 6000)))}"}"""); assertEquals(null, n(3)); now = now + 1.hours; c.ask("remove", """{"src":"import:table"}"""); assertEquals(null, n(2)); c.ask("undo"); assertEquals(6000.0, n(2)!!, 1.0); assertEquals("taken out before", null, n(3)); now = now - 1.hours
        c.ask("bring", """{"file":"${csv("d.csv", listOf(row(3, 5000), row(1, 4000)))}"}"""); assertEquals(0, c.ask("sources").list("out").size); assertEquals(5000.0, n(3)!!, 1.0)
    }

    @Test fun `two habits that are one are ticked, added to and taken back from either`() = core().use { c -> fun row(l: String) = c.ask("habits").list("habits").single { it["label"].text == l }
        listOf("Tea", "Green tea").forEach { c.ask("habit", """{"label":"$it"}""") }; c.ask("join", """{"key":"habit.green-tea","to":"habit.tea"}"""); c.ask("log", """{"key":"habit.green-tea"}""")
        c.ask("unlog", """{"id":"${row("Tea")["last"].text}"}"""); assertEquals(listOf("0.0", "0.0"), listOf(row("Tea"), row("Green tea")).map { it["value"].text })
        c.ask("log", """{"key":"habit.tea"}"""); c.ask("clear", """{"key":"habit.green-tea"}"""); assertEquals("0.0", row("Tea")["value"].text)
        listOf("Soda", "Cola").forEach { c.ask("habit", """{"label":"$it","how":"amount"}""") }; c.ask("log", """{"key":"habit.soda","value":2}"""); c.ask("join", """{"key":"habit.cola","to":"habit.soda"}"""); c.ask("log", """{"key":"habit.cola","value":1}"""); assertEquals("3.0", row("Soda")["value"].text); assertEquals("3.0", row("Cola")["value"].text)
        c.ask("log", """{"key":"habit.cola","value":3,"day":"${day(1)}"}"""); c.ask("log", """{"key":"habit.soda","value":1,"day":"${day(1)}"}"""); assertEquals("4.0", c.ask("habit.on", """{"id":"h-soda","day":"${day(1)}"}""")["value"].text)
        c.ask("rename", """{"key":"habit.cola","name":"Fizz"}"""); c.ask("habit.end", """{"id":"h-soda"}"""); c.ask("habit.forget", """{"id":"h-soda"}"""); assertEquals("the days are Fizz's too", "3.0", row("Fizz")["value"].text)
        c.ask("habit.end", """{"id":"h-cola"}"""); assertEquals("Fizz", c.ask("habits").list("ended").single()["label"].text); c.ask("habit", """{"label":"fizz","how":"amount"}"""); assertEquals("h-cola", c.ask("habits").list("habits").single { it["label"].text == "fizz" }["id"].text)
    }

    @Test fun `a test is drawn once, answered day by day and told only at the end`() = core().use { c ->
        c.ask("bring", """{"file":"${table().path}"}""")
        assertTrue(c.ask("test.ideas").list("ideas").any { i -> i.list("results").any { it["id"].text == "hr.resting" } })
        assertTrue(c.ask("test.least", """{"result":"hr.resting","days":28}""")["text"].text.endsWith("bpm"))
        refuses("refused") { c.ask("test.new", """{"change":"Skip my pills","result":"hr.resting"}""") }
        val id = c.ask("test.new", """{"change":"Evening walk","from":"steps","result":"hr.resting","days":28}""")["id"]
        fun test() = c.ask("test", """{"id":$id}""")
        val plan = test()["plan"].text; assertEquals(28, plan.length); assertTrue(plan.chunked(2).all { it == "10" || it == "01" }); assertFalse("today" in test().jsonObject)
        now = Instant.parse("2026-12-24T11:30:00Z")
        assertEquals(plan[0] == '1', c.ask("day").list("tests").single()["today"].jsonPrimitive.boolean)
        c.ask("test.did", """{"id":$id,"did":true}"""); assertTrue(test()["did"].jsonPrimitive.boolean); assertEquals("running", test()["verdict"].text); assertFalse("effect" in test().jsonObject)
        now = Instant.parse("2027-01-25T11:30:00Z"); assertEquals("nothing was measured", "too_few", test()["verdict"].text)
        c.ask("test.remove", """{"id":$id}"""); refuses("gone") { test() }
    }

    @Test fun `a signal can be hidden, joined and split again`() = core().use { c ->
        c.ask("habit", """{"label":"Tea"}"""); c.ask("habit", """{"label":"Green tea"}""")
        val keys = c.ask("habits").list("habits").map { it["key"].text }; assertEquals(listOf("habit.tea", "habit.green-tea"), keys)
        keys.forEach { c.ask("log", """{"key":"$it"}""") }
        assertEquals(listOf("Green tea"), c.ask("thing", """{"key":"habit.tea"}""").list("same").map { it["label"].text })
        c.ask("join", """{"key":"habit.green-tea","to":"habit.tea"}"""); assertEquals("habit.green-tea", c.ask("thing", """{"key":"habit.tea"}""").list("joined").single()["id"].text)
        c.ask("join", """{"key":"habit.green-tea"}"""); assertEquals(0, c.ask("thing", """{"key":"habit.tea"}""").list("joined").size)
        c.ask("hide", """{"key":"habit.tea","on":true}"""); assertTrue(c.ask("thing", """{"key":"habit.tea"}""")["hidden"].jsonPrimitive.boolean)
        assertFalse(c.ask("day").list("signals").any { it["key"].text == "habit.tea" })
    }

    @Test fun `steps from the phone, and nothing unlikely`() = core().use { c ->
        val t = now.toEpochMilliseconds()
        c.ask("steps", """{"from":${t - 3_600_000},"until":$t,"n":1200}""")
        val day = c.ask("day"); assertEquals(1200.0, day.list("signals").single()["value"].jsonPrimitive.double, 1.0); assertEquals("phone", day["lines"].list("devices").single()["kind"].text)
        refuses("unlikely") { c.ask("steps", """{"from":${t - 1000},"until":$t,"n":1200}""") }
        // The sample is a look at something made up; the person goes on walking.
        c.ask("sample", """{"on":true}"""); c.ask("steps", """{"from":${t - 7_200_000},"until":${t - 3_600_000},"n":800}"""); c.ask("sample", """{"on":false}""")
        assertEquals(2000.0, c.ask("day").list("signals").single()["value"].jsonPrimitive.double, 1.0)
        c.ask("erase"); assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean)
    }

    /** All that an export says. */
    private fun zipped(f: File) = java.util.zip.ZipFile(f).use { z -> z.entries().asSequence().filterNot { it.isDirectory }.joinToString("\n") { e -> z.getInputStream(e).readBytes().let { b -> if (e.name.endsWith(".gz")) java.util.zip.GZIPInputStream(b.inputStream()).readBytes() else b }.toString(Charsets.UTF_8) } }
    private fun Core.sensitive(key: String) = ask("signals").list("sensitive").first { it["key"].text == key }

    @Test fun `off is hidden and kept, not written out, back when on, and gone when deleted`() = core().use { c ->
        c.ask("habit", """{"label":"Weight","key":"weight.kg","how":"amount"}"""); c.ask("habit", """{"label":"Tea"}""")
        for (i in 1..9) { c.ask("log", """{"key":"weight.kg","value":7$i,"day":"2026-12-1$i"}"""); c.ask("log", """{"key":"habit.tea","day":"2026-12-1$i"}""") }
        c.ask("day"); assertFalse("kept" in c.sensitive("weight.kg").jsonObject)
        fun weighed() = c.ask("habits").list("habits").single { it["label"].text == "Weight" }.toString()
        val was = weighed()
        assertTrue("on, it is written out", "weight.kg" in zipped(File(c.ask("export")["file"].text)))
        c.ask("select", """{"key":"weight.kg","on":false}""")
        assertEquals("kept, and said so", 9, c.sensitive("weight.kg")["kept"].jsonPrimitive.int)
        assertEquals(listOf("Tea"), c.ask("habits").list("habits").map { it["label"].text })
        refuses("off") { c.ask("log", """{"key":"weight.kg","value":70}""") }
        val out = zipped(File(c.ask("export")["file"].text)); assertFalse("weight.kg" in out); assertTrue("habit.tea" in out)
        assertFalse(c.ask("day").list("signals").any { it["key"].text == "weight.kg" }); assertFalse("weight.kg" in c.ask("day").toString() + c.ask("habits").jsonObject.minus("ready"))
        // On again, everything is as it was.
        refuses("gone") { c.ask("select", """{"key":"weight.kg","on":true}"""); c.ask("drop", """{"key":"weight.kg"}""") }; assertEquals(was, weighed()); assertFalse("kept" in c.sensitive("weight.kg").jsonObject)
        // Deleted, it stays gone, and the rest stays.
        c.ask("select", """{"key":"weight.kg","on":false}"""); c.ask("drop", """{"key":"weight.kg"}"""); assertFalse("kept" in c.sensitive("weight.kg").jsonObject)
        c.ask("select", """{"key":"weight.kg","on":true}"""); assertEquals(listOf("Tea"), c.ask("habits").list("habits").map { it["label"].text }); assertFalse("weight.kg" in zipped(File(c.ask("export")["file"].text)).lines().filter { "\"obs" in it || "me/1" in it }.joinToString())
    }

    @Test fun `a backup brings a sensitive signal only where it is on`() {
        val file = core().use { a ->
            a.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); a.ask("log", """{"key":"mood","value":4}"""); a.ask("habit", """{"label":"Tea"}"""); a.ask("log", """{"key":"habit.tea"}""")
            File(a.ask("export")["file"].text).copyTo(File(folder.newFolder(), "a.zip"))
        }
        core().use { b -> // a new phone goes by the choices in the file
            assertEquals(0, b.ask("bring", """{"file":"$file"}""").list("left").size); assertTrue(b.sensitive("mood")["on"].jsonPrimitive.boolean); assertEquals(1, b.ask("habits").list("habits").count { it["label"].text == "Mood" })
        }
        core().use { b -> // one in use goes by its own
            b.ask("habit", """{"label":"Coffee"}""")
            val r = b.ask("bring", """{"file":"$file"}"""); assertEquals(listOf("Mood"), r.list("kept").map { it.text }); assertEquals("nothing left out", 0, r.list("left").size); assertEquals("kept, and hidden", 1, b.sensitive("mood")["kept"].jsonPrimitive.int); assertFalse("Mood" in b.ask("habits").list("habits").toString())
            b.ask("select", """{"key":"mood","on":true}"""); assertEquals("turned on, it is there", 1, b.ask("day").list("signals").count { it["key"].text == "mood" }); assertEquals(0, b.ask("bring", """{"file":"$file"}""").list("left").size)
        }
    }

    @Test fun `what was taken out stays in sight, to put back or delete`() = core().use { c ->
        val t = now.toEpochMilliseconds(); c.ask("steps", """{"from":${t - 3_600_000},"until":$t,"n":1200}""")
        c.ask("remove", """{"src":"import:phone-steps"}"""); assertEquals(0, c.ask("day").list("signals").size)
        val backup = File(c.ask("export")["file"].text).copyTo(File(folder.newFolder(), "c.zip")); c.ask("bring", """{"file":"$backup"}""")
        assertEquals("import:phone-steps", c.ask("sources").list("out").single()["src"].text)
        c.ask("putback", """{"src":"import:phone-steps"}"""); assertEquals(1200.0, c.ask("day").list("signals").single()["value"].jsonPrimitive.double, 1.0); assertEquals(0, c.ask("sources").list("out").size)
        c.ask("remove", """{"src":"import:phone-steps"}"""); c.ask("forget", """{"src":"import:phone-steps"}"""); assertEquals("nothing is left, and the phone may still be counted again", "0", c.ask("sources").list("out").single()["n"].text); assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean)
    }

    @Test fun `after midnight today is the new day, and a tick lands on it`() = core().use { c ->
        c.ask("habit", """{"label":"Tea"}"""); c.ask("hello"); assertEquals("2026-12-23", c.ask("day")["day"].text)
        now = Instant.parse("2026-12-23T18:31:00Z") // one minute past, in the same open window
        c.ask("log", """{"key":"habit.tea"}"""); assertEquals("2026-12-24", c.ask("hello")["today"].text); assertEquals("2026-12-24", c.ask("day")["day"].text)
        assertEquals(1.0, c.ask("day").list("habits").single()["value"].jsonPrimitive.double, 0.0); assertEquals(0.0, c.ask("day", """{"day":"2026-12-23"}""").list("habits").single()["value"].jsonPrimitive.double, 0.0)
    }

    private fun Core.stepsOn(day: String) = ask("day", """{"day":"$day"}""").list("signals").firstOrNull { it["key"].text == "steps" }?.get("value")?.jsonPrimitive?.double ?: 0.0

    @Test fun `steps since the last look are shared out over the days they span`() = core().use { c ->
        // Looked at on Monday at 18:00 and again on Wednesday at 18:00, in Kolkata.
        now = Instant.parse("2026-12-23T12:30:00Z"); val from = Instant.parse("2026-12-21T12:30:00Z").toEpochMilliseconds()
        c.ask("steps", """{"from":$from,"until":${now.toEpochMilliseconds()},"n":4800}""")
        assertEquals(600.0, c.stepsOn("2026-12-21"), 1.0); assertEquals(2400.0, c.stepsOn("2026-12-22"), 1.0); assertEquals(1800.0, c.stepsOn("2026-12-23"), 1.0)
    }

    @Test fun `a past day of a habit can be set, seen and taken back`() = core().use { c ->
        c.ask("habit", """{"label":"Tea"}"""); val id = c.ask("habits").list("habits").single()["id"].text
        fun on(day: String) = c.ask("habit.on", """{"id":"$id","day":"$day"}""")["value"].jsonPrimitive.double
        c.ask("log", """{"key":"habit.tea","day":"2026-12-20"}"""); c.ask("log", """{"key":"habit.tea","day":"2026-12-20"}"""); assertEquals("a tick is one a day", 1.0, on("2026-12-20"), 0.0)
        val h = c.ask("habits").list("habits").single(); assertEquals("a day before it began shows too", "1.0", h.list("grid")[h["todayAt"].jsonPrimitive.int - 3].text)
        c.ask("clear", """{"key":"habit.tea","day":"2026-12-20"}"""); assertEquals(0.0, on("2026-12-20"), 0.0); c.ask("undo"); assertEquals(1.0, on("2026-12-20"), 0.0)
        assertEquals(28, c.ask("habit.days", """{"id":"$id"}""").list("days").size); refuses("gone") { c.ask("undo") }
    }

    @Test fun `ending a trip keeps the days before`() = core().use { c ->
        fun marked() = (1..23).filter { d -> c.ask("day", """{"day":"2026-12-%02d"}""".format(d)).list("marks").isNotEmpty() }
        val id = c.ask("mark", """{"kind":"travel","from":"2026-12-10","goesOn":true}""")["id"].text; assertEquals((10..23).toList(), marked())
        c.ask("unmark", """{"id":"$id","day":"2026-12-23"}"""); assertEquals((10..22).toList(), marked())
        c.ask("undo"); assertEquals((10..23).toList(), marked()); c.ask("unmark", """{"id":"$id","day":"2026-12-15"}"""); assertEquals((10..14).toList() + (16..23), marked())
    }

    @Test fun `what is stopped can be started again, and its history with it`() = core().use { c ->
        c.ask("habit", """{"label":"Tea"}"""); c.ask("log", """{"key":"habit.tea","day":"2026-12-22"}"""); val id = c.ask("habits").list("habits").single()["id"].text
        c.ask("habit.end", """{"id":"$id"}"""); assertEquals(listOf("Tea"), c.ask("habits").list("ended").map { it["label"].text }); c.ask("undo"); assertEquals(1, c.ask("habits").list("habits").size)
        c.ask("habit.end", """{"id":"$id"}"""); c.ask("habit.again", """{"id":"$id"}"""); assertEquals(1, c.ask("habits").list("habits").size)
        c.ask("habit.end", """{"id":"$id"}"""); c.ask("habit", """{"label":"tea"}"""); assertEquals("the same one, not a second", id, c.ask("habits").list("habits").single()["id"].text)
        c.ask("hide", """{"key":"habit.tea","on":true}"""); c.ask("select", """{"key":"habit.tea","on":true}"""); assertFalse(c.ask("thing", """{"key":"habit.tea"}""")["hidden"].jsonPrimitive.boolean)
    }

    @Test fun `nothing deleted is left in the record`() {
        val home = folder.newFolder()
        core(home).use { c ->
            c.ask("bring", """{"file":"${table().path}"}""")
            c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); c.ask("log", """{"key":"mood","value":4}"""); c.ask("select", """{"key":"mood","on":false}"""); c.ask("drop", """{"key":"mood"}""")
        }
        val raw = home.listFiles()!!.filter { it.name.startsWith("record.db") }.joinToString("") { it.readText(Charsets.ISO_8859_1) }
        assertTrue("steps" in raw); assertFalse("habit or reading of what was turned off", "Mood" in raw || "mood" in raw)
    }

    @Test fun `a record that cannot be opened says why, and can be handed on or begun again`() {
        val home = folder.newFolder(); val cache = File(home, "cache").apply { mkdirs() }; val db = File(home, "record.db")
        fun Door.say(op: String) = Json.parseToJsonElement(answer("""{"id":1,"op":"$op"}"""))
        db.writeText("not a database at all, but long enough to be looked at ".repeat(40))
        Door(home, cache).use { d ->
            assertEquals("unknown", Door(folder.newFolder(), folder.newFolder()).use { it.say("afresh") }["no"].text)
            assertEquals("damaged", d.say("hello")["no"].text); assertEquals("damaged", d.say("day")["no"].text); assertEquals(db.path, d.say("raw")["ok"]["file"].text)
            d.say("afresh"); assertTrue(d.say("hello")["ok"]["empty"].jsonPrimitive.boolean); assertEquals("a healthy one is never begun again", "unknown", d.say("afresh")["no"].text)
        }
        // Damage that is met only by the greeting, with the record already open.
        core(home).use { it.ask("bring", """{"file":"${table().path}"}""") }
        java.sql.DriverManager.getConnection("jdbc:sqlite:$db").use { c -> c.createStatement().use { s ->
            val (page, size) = s.executeQuery("SELECT rootpage, (SELECT page_size FROM pragma_page_size) FROM sqlite_master WHERE name = 'obs_day'").use { it.next(); it.getLong(1) to it.getLong(2) }
            java.io.RandomAccessFile(db, "rw").use { f -> f.seek((page - 1) * size); f.write(ByteArray(size.toInt()) { 0x55 }) } } }
        Door(home, cache).use { d -> assertEquals("damaged", d.say("hello")["no"].text); assertTrue(File(d.say("raw")["ok"]["file"].text).length() > 1000); d.say("afresh"); assertTrue(d.say("hello")["ok"]["empty"].jsonPrimitive.boolean) }
    }

    @Test fun `nothing is left lying about once a file was sent`() {
        val home = folder.newFolder(); val cache = File(home, "cache").apply { mkdirs() }
        Door(home, cache).use { d -> val f = File(Json.parseToJsonElement(d.answer("""{"id":1,"op":"export"}"""))["ok"]["file"].text); assertTrue(f.exists()); d.answer("""{"id":2,"op":"sent"}"""); assertFalse(f.exists()) }
    }

    @Test fun `what arrives after a choice is shown too, and what was turned off stays off`() {
        core().use { c -> c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); c.ask("bring", """{"file":"${table().path}"}""")
            val on = c.ask("signals").list("signals"); assertTrue(on.toString(), on.any { it["key"].text == "steps" } && on.all { it["on"].jsonPrimitive.boolean })
            c.ask("select", """{"key":"steps","on":false}"""); c.ask("bring", """{"file":"${table().path}"}""")
            assertFalse(c.ask("signals").list("signals").single { it["key"].text == "steps" }["on"].jsonPrimitive.boolean) }
    }

    @Test fun `phone steps that were taken out stay out`() {
        core().use { c -> val t = now.toEpochMilliseconds(); fun walk(ago: Int) = c.ask("steps", """{"from":${t - ago * 60_000L},"until":${t - (ago - 5) * 60_000L},"n":200}""")
            walk(60); c.ask("remove", """{"src":"${Core.STEPS_SRC}"}"""); walk(50); c.ask("sources").let { assertEquals(0, it.list("files").size); assertEquals("1", it.list("out").single()["n"].text) }
            c.ask("forget", """{"src":"${Core.STEPS_SRC}"}"""); walk(40); c.ask("sources").let { assertEquals(0, it.list("files").size); assertEquals("0", it.list("out").single()["n"].text) }
            c.ask("putback", """{"src":"${Core.STEPS_SRC}"}"""); walk(30); c.ask("sources").let { assertEquals(1, it.list("files").size); assertEquals(0, it.list("out").size) } }
    }

    @Test fun `damage that only a page meets has a way out too`() {
        for (at in listOf("settled", "obs_src", "baselines")) { val home = folder.newFolder(); val cache = File(home, "cache").apply { mkdirs() }; core(home).use { it.ask("bring", """{"file":"${table().path}"}"""); it.ask("day") }
            java.sql.DriverManager.getConnection("jdbc:sqlite:${File(home, "record.db")}").use { c -> c.createStatement().use { s -> val (page, size) = s.executeQuery("SELECT rootpage, (SELECT page_size FROM pragma_page_size) FROM sqlite_master WHERE name = '$at'").use { it.next(); it.getLong(1) to it.getLong(2) }
                java.io.RandomAccessFile(File(home, "record.db"), "rw").use { f -> f.seek((page - 1) * size); f.write(ByteArray(size.toInt()) { 0x55 }) } } }
            Door(home, cache).use { d -> fun say(op: String) = Json.parseToJsonElement(d.answer("""{"id":1,"op":"$op"}"""))
                say("hello")
                assertEquals(at, "damaged", say("sources")["no"].text); assertEquals(at, "damaged", say("hello")["no"].text); assertTrue(File(say("raw")["ok"]["file"].text).exists()); say("afresh"); assertTrue(say("hello")["ok"]["empty"].jsonPrimitive.boolean) } }
    }

    private fun hurt(db: File, table: String, bytes: ByteArray? = null) = java.sql.DriverManager.getConnection("jdbc:sqlite:$db").use { c -> c.createStatement().use { s ->
        val (page, size) = s.executeQuery("SELECT rootpage, (SELECT page_size FROM pragma_page_size) FROM sqlite_master WHERE name = '$table'").use { it.next(); it.getLong(1) to it.getLong(2) }
        java.io.RandomAccessFile(db, "rw").use { f -> f.seek((page - 1) * size); f.write(bytes ?: ByteArray(size.toInt()) { 0x55 }) } } }
    private fun Door.said(op: String, args: String = "{}") = Json.parseToJsonElement(answer("""{"id":1,"op":"$op","args":$args}"""))

    @Test fun `a sample that breaks goes, and the record is never offered for it`() {
        for (at in listOf("obs_day", "settled", "texts")) { val home = folder.newFolder(); val cache = File(home, "cache").apply { mkdirs() }
            core(home).use { it.ask("habit", """{"label":"Mine"}"""); it.ask("sample", """{"on":true}"""); it.ask("day") }; hurt(File(home, "sample.db"), at)
            Door(home, cache).use { d -> d.said("hello"); d.said("day"); val h = d.said("hello")["ok"]; assertFalse(at, h["sample"].jsonPrimitive.boolean)
                assertEquals("unknown", d.said("afresh")["no"].text); assertEquals(at, "Mine", d.said("habits")["ok"].list("habits").single()["label"].text) } }
    }

    @Test fun `what can be worked out again is, when it can't be read`() {
        val home = folder.newFolder(); fun day() = core(home).use { it.ask("day", """{"day":"2026-12-22"}""").toString() }
        core(home).use { it.ask("bring", """{"file":"${table().path}"}""") }; val was = day(); assertTrue(was, "steps" in was)
        fun sql(vararg all: String) = java.sql.DriverManager.getConnection("jdbc:sqlite:${File(home, "record.db")}").use { c -> c.createStatement().use { s -> all.forEach(s::executeUpdate) } }
        sql("UPDATE settled SET told = 'x' WHERE day = (SELECT max(day) FROM settled)", "UPDATE baselines SET file = 'x'"); assertEquals(was, day())
    }

    @Test fun `signals nobody turned off stay on through take out, join and restore`() {
        core().use { c -> fun on() = c.ask("signals").list("signals").filter { it["on"].jsonPrimitive.boolean }.map { it["key"].text }.toSet()
            c.ask("bring", """{"file":"${table().path}"}"""); c.ask("select", """{"key":"mood","on":true}"""); c.ask("select", """{"key":"mood","on":false}"""); val all = on(); assertTrue(all.toString(), all.size > 1); val src = c.ask("sources").list("files").single()["src"].text
            c.ask("remove", """{"src":"$src"}"""); c.ask("select", """{"key":"mood","on":true}"""); c.ask("putback", """{"src":"$src"}"""); assertEquals(all, on() - "mood")
            val to = all.first(); val key = all.last(); c.ask("join", """{"key":"$key","to":"$to"}"""); c.ask("select", """{"key":"mood","on":false}"""); c.ask("join", """{"key":"$key"}"""); assertEquals(all, on()); c.ask("select", """{"key":"steps","on":false}""")
            val file = File(c.ask("export")["file"].text).copyTo(File(folder.newFolder(), "e.zip"))
            core().use { b -> b.ask("bring", """{"file":"${table().path}"}"""); b.ask("select", """{"key":"steps","on":true}"""); b.ask("bring", """{"file":"$file"}"""); assertTrue(b.ask("signals").list("signals").single { it["key"].text == "steps" }["on"].jsonPrimitive.boolean) } }
    }

    @Test fun `a sound record can't be begun again, and one habit that makes no sense keeps nobody out`() {
        val home = folder.newFolder(); val cache = File(home, "cache").apply { mkdirs() }; core(home).use { it.ask("habit", """{"label":"Stretch"}""") }
        fun sql(text: String) = java.sql.DriverManager.getConnection("jdbc:sqlite:${File(home, "record.db")}").use { c -> c.createStatement().use { it.executeUpdate(text) } }
        val export = core(home).use { File(it.ask("export")["file"].text).copyTo(File(folder.newFolder(), "e.zip")) }
        val bad = File(folder.newFolder(), "bad.zip"); java.util.zip.ZipFile(export).use { z -> java.util.zip.ZipOutputStream(bad.outputStream()).use { o -> for (e in z.entries()) { o.putNextEntry(java.util.zip.ZipEntry(e.name)); o.write(z.getInputStream(e).readBytes().decodeToString().replace("\"Stretch\"", "\"\"").encodeToByteArray()); o.closeEntry() } } }
        core().use { it.ask("habit", """{"label":"Mine"}"""); refuses("damaged") { it.ask("bring", """{"file":"$bad"}""") }; assertEquals("Mine", it.ask("habits").list("habits").single()["label"].text) }
        sql("UPDATE texts SET text = replace(text, 'Stretch', '') WHERE name = 'mine'")
        Door(home, cache).use { d -> assertTrue(d.said("hello").toString(), "ok" in d.said("hello").jsonObject); assertEquals("unknown", d.said("afresh")["no"].text) }
    }

    @Test fun `a corrected file does not bring back the wrong one that was taken out`() {
        fun csv(text: String) = File(folder.newFolder(), "t.csv").apply { writeText("signal,start,end,value,device,kind\n$text") }
        core().use { c -> c.ask("bring", """{"file":"${csv("steps,2026-12-22T09:00,2026-12-22T09:15,20000,W,watch")}"}"""); c.ask("remove", """{"src":"import:table"}""")
            val said = c.ask("bring", """{"file":"${csv("steps,2026-12-22T10:00,2026-12-22T10:15,4000,W,watch\nsteps,2026-12-22T11:00,2026-12-22T11:15,-5,W,watch\nhr,1926-12-22T11:00,,60,W,watch")}"}""")
            assertEquals("1", said["added"].text); assertEquals("2", said["skipped"].text)
            assertEquals(4000.0, c.ask("day", """{"day":"2026-12-22"}""").list("signals").single()["value"].jsonPrimitive.double, 0.01); assertEquals("1", c.ask("sources").list("out").single()["n"].text) }
    }

    @Test fun `deleted for good is gone from every file`() {
        val home = folder.newFolder(); core(home).use { c -> c.ask("bring", """{"file":"${table().path}"}"""); c.ask("day"); c.ask("remove", """{"src":"import:table"}"""); c.ask("forget", """{"src":"import:table"}""")
            c.ask("habit", """{"label":"Therapy"}"""); val h = c.ask("habits").list("habits").single(); c.ask("log", """{"key":"${h["key"].text}","value":1}"""); c.ask("day"); c.ask("habit.end", """{"id":"${h["id"].text}"}"""); c.ask("habit.forget", """{"id":"${h["id"].text}"}""")
            java.util.zip.ZipFile(c.ask("export")["file"].text).use { z -> for (e in z.entries()) { val t = z.getInputStream(e).readBytes().decodeToString(); for (w in listOf("Watch A", "watch-a", "herapy", "hr.resting")) assertFalse("$w in ${e.name}", w in t && !e.name.endsWith(".md") && "schema" !in e.name) } } }
        val raw = home.listFiles()!!.filter { it.name.startsWith("record.db") }.joinToString("") { it.readText(Charsets.ISO_8859_1) }
        for (w in listOf("Watch A", "herapy", "hr.resting")) assertFalse(w, w in raw)
    }

    @Test fun `a ready-made habit goes with what was written for it, and others' names stay`() {
        core().use { c -> c.ask("habit", """{"label":"Mood","key":"mood","how":"scale"}"""); c.ask("log", """{"key":"mood","value":3}"""); val id = c.ask("habits").list("habits").single()["id"].text
            c.ask("habit.end", """{"id":"$id"}"""); c.ask("habit.forget", """{"id":"$id"}"""); assertEquals(0, c.ask("day").list("signals").size); c.ask("select", """{"key":"mood","on":false}"""); assertFalse("kept" in c.sensitive("mood").jsonObject) }
        core().use { c -> c.ask("bring", """{"file":"${table().path}"}"""); val w = c.ask("sources").list("devices").first { it["name"].text == "Watch A" }["id"].text
            c.ask("rename", """{"key":"$w","name":"PRIYA"}"""); val rules = c.ask("sources")["rules"].jsonObject; c.ask("rules", """{"rules":${JsonObject(rules + ("main" to kotlinx.serialization.json.JsonPrimitive(w)))}}""")
            c.ask("remove", """{"src":"import:table"}"""); c.ask("forget", """{"src":"import:table"}""")
            java.util.zip.ZipFile(c.ask("backup", """{"pass":"correct horse battery"}""").let { c.ask("export")["file"].text }).use { z -> for (e in z.entries()) { val t = z.getInputStream(e).readBytes().decodeToString(); assertFalse(e.name, "PRIYA" in t || "watch-a" in t) } } }
    }

    @Test fun `what is taken out here is named when a backup brings it, and keeps its rules`() {
        core().use { c -> c.ask("bring", """{"file":"${table().path}"}"""); val w = c.ask("sources").list("devices").first { it["name"].text == "Watch A" }["id"].text
            val rules = c.ask("sources")["rules"].jsonObject; c.ask("rules", """{"rules":${JsonObject(rules + ("main" to kotlinx.serialization.json.JsonPrimitive(w)))}}""")
            val file = File(c.ask("export")["file"].text).copyTo(File(folder.newFolder(), "e.zip")); val t = now.toEpochMilliseconds(); c.ask("steps", """{"from":${t - 600_000},"until":$t,"n":100}""")
            c.ask("remove", """{"src":"import:table"}"""); assertEquals(listOf("import:table"), c.ask("bring", """{"file":"$file"}""").jsonObject["stopped"]!!.jsonArray.map { it.jsonPrimitive.content })
            c.ask("remove", """{"src":"${Core.STEPS_SRC}"}"""); c.ask("forget", """{"src":"${Core.STEPS_SRC}"}"""); c.ask("putback", """{"src":"import:table"}"""); assertEquals(w, c.ask("sources")["rules"]["main"].text) }
    }

    @Test fun `one of two habits for the same thing goes without the other's days`() {
        core().use { c -> c.ask("habit", """{"label":"Reading","key":"reading.minutes","how":"amount","step":10}"""); c.ask("log", """{"key":"reading.minutes","value":10}""")
            val id = c.ask("habits").list("habits").single()["id"].text; c.ask("habit", """{"label":"Reading too","key":"reading.minutes","how":"automatic","id":"found-x"}""")
            val two = c.ask("habits").list("habits").map { it["id"].text }; assertEquals(2, two.size); two.forEach { c.ask("habit.end", """{"id":"$it"}""") }; c.ask("habit.forget", """{"id":"${two.first { it != id }}"}""")
            c.ask("habit.again", """{"id":"$id"}"""); assertEquals(10.0, c.ask("habits").list("habits").single()["value"].jsonPrimitive.double, 0.01) }
    }

    @Test fun `a pause is no miss beside an older habit either`() {
        core().use { c -> c.ask("habit", """{"label":"Read"}"""); c.ask("habit", """{"label":"Walk far"}"""); fun walk() = c.ask("habits").list("habits").single { it["label"].text == "Walk far" }
            val id = walk()["id"].text; c.ask("log", """{"key":"${walk()["key"].text}","value":1}"""); now = Instant.parse("2026-12-26T06:00:00Z"); c.ask("habit.end", """{"id":"$id"}"""); now = Instant.parse("2027-01-18T06:00:00Z"); c.ask("habit.again", """{"id":"$id"}""")
            now = Instant.parse("2027-01-20T06:00:00Z"); c.ask("hello"); assertEquals("the three days before the pause, and the first since", "4", walk()["seen28"].text); now = Instant.parse("2026-12-23T11:30:00Z") }
    }

    @Test fun `days a habit was stopped were not missed`() {
        core().use { c -> c.ask("habit", """{"label":"Walk far"}"""); val id = c.ask("habits").list("habits").single()["id"].text; now = Instant.parse("2026-12-26T06:00:00Z"); c.ask("habit.end", """{"id":"$id"}""")
            now = Instant.parse("2027-01-20T06:00:00Z"); c.ask("hello"); c.ask("habit.again", """{"id":"$id"}"""); val h = c.ask("habits").list("habits").single(); assertEquals("0", h["seen28"].text); now = Instant.parse("2026-12-23T11:30:00Z") }
    }

    @Test fun `a row that makes no sense is left out`() {
        val home = folder.newFolder(); core(home).use { it.ask("bring", """{"file":"${table().path}"}""") }
        java.sql.DriverManager.getConnection("jdbc:sqlite:${File(home, "record.db")}").use { c -> c.createStatement().use { it.executeUpdate("UPDATE obs SET class = 'x' WHERE at = (SELECT max(at) FROM obs)"); it.executeUpdate("UPDATE obs SET kind = 'y' WHERE at = (SELECT min(at) FROM obs)") } }
        core(home).use { it.ask("export"); assertTrue(it.ask("signals").list("signals").isNotEmpty()) }
    }

    @Test fun `steps told twice are kept once`() = core().use { c ->
        val t = now.toEpochMilliseconds(); fun walk(from: Int, until: Int, n: Int, total: Int) = c.ask("steps", """{"from":${t - from * 60_000L},"until":${t - until * 60_000L},"n":$n,"boot":"1000000","total":$total}""")
        walk(60, 50, 500, 1500); walk(60, 40, 800, 1800); walk(60, 40, 800, 1800); walk(40, 30, 100, 1900)
        assertEquals(1400.0 - 500 - 0, c.ask("day").list("signals").single()["value"].jsonPrimitive.double, 0.01)
    }

    @Test fun `a broken sample never stands before the person's own record`() {
        val home = folder.newFolder(); core(home).use { it.ask("habit", """{"label":"Mine"}"""); it.ask("sample", """{"on":true}""") }
        listOf("-wal", "-shm").forEach { File(home, "sample.db$it").delete() }; File(home, "sample.db").writeText("nothing of use ".repeat(400))
        core(home).use { c -> assertFalse(c.ask("hello")["sample"].jsonPrimitive.boolean); assertEquals("Mine", c.ask("habits").list("habits").single()["label"].text) }
    }

    @Test fun `a backup's habits and named days join the ones here`() {
        val file = core().use { a -> a.ask("habit", """{"label":"Stretch"}"""); a.ask("mark", """{"kind":"travel","from":"2026-12-01","until":"2026-12-03"}"""); File(a.ask("backup", """{"pass":"correct horse battery"}""")["file"].text).copyTo(File(folder.newFolder(), "b.age")) }
        core().use { b -> b.ask("habit", """{"label":"Coffee"}"""); b.ask("bring", """{"file":"$file","pass":"correct horse battery"}""")
            assertEquals(setOf("Coffee", "Stretch"), b.ask("habits").list("habits").map { it["label"].text }.toSet()); assertEquals("Travel", b.ask("day", """{"day":"2026-12-02"}""").list("marks").single()["label"].text) }
    }

    @Test fun `every answer is one line, whatever is asked`() = core().use { c ->
        for (q in listOf("", "{", "{}", """{"id":4,"op":"nothing"}""", """{"id":5,"op":"signal","args":{}}""", """{"id":6,"op":"look","args":{"file":"/nowhere"}}""", """{"id":7,"op":"day","args":{"day":"never"}}""")) {
            val said = answer(c, q); assertFalse('\n' in said); assertTrue(said, "\"no\":" in said)
        }
    }
}
