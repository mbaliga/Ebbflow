package ai.ebbflow.ios

import ai.ebbflow.rhythm.*
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeskTest {
    private val zone = TimeZone.of("Asia/Kolkata")
    private var now = Instant.parse("2026-12-23T11:00:00Z").toEpochMilliseconds()
    private val today = Instant.fromEpochMilliseconds(now).let { localDay(now, zone) }
    private fun desk(store: SqlStore = SqlStore(JdbcSql())) = Desk.of(store, false, "t", { zone }, { Instant.fromEpochMilliseconds(now) })
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun String.text(k: String) = obj(this)[k]!!.jsonPrimitive.content

    /** A month from a watch, a ring and a phone, as Health would tell it. */
    private fun Desk.month(days: Int = 40): Desk {
        val b = Batch(); val sleep = Batch()
        for (i in 0 until days) {
            val d = today.minusDays(i); fun at(h: Int, m: Int = 0) = d.atMs(h, m, zone)
            for ((h, n) in listOf(8 to 2400.0, 13 to 1500.0)) {
                if (h == 8) b.reading("steps", at(h), at(h, 30), n + i * 10, "count", "sample", "com.garmin", "Garmin Connect", "Garmin Forerunner 265", "watch", zone.id, "hk-raw/1")
                b.reading("steps", at(h), at(h, 30), n * 0.9, "count", "sample", "com.apple.health", "Health", "iPhone", "phone", zone.id, "hk-raw/1")
            }
            sleep.night(d.minusDays(1).atMs(23, 30, zone), at(6, 30 + i % 7), "com.oura", "Oura", "Oura Ring 4", "ring", zone.id)
            sleep.stage(d.minusDays(1).atMs(23, 30, zone), at(3), "light"); sleep.stage(at(3), at(4), "deep"); sleep.stage(at(4), at(6, 30 + i % 7), "rem")
        }
        follow(b, today.minusDays(days).startMs(zone), now, "steps", false); follow(sleep, today.minusDays(days + 1).atMs(12, 0, zone), now, "sleep.", false); settle()
        return this
    }

    @Test fun `one day is counted once, whoever recorded it`() {
        val d = desk().month()
        val day = d.day(today.toEpochDay(), "steps")
        assertEquals("3,750", day.text("text")) // the watch's 2,400 in the morning, the phone's 1,350 at lunch
        val parts = obj(day)["parts"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Garmin Forerunner 265", "iPhone"), parts.filter { it["used"]!!.jsonPrimitive.content == "true" }.map { it["name"]!!.jsonPrimitive.content }.sorted())
        assertTrue(obj(d.today(0, -1))["rows"]!!.jsonArray.any { it.jsonObject["key"]!!.jsonPrimitive.content == "sleep.minutes" })
    }

    @Test fun `reading Health again changes nothing, and a reading deleted there goes`() {
        val d = desk().month(); val before = d.settings().text("readings"); d.month()
        assertEquals(before, d.settings().text("readings"))
        d.follow(Batch(), today.startMs(zone), now, "steps", false); d.settle()
        assertEquals("–", d.day(today.toEpochDay(), "steps").text("text"))
    }

    @Test fun `a tap keeps its own moment and can be taken back`() {
        val d = desk().month(); d.keepIdea("water.ml"); d.keepIdea("energy.felt"); val t = today.toEpochDay()
        d.tap("water.ml", 250.0, now - 7_200_000); d.tap("water.ml", 250.0, now - 7_200_000); d.log("h-waterml", t, 250.0)
        fun row(k: String) = obj(d.habits(0))["rows"]!!.jsonArray.map { it.jsonObject }.first { it["key"]!!.jsonPrimitive.content == k }
        assertEquals("500", row("water.ml")["today"]!!.jsonPrimitive.content.substringBefore('.')); d.undo()
        assertEquals("250", row("water.ml")["today"]!!.jsonPrimitive.content.substringBefore('.'))
        d.log("h-energyfelt", t, 4.0); d.log("h-energyfelt", t, 2.0); assertEquals("Low", row("energy.felt")["text"]!!.jsonPrimitive.content)
        d.undo(); assertEquals("Good", row("energy.felt")["text"]!!.jsonPrimitive.content)
        // One to five says nothing in one tap, and a tap for something that has ended is not written.
        d.tap("energy.felt", 1.0, now); assertEquals("Good", row("energy.felt")["text"]!!.jsonPrimitive.content)
        d.endHabit("h-waterml"); val n = d.settings().text("readings"); d.tap("water.ml", 250.0, now); assertEquals(n, d.settings().text("readings"))
        // Taken up again it is the same habit.
        d.keepIdea("water.ml"); assertEquals(2, obj(d.habits(0))["rows"]!!.jsonArray.size)
    }

    @Test fun `a tick can be cleared and set again, on any day of an earlier week`() {
        val d = desk().month(); d.addHabit("Stretch", "done"); val t = today.toEpochDay()
        fun week(back: Int) = obj(d.habits(back))["rows"]!!.jsonArray.single().jsonObject["week"]!!.jsonArray.map { it.jsonPrimitive.content }
        d.tap("habit.stretch", 1.0, now); d.unlog("own-stretch", t); assertEquals("UNKNOWN", week(0)[2]); d.tap("habit.stretch", 1.0, now); assertEquals("DONE", week(0)[2])
        d.log("own-stretch", t - 7, 1.0); assertEquals("DONE", week(1)[2]); assertEquals("-1", d.habits(1).text("today")); d.undo(); assertFalse(week(1)[2] == "DONE")
    }

    @Test fun `a test is asked about until yesterday is answered`() {
        val d = desk().month(); d.startTest("No phone after 22:00", null, "sleep.minutes", 1, 28, -1); fun asks() = obj(d.habits(0))["asks"]!!.jsonArray.map { it.jsonObject }
        assertTrue(asks().isEmpty()); now += 2 * 86_400_000L
        assertEquals(listOf("true", "false"), asks().map { it["yesterday"]!!.jsonPrimitive.content })
        d.did(asks()[0]["test"]!!.jsonPrimitive.content, today.toEpochDay() + 1, true); assertEquals("false", asks().single()["yesterday"]!!.jsonPrimitive.content)
    }

    @Test fun `days read in quarter hours never go on top of days read one by one`() {
        val d = desk().month(); val before = d.day(today.toEpochDay() - 3, "steps")
        val b = Batch(); for (i in listOf(3, 60)) b.reading("steps", today.minusDays(i).atMs(8, 0, zone), today.minusDays(i).atMs(8, 15, zone), 900.0, "count", "sample", "com.garmin", "Garmin Connect", "Garmin Forerunner 265", "watch", zone.id, "hk-15min-sum/1")
        d.follow(b, today.minusDays(61).startMs(zone), today.startMs(zone), "steps", true); d.settle()
        assertEquals(before, d.day(today.toEpochDay() - 3, "steps")); assertEquals("900", d.day(today.toEpochDay() - 60, "steps").text("text"))
    }

    @Test fun `a locked backup opens on another phone with everything in it`() {
        val d = desk().month(); d.addHabit("Evening walk", "done"); d.log("own-evening-walk", today.toEpochDay(), 1.0); d.mark(today.toEpochDay(), "travel"); d.main("device:oura-ring-4", true)
        val f = File.createTempFile("ebb", ".age"); d.export(f.path, "correct horse battery")
        assertEquals("locked", d.check(f.path, null).text("state")); assertEquals("wrong", d.check(f.path, "nope").text("state"))
        val found = d.check(f.path, "correct horse battery"); assertEquals("ok", found.text("state"))
        val e = desk(); assertTrue(e.empty); assertEquals("true", e.restore(f.path, "correct horse battery").text("ok"))
        // How far today was read is for each phone to say.
        d.readUntilNow(); e.readUntilNow()
        for (k in listOf("steps", "sleep.minutes")) assertEquals(d.day(today.toEpochDay(), k), e.day(today.toEpochDay(), k))
        assertEquals(d.habits(0), e.habits(0)); assertEquals(d.today(0, -1), e.today(0, -1)); assertEquals(d.settings(), e.settings())
        f.writeText("nothing"); assertEquals("false", e.restore(f.path, null).text("ok")); assertEquals("bad", d.check(f.path, null).text("state")); f.delete()
    }

    @Test fun `stopping Health hides all of it, and reading again brings all of it back`() {
        val src = "import:healthkit"
        val d = desk().month(); d.keepIdea("water.ml"); d.log("h-waterml", today.toEpochDay(), 250.0)
        val before = d.settings().text("readings"); val steps = d.day(today.toEpochDay(), "steps")
        d.stop(src); assertTrue(d.healthStopped); assertEquals("1", d.settings().text("readings")); assertFalse(src in d.exported())
        assertEquals("true", obj(d.settings())["sources"]!!.jsonArray.single().jsonObject["stopped"]!!.jsonPrimitive.content)
        // A locked backup has it, and it stays stopped on the next phone until it is asked for there.
        val f = File.createTempFile("ebb", ".age"); d.export(f.path, "correct horse battery"); val e = desk(); val r = obj(e.restore(f.path, "correct horse battery")); f.delete()
        assertEquals("Health", r["stopped"]!!.jsonArray.single().jsonPrimitive.content); assertTrue(e.healthStopped); assertEquals("1", e.settings().text("readings"))
        for (x in listOf(d, e)) { x.resume(src); assertEquals(before, x.settings().text("readings")); assertEquals(steps, x.day(today.toEpochDay(), "steps")); assertFalse(x.healthStopped) }
    }

    @Test fun `a sensitive signal that is off is not taken in, not shown and in no open export`() {
        val d = desk().month(); d.choose("weight.kg", true); d.choose("mood", true); d.keepIdea("mood")
        fun weigh(kg: Double, at: Long) { val b = Batch(); b.reading("weight.kg", at, 0, kg, "kg", "session", "com.scale", "Scale", "Scale", "scale", zone.id, "hk-raw/1"); d.follow(b, at - 1000, at + 1000, "weight.kg", false); d.settle() }
        weigh(71.5, now - 60_000); d.log("h-mood", today.toEpochDay(), 4.0); assertTrue("weight.kg" in d.opened() && "71.5" in d.exported())
        fun row(k: String) = obj(d.settings())["signals"]!!.jsonArray.map { it.jsonObject }.first { it["key"]!!.jsonPrimitive.content == k }
        d.choose("weight.kg", false); d.choose("mood", false); weigh(72.5, now - 30_000)
        fun moods(t: String) = t.lines().count { "\"mood\"" in it && "\"me\"" in it }
        d.exported().let { assertFalse("71.5" in it || "72.5" in it); assertEquals(0, moods(it)) }; assertEquals("1 day", row("weight.kg")["kept"]!!.jsonPrimitive.content)
        // The locked backup takes the person's own words along, hidden, and says so. What the scale said stays behind.
        val f = File.createTempFile("ebb", ".age"); d.export(f.path, "correct horse battery"); val e = desk(); val r = obj(e.restore(f.path, "correct horse battery")); f.delete()
        assertEquals("Mood", r["hidden"]!!.jsonArray.single().jsonPrimitive.content); assertFalse("weight.kg" in e.opened()); e.choose("mood", true); assertTrue(moods(e.exported()) > 0); e.choose("weight.kg", true); assertFalse("71.5" in e.exported())
        d.choose("weight.kg", true); d.exported().let { assertTrue("71.5" in it); assertFalse("72.5" in it) }
        d.choose("weight.kg", false); d.dropKept("weight.kg"); assertEquals(null, row("weight.kg")["kept"]); d.choose("weight.kg", true); assertFalse("71.5" in d.exported())
    }

    @Test fun `deleted for good leaves nothing in the file`() {
        val f = java.io.File.createTempFile("ebb", ".sqlite"); val d = desk(SqlStore(JdbcSql(f.path).also { it.all("PRAGMA journal_mode=WAL") { } })).month()
        fun held() = listOf(f, java.io.File(f.path + "-wal")).any { it.exists() && it.readBytes().toString(Charsets.ISO_8859_1).contains("secretscale", ignoreCase = true) }
        val b = Batch(); repeat(300) { b.reading("weight.kg", now - it * 86_400_000L - 3_600_000, 0, 70.0 + it / 100.0, "kg", "sample", "secretscale", "Secretscale", "", "phone", zone.id, "hk-raw/1") }
        d.choose("weight.kg", true); d.follow(b, now - 400 * 86_400_000L, now, "weight.kg", false); d.settle(); assertTrue(held())
        d.choose("weight.kg", false); assertTrue(held()); d.dropKept("weight.kg"); assertFalse(d.takeMissed())
        assertEquals(null, d.note("wipe")); assertFalse(held()); f.delete()
    }

    @Test fun `a phone that is full keeps what it has and says so`() {
        var full = false; val under = JdbcSql()
        val d = desk(SqlStore(object : Sql by under { override fun run(sql: String, rows: List<List<Any?>>) { if (full && !sql.startsWith("ROLLBACK")) error("database or disk is full"); under.run(sql, rows) } })).month()
        d.keepIdea("water.ml"); val before = d.habits(0); val steps = d.day(today.toEpochDay(), "steps"); assertFalse(d.takeMissed()); full = true
        d.log("h-waterml", today.toEpochDay(), 250.0); assertTrue(d.takeMissed()); d.addHabit("Stretch", "done"); d.choose("steps", false); d.stop("import:healthkit"); d.undo(); assertTrue(d.takeMissed()); assertFalse(d.takeMissed())
        assertTrue(runCatching { d.tap("water.ml", 250.0, now) }.isFailure && runCatching { d.keep("x", "1") }.isFailure)
        assertEquals("false", d.restore("/nowhere", null).text("ok"))
        d.stop("import:healthkit"); full = false; assertEquals(before, d.habits(0)); assertEquals(steps, d.day(today.toEpochDay(), "steps")); assertFalse(d.healthStopped)
    }

    @Test fun `a backup of an empty record is a good one`() {
        val f = File.createTempFile("ebb", ".age"); desk().export(f.path, "correct horse battery"); assertEquals("ok", desk().check(f.path, "correct horse battery").text("state")); f.delete()
    }

    /** Everything in an export that is not locked, as text. */
    private fun Desk.exported(): String {
        val f = File.createTempFile("ebb", ".zip"); export(f.path, null)
        return java.util.zip.ZipFile(f).use { z -> z.entries().toList().joinToString("\n") { it.name + "\n" + z.getInputStream(it).readBytes().decodeToString() } }.also { f.delete() }
    }

    @Test fun `a rule is tried before it is kept, and undone`() {
        val d = desk().month()
        assertEquals("40 of 40 days", d.preview("steps", listOf("device:iphone"), "lead", emptyList()))
        d.keepRule("steps", listOf("device:iphone"), "lead", emptyList()); assertEquals("3,510", d.day(today.toEpochDay(), "steps").text("text"))
        d.undo(); assertEquals("3,750", d.day(today.toEpochDay(), "steps").text("text"))
        d.trust("device:iphone", today.atMs(8, 0, zone), today.atMs(8, 30, zone), "steps"); assertEquals("3,510", d.day(today.toEpochDay(), "steps").text("text"))
    }

    @Test fun `marks open, close and split`() {
        val d = desk().month(); val t = today.toEpochDay()
        d.span("travel", t - 4, t, ""); d.mark(t - 2, "travel")
        fun on(x: Long) = obj(d.today(x, -1))["kinds"]!!.jsonArray.any { it.jsonObject["id"]!!.jsonPrimitive.content == "travel" }
        assertTrue(on(t - 3)); assertFalse(on(t - 2)); assertTrue(on(t - 1)); d.undo(); assertTrue(on(t - 2))
    }

    @Test fun `a Focus becomes hours of the phone line`() {
        val d = desk().month(); val b = Batch(); b.span(today.atMs(9, 10, zone), today.atMs(10, 40, zone)); d.focus(b, today.startMs(zone))
        assertEquals("Focus", obj(d.day(today.toEpochDay(), "steps"))["phone"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun `every screen of the sample draws`() {
        val d = Desk.of(SqlStore(JdbcSql()), true, "t", { zone }, { Instant.fromEpochMilliseconds(now) }).also { it.fill() }
        val out = File("build/sample").apply { mkdirs() }
        fun keep(name: String, s: String?) { assertNotNull(s, name); File(out, "$name.json").writeText(s) }
        keep("today", d.today(0, -1)); keep("weeks", d.weeks()); keep("year", d.year("steps", 0)); keep("measure", d.measure("sleep.minutes", 0, -1)); keep("habits", d.habits(0))
        keep("graph", d.river(false, "", -1, 1f, 0, 0, 0)); keep("sources", d.river(true, "", -1, 1f, 0, 0, 0)); keep("links", d.links()); keep("aside", d.aside()); keep("joins", d.joins("water.ml")); keep("day", d.day(0, "steps")); keep("settings", d.settings()); keep("rule", d.rule("steps")); keep("plan", d.plan()); keep("reminders", d.reminders())
        val l = Json.parseToJsonElement(d.links()).jsonArray.first().jsonObject
        keep("link", d.link(l["a"]!!.jsonPrimitive.content, l["b"]!!.jsonPrimitive.content, l["lag"]!!.jsonPrimitive.content.toInt()))
    }

    @Test fun `the river says what is joined, turns its pages and lets what was put away come back`() {
        val d = Desk.of(SqlStore(JdbcSql()), true, "t", { zone }, { Instant.fromEpochMilliseconds(now) }).also { it.fill() }
        fun river(id: String = "", month: Int = -1, up: Int = 0, sources: Boolean = false) = obj(d.river(sources, id, month, 1f, up, 0, 0))
        fun JsonObject.of(k: String) = this[k]!!.jsonPrimitive.content
        fun JsonObject.list(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
        val r = river(); val main = r["main"]!!.jsonObject.of("key")
        assertEquals(main, r.list("mains").first().of("key")); assertTrue(r.list("streams").isNotEmpty()); assertTrue(r.list("streams").any { it["value"] != null }, "links say what they do")
        r.list("streams").filter { it.of("more") == "0" }.forEach { s -> assertTrue(s.of("aloud").startsWith(s.of("name") + ", ")); assertEquals(River.steps, s["left"]!!.jsonArray.size); assertEquals(s.of("id"), river(s.of("id"))["main"]!!.jsonObject.of("key")) }
        val all = r["links"]!!.jsonObject; val rest = r["others"]!!.jsonObject; assertTrue(all.list("all").size > rest.list("all").size); assertTrue(rest.list("all").none { it.of("a") == main || it.of("b") == main })
        // Months gone by say no numbers, and what is no longer there opens on the first.
        assertTrue(river(main, 2).list("streams").all { it["value"] == null }); assertEquals(main, river("gone")["main"]!!.jsonObject.of("key"))
        val s = river(sources = true); assertTrue(s.of("ruled").toBoolean()); assertTrue(s.list("joined").any { it.of("hint").startsWith("Leads ") }); assertTrue(s.list("mains").first().of("hint").endsWith("sources"))
        val l = all.list("all").first(); d.word(l.of("a"), l.of("b"), "forget", null)
        assertEquals(1, river().list("forgot").size); d.word(l.of("a"), l.of("b"), "", null); assertEquals(0, river().list("forgot").size)
    }

    @Test fun `an empty record has no river`() { val r = obj(desk().river(false, "", -1, 1f, 0, 0, 0)); assertEquals(null, r["main"]); assertEquals("Needs a week of readings.", r["note"]!!.jsonPrimitive.content) }
}
