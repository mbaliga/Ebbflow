package ai.ebbflow.touch

import ai.ebbflow.rhythm.ChangeDetector
import ai.ebbflow.rhythm.DayGroup
import ai.ebbflow.rhythm.DayInPerspective
import ai.ebbflow.rhythm.DayNames
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Numbers as a person reads them. [value]'s `fine` keeps a decimal where two numbers are compared. */
object Show {
    fun value(v: Double, unit: String, fine: Boolean = false): String = when (unit) {
        "min" -> v.roundToInt().let { m -> if (m >= 60) "${m / 60} h ${m % 60}" else "$m min" }
        "min_after_midnight" -> v.roundToInt().mod(1440).let { "%d:%02d".format(it / 60, it % 60) }
        ChangeDetector.DAYS_A_WEEK -> "${plain(v)} a week"
        "fraction" -> "${(v * 100).roundToInt()}%"
        "%" -> "${plain(v)}%"
        "count", "value" -> plain(v)
        "of 5", "of 4" -> plain(v)
        "m" -> if (abs(v) >= 1000) "%.1f km".format(Locale.ROOT, v / 1000) else "${v.roundToInt()} m"
        "ml" -> if (abs(v) >= 1000) "%.2f".format(Locale.ROOT, v / 1000).trimEnd('0').trimEnd('.') + " l" else "${v.roundToInt()} ml"
        "drinks" -> plain(v)
        "°C from usual" -> "%+.1f °C".format(Locale.ROOT, v)
        "per min" -> "${plain(v)} /min"
        else -> (if (fine && abs(v) < 300) "%.1f".format(Locale.ROOT, v).removeSuffix(".0") else plain(v)) + " $unit"
    }

    /** `67 – 72 bpm`: the unit once, and one number when both read the same. */
    fun range(a: Double, b: Double, unit: String): String {
        val x = value(a, unit); val y = value(b, unit)
        val tail = x.substringAfter(' ', "").takeIf { it.isNotEmpty() && unit != "min" && y.endsWith(" $it") }
        return if (x == y) x else if (tail != null) "${x.removeSuffix(" $tail")} – $y" else "$x – $y"
    }

    /** Whole when large, one decimal when small. Thousands are set apart by a thin space, which reads the same everywhere. */
    fun plain(v: Double): String {
        if (abs(v) < 20 && abs(v - v.roundToInt()) >= 0.05) return "%.1f".format(Locale.ROOT, v)
        val n = v.roundToInt(); val s = abs(n).toString()
        val grouped = if (s.length > 4) s.reversed().chunked(3).joinToString("\u2009").reversed() else s
        return if (n < 0) "−$grouped" else grouped
    }

    fun group(g: DayGroup): JsonObject = buildJsonObject {
        put("label", g.label)
        put("days", buildJsonArray { g.days.forEach { (d, v) -> add(JsonArray(listOf(JsonPrimitive(d.toString()), JsonPrimitive(v)))) } })
        g.spread?.let { s -> put("box", numbers(listOf(s.whiskerLow, s.q1, s.median, s.q3, s.whiskerHigh))) }
    }

    /** How a day stands among the days like it, as a code and two numbers. The window has the words. */
    fun stand(p: DayInPerspective): JsonObject = buildJsonObject {
        val n = p.sameWeekday.days.size
        put("n", n); put("weekday", DayNames.full(p.day) + "s"); put("below", p.below); put("above", p.above)
        put("code", when {
            n < 3 -> "few"
            p.below == n -> "highest"
            p.above == n -> "lowest"
            p.below >= p.above && p.below * 4 >= n * 3 -> "high"
            p.above > p.below && p.above * 4 >= n * 3 -> "low"
            else -> "usual"
        })
    }

    fun numbers(v: Collection<Double?>): JsonArray = JsonArray(v.map { it?.let(::JsonPrimitive) ?: JsonNull })
}
