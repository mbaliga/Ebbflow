package ai.ebbflow.touch

import ai.ebbflow.touch.imports.CannotRead
import java.io.File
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
        assertEquals(12, steps["stand"]["n"].jsonPrimitive.int)
        assertEquals("lowest", steps["stand"]["code"].text)
        assertEquals(listOf("watch", "phone"), day["lines"].list("devices").map { it["kind"].text })
        assertEquals(1, day["lines"].list("overlaps").size.coerceAtMost(1))
        val signal = c.ask("signal", """{"key":"steps","day":"2026-12-22"}""")
        assertEquals(7, signal.list("weekdays").size); assertEquals(12, signal.list("like").size); assertEquals(24, signal.list("like")[0].list("hours").size)
        assertEquals(listOf("Watch A", "Phone B"), signal.list("sources").map { it["name"].text })
        // Today is compared up to this hour: only the morning walk has happened.
        assertEquals(17, c.ask("day").list("signals").first { it["key"].text == "steps" }["hour"].jsonPrimitive.int)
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
        // Two days on. Tomorrow the app was opened and nothing ticked, so that day is a no and not a gap.
        now = Instant.parse("2026-12-24T05:00:00Z"); c.ask("hello"); now = Instant.parse("2026-12-25T05:00:00Z"); c.ask("hello")
        val grid = stretch().list("grid"); val at = stretch()["todayAt"].jsonPrimitive.int
        assertEquals("1.0", grid[at - 2].text); assertEquals("0.0", grid[at - 1].text); assertEquals("null", grid[at].toString())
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
            assertTrue(c.ask("links").list("links").isNotEmpty()); assertTrue(c.ask("graph", """{"sources":true}""").list("feeds").isNotEmpty())
            val l = c.ask("links").list("links")[0]
            assertEquals(3, c.ask("link", """{"a":${l["a"]},"b":${l["b"]},"lag":${l["lag"]}}""").list("groups").size)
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
        assertTrue(c.ask("graph", """{"month":"2026-11"}""").list("nodes").isNotEmpty()); assertEquals(listOf("Nov", "Oct"), c.ask("graph").list("months").map { it["label"].text })
    }

    @Test fun `steps from the phone, and nothing unlikely`() = core().use { c ->
        val t = now.toEpochMilliseconds()
        c.ask("steps", """{"from":${t - 3_600_000},"until":$t,"n":1200}""")
        val day = c.ask("day"); assertEquals(1200.0, day.list("signals").single()["value"].jsonPrimitive.double, 1.0); assertEquals("phone", day["lines"].list("devices").single()["kind"].text)
        refuses("unlikely") { c.ask("steps", """{"from":${t - 1000},"until":$t,"n":1200}""") }
        c.ask("erase"); assertTrue(c.ask("hello")["empty"].jsonPrimitive.boolean)
    }

    @Test fun `every answer is one line, whatever is asked`() = core().use { c ->
        for (q in listOf("", "{", "{}", """{"id":4,"op":"nothing"}""", """{"id":5,"op":"signal","args":{}}""", """{"id":6,"op":"look","args":{"file":"/nowhere"}}""", """{"id":7,"op":"day","args":{"day":"never"}}""")) {
            val said = answer(c, q); assertFalse('\n' in said); assertTrue(said, "\"no\":" in said)
        }
    }
}
