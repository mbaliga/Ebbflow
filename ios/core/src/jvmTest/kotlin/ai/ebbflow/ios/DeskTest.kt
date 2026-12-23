package ai.ebbflow.ios

import ai.ebbflow.rhythm.*
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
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
    private fun desk(store: RecordStore = SqlStore(JdbcSql())) = Desk.of(store, false, "t", { zone }, { Instant.fromEpochMilliseconds(now) })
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
        follow(b, today.minusDays(days).startMs(zone), now, "steps"); follow(sleep, today.minusDays(days + 1).atMs(12, 0, zone), now, "sleep."); settle()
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
        d.follow(Batch(), today.startMs(zone), now, "steps"); d.settle()
        assertEquals("–", d.day(today.toEpochDay(), "steps").text("text"))
    }

    @Test fun `a tap keeps its own moment and can be taken back`() {
        val d = desk().month(); d.keepIdea("water.ml"); d.keepIdea("energy.felt")
        d.log("water.ml", 250.0, now - 7_200_000); d.log("water.ml", 250.0, now - 60_000)
        fun row(k: String) = obj(d.habits())["rows"]!!.jsonArray.map { it.jsonObject }.first { it["key"]!!.jsonPrimitive.content == k }
        assertEquals("500", row("water.ml")["today"]!!.jsonPrimitive.content.substringBefore('.')); d.undo()
        assertEquals("250", row("water.ml")["today"]!!.jsonPrimitive.content.substringBefore('.'))
        d.log("energy.felt", 4.0, now); d.log("energy.felt", 2.0, now); assertEquals("Low", row("energy.felt")["text"]!!.jsonPrimitive.content)
        d.undo(); assertEquals("Good", row("energy.felt")["text"]!!.jsonPrimitive.content)
    }

    @Test fun `a locked backup opens on another phone with everything in it`() {
        val d = desk().month(); d.addHabit("Evening walk"); d.log("habit.evening-walk", 1.0, now); d.mark(today.toEpochDay(), "travel"); d.main("device:oura-ring-4")
        val f = File.createTempFile("ebb", ".age"); d.export(f.path, "correct horse battery")
        assertEquals("locked", d.check(f.path, null).text("state")); assertEquals("wrong", d.check(f.path, "nope").text("state"))
        val found = d.check(f.path, "correct horse battery"); assertEquals("ok", found.text("state"))
        val e = desk(); assertTrue(e.empty); e.restore(f.path, "correct horse battery")
        for (k in listOf("steps", "sleep.minutes")) assertEquals(d.day(today.toEpochDay(), k), e.day(today.toEpochDay(), k))
        assertEquals(d.habits(), e.habits()); assertEquals(d.today(0, -1), e.today(0, -1)); assertEquals(d.settings(), e.settings())
        f.writeText("nothing"); assertEquals("bad", d.check(f.path, null).text("state")); f.delete()
        e.deleteEverything(); assertTrue(e.empty); assertEquals("0", e.settings().text("readings"))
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
        val d = Desk.of(MemoryStore(), true, "t", { zone }, { Instant.fromEpochMilliseconds(now) }).also { it.fill() }
        val out = File("build/sample").apply { mkdirs() }
        fun keep(name: String, s: String?) { assertNotNull(s, name); File(out, "$name.json").writeText(s) }
        keep("today", d.today(0, -1)); keep("weeks", d.weeks()); keep("year", d.year("steps", 0)); keep("measure", d.measure("sleep.minutes", 0, -1)); keep("habits", d.habits())
        keep("graph", d.graph()); keep("sources", d.sourceGraph()); keep("links", d.links()); keep("day", d.day(0, "steps")); keep("settings", d.settings()); keep("rule", d.rule("steps")); keep("plan", d.plan()); keep("reminders", d.reminders())
        val l = Json.parseToJsonElement(d.links()).jsonArray.first().jsonObject
        keep("link", d.link(l["a"]!!.jsonPrimitive.content, l["b"]!!.jsonPrimitive.content, l["lag"]!!.jsonPrimitive.content.toInt()))
    }
}
