package ai.ebbflow.touch

import ai.ebbflow.rhythm.DayGroup
import ai.ebbflow.rhythm.Say
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What [Say] does not cover: ranges, a decimal where two numbers are compared, and days for a drawing. */
internal object Show {
    fun fine(key: String, v: Double, unit: String): String = if (unit in listOf("bpm", "ms") && abs(v) < 300) "%.1f".format(Locale.ROOT, v).removeSuffix(".0") + " $unit" else Say.value(key, v, unit)

    /** `67 to 72 bpm`: the unit once, and one number when both read the same. */
    fun range(key: String, a: Double, b: Double, unit: String): String {
        val x = Say.value(key, a, unit); val y = Say.value(key, b, unit)
        val tail = x.substringAfter(' ', "").takeIf { it.isNotEmpty() && ' ' !in it && x.first().isDigit() && !(" h" in x) && y.endsWith(" $it") && !(" h" in y) }
        return if (x == y) x else if (tail != null) "${x.removeSuffix(" $tail")} to $y" else "$x to $y"
    }

    fun group(g: DayGroup): JsonObject = buildJsonObject {
        put("label", g.label)
        put("days", buildJsonArray { g.days.forEach { (d, v) -> add(JsonArray(listOf(JsonPrimitive(d.toString()), JsonPrimitive(v)))) } })
        g.spread?.let { s -> put("box", numbers(listOf(s.whiskerLow, s.q1, s.median, s.q3, s.whiskerHigh))) }
    }

    fun numbers(v: Collection<Double?>): JsonArray = JsonArray(v.map { it?.let(::JsonPrimitive) ?: JsonNull })
}
