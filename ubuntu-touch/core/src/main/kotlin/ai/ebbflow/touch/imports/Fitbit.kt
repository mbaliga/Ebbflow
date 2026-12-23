package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The Fitbit files in a Google Takeout. Minutes are stamped in universal time and sleep in local time. */
internal class Fitbit(private val into: Collect) {
    private val ref = SourceRef("fitbit", "Fitbit", DeviceKind.BAND)

    fun wants(name: String) = NAME.containsMatchIn(name)

    fun read(name: String, text: String) {
        val kind = NAME.find(name)?.groupValues?.get(1) ?: return
        val rows = (runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: throw CannotRead("damaged")) as? JsonArray ?: return
        for (r in rows) {
            val o = r as? JsonObject ?: continue
            if (kind == "sleep") { sleep(o); continue }
            val at = o["dateTime"].text()?.let { runCatching { LocalDateTime.parse(it, TIME) }.getOrNull() }?.toInstant(ZoneOffset.UTC)?.toEpochMilli() ?: continue
            when (kind) {
                "steps" -> into.amount(ref, "steps", at, at + Collect.MINUTE_MS, o["value"].number() ?: continue)
                "distance" -> into.amount(ref, "distance", at, at + Collect.MINUTE_MS, (o["value"].number() ?: continue) / 100) // centimetres
                "heart_rate" -> into.level(ref, "hr", at, (o["value"] as? JsonObject)?.get("bpm").number() ?: continue)
                "resting_heart_rate" -> (o["value"] as? JsonObject)?.get("value").number()?.takeIf { it > 25 }?.let {
                    // A day's figure, stamped at midnight: it belongs to that date wherever the person was.
                    val local = LocalDateTime.parse(o["dateTime"].text()!!, TIME).toLocalDate().atTime(8, 0)
                    into.once(ref, "hr.resting", local.atZone(into.here).toInstant().toEpochMilli(), it)
                }
            }
        }
    }

    private fun sleep(o: JsonObject) {
        fun local(t: String?) = t?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.atZone(into.here)?.toInstant()?.toEpochMilli()
        val from = local(o["startTime"].text()) ?: return; val to = local(o["endTime"].text()) ?: return
        val stages = ((o["levels"] as? JsonObject)?.get("data") as? JsonArray).orEmpty().mapNotNull { e ->
            val s = e as? JsonObject ?: return@mapNotNull null
            val at = local(s["dateTime"].text()) ?: return@mapNotNull null
            val stage = when (s["level"].text()) {
                "deep" -> SleepStage.DEEP; "rem" -> SleepStage.REM; "light" -> SleepStage.LIGHT; "asleep" -> SleepStage.ASLEEP
                "wake", "awake", "restless" -> SleepStage.AWAKE; else -> return@mapNotNull null
            }
            Span(at, at + ((s["seconds"].number() ?: 0.0) * 1000).toLong().coerceAtLeast(0)) to stage
        }
        into.sleep(ref, from, to, stages)
    }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.number() = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    private companion object {
        val NAME = Regex("(?:^|/)(steps|distance|heart_rate|resting_heart_rate|sleep)-\\d{4}-\\d{2}-\\d{2}\\.json$")
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yy HH:mm:ss")
    }
}
