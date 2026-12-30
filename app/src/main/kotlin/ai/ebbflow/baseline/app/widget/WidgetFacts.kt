package ai.ebbflow.baseline.app.widget

import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.HabitsView
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.toEpochDay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToInt

/*
 * What the home screen widgets may say, and nothing more: a few lines the record leaves behind each time it is drawn. No Android in
 * here, so it is tested without a phone. Nothing about how a day compares with others, and nothing about the mind.
 */

/** One thing the person writes down. [opens]: it needs a choice or a number, so a press opens the evening page. */
data class HabitFact(val id: String, val label: String, val done: Boolean, val text: String?, val opens: Boolean)

/** One reading of today: `Steps`, `8,214`, and the same without abbreviations. */
data class RowFact(val key: String, val label: String, val text: String, val aloud: String)

/** One night, by the day it ended on. [mid] is the middle of it in minutes from midnight, before it below zero. */
data class NightFact(val day: Long, val minutes: Int, val mid: Int?)

/** One stretch the headset recorded: when, and how much of its signal was good. [last] is the row it was worked out from. */
data class RecordingFact(val fromMs: Long, val untilMs: Long, val good: Int, val slices: List<Int>, val last: Long)

data class Facts(
    /** The day it speaks of. */
    val day: Long,
    /** When the sources were last read. */
    val readMs: Long = 0,
    val started: Boolean = true,
    val sample: Boolean = false,
    val habits: List<HabitFact> = emptyList(),
    val today: List<RowFact> = emptyList(),
    /** The last seven nights there is something of, oldest first. */
    val nights: List<NightFact> = emptyList(),
    /** The person stopped the headset's minutes: they are hidden everywhere. */
    val eegOff: Boolean = false,
    val recording: RecordingFact? = null,
) {
    fun toJson(): String = JsonObject(mapOf(
        "day" to n(day), "read" to n(readMs), "started" to JsonPrimitive(started), "sample" to JsonPrimitive(sample), "eegOff" to JsonPrimitive(eegOff),
        "habits" to JsonArray(habits.map { o("id" to s(it.id), "label" to s(it.label), "done" to JsonPrimitive(it.done), "text" to JsonPrimitive(it.text), "opens" to JsonPrimitive(it.opens)) }),
        "today" to JsonArray(today.map { o("key" to s(it.key), "label" to s(it.label), "text" to s(it.text), "aloud" to s(it.aloud)) }),
        "nights" to JsonArray(nights.map { o("day" to n(it.day), "min" to n(it.minutes), "mid" to JsonPrimitive(it.mid)) }),
    ) + (recording?.let { mapOf("rec" to o("from" to n(it.fromMs), "until" to n(it.untilMs), "good" to n(it.good), "slices" to JsonArray(it.slices.map(::n)), "last" to n(it.last))) }.orEmpty())).toString()

    companion object {
        const val NIGHTS = 7
        private const val ROWS = 8

        private fun n(v: Number) = JsonPrimitive(v)
        private fun s(v: String) = JsonPrimitive(v)
        private fun o(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))

        /** Null when it is no such file. */
        fun parse(text: String): Facts? = runCatching {
            val f = Json.parseToJsonElement(text).jsonObject
            fun JsonObject.v(k: String) = getValue(k).jsonPrimitive
            fun rows(k: String) = f[k]?.jsonArray.orEmpty().map { it.jsonObject }
            Facts(
                f.v("day").content.toLong(), f["read"]?.jsonPrimitive?.longOrNull ?: 0, f["started"]?.jsonPrimitive?.booleanOrNull ?: true, f["sample"]?.jsonPrimitive?.booleanOrNull ?: false,
                rows("habits").map { HabitFact(it.v("id").content, it.v("label").content, it.v("done").booleanOrNull == true, it["text"]?.jsonPrimitive?.contentOrNull, it.v("opens").booleanOrNull == true) },
                rows("today").map { RowFact(it.v("key").content, it.v("label").content, it.v("text").content, it.v("aloud").content) },
                rows("nights").map { NightFact(it.v("day").content.toLong(), it.v("min").content.toInt(), it["mid"]?.jsonPrimitive?.intOrNull) },
                f["eegOff"]?.jsonPrimitive?.booleanOrNull ?: false,
                f["rec"]?.jsonObject?.let { r -> RecordingFact(r.v("from").content.toLong(), r.v("until").content.toLong(), r.v("good").content.toInt(), r.getValue("slices").jsonArray.mapNotNull { it.jsonPrimitive.intOrNull }, r.v("last").content.toLong()) },
            )
        }.getOrNull()

        /** Of the record as it is drawn now. What is sensitive, or holds something sensitive, never gets as far as a home screen, shown or not. */
        fun of(a: Analysis?, view: HabitsView?, started: Boolean, sample: Boolean, readMs: Long, eegOff: Boolean, recording: RecordingFact?, now: Long): Facts {
            if (a == null || !started || sample) return Facts(a?.today?.toEpochDay() ?: now, started = started, sample = sample)
            val mixed = a.mine.mixed
            fun kept(key: String) = key !in Signals.SENSITIVE && key !in mixed
            val habits = view?.rows.orEmpty().filter { it.how != HabitHow.AUTOMATIC && kept(it.key) }.map { r ->
                HabitFact(r.id, r.label, r.today != null, r.texts.getOrNull(view!!.today)?.takeIf { r.how != HabitHow.DONE }, r.how == HabitHow.SCALE || Habits.typed(r.key))
            }
            // In the app's own fixed order: what stands out today is not brought to the front out here.
            val main = a.views.main(); val written = a.mine.habits.filter { it.how != HabitHow.AUTOMATIC }.map { it.key }.toSet()
            val rows = a.views.today().rows.filter { r -> r.value != null && kept(r.key) && r.key !in written && ASIDE.none(r.key::startsWith) }.sortedBy { r -> main.indexOf(r.key) }
                .take(ROWS).map { r -> RowFact(r.key, r.label, r.text, "${r.label}, ${Say.aloud(r.key, r.value!!)}") }
            val asleep = if (kept(SLEEP) && SLEEP !in a.mine.hidden) a.days.days(SLEEP) else emptyMap(); val mids = a.days.days(MIDDLE)
            val nights = (NIGHTS - 1 downTo 0).mapNotNull { i -> val d = a.today.minusDays(i); asleep[d]?.takeIf { it > 0 }?.let { NightFact(d.toEpochDay(), it.roundToInt(), mids[d]?.let(::fromMidnight)) } }
            return Facts(a.today.toEpochDay(), readMs, habits = habits, today = rows, nights = nights, eegOff = eegOff, recording = recording.takeIf { !eegOff })
        }

        /** 1,430 minutes is ten to midnight: 10 before it. A sleep by day stays after it. */
        internal fun fromMidnight(minutes: Double): Int = minutes.roundToInt().mod(1440).let { if (it > 1080) it - 1440 else it }

        private const val SLEEP = "sleep.minutes"
        private const val MIDDLE = "sleep.midpoint"
        /** Names of apps tell on a person, and nights and the headset have widgets of their own. */
        private val ASIDE = listOf("app.", "sleep.", "eeg.")
    }
}

/** Finds the last recording in the headset's minutes. */
object Recordings {
    /** One minute of quality rows: its first and last moment, how many, and their mean share of good signal. */
    class Minute(val firstMs: Long, val lastMs: Long, val rows: Int, val good: Double)

    /** Longer without a row than this and it was another recording. */
    const val GAP_MS = 30_000L
    const val SLICES = 16

    /** [minutes] in order of time. */
    fun last(minutes: List<Minute>, lastRow: Long): RecordingFact? {
        if (minutes.isEmpty()) return null
        var from = minutes.size - 1
        while (from > 0 && minutes[from].firstMs - minutes[from - 1].lastMs <= GAP_MS) from--
        val own = minutes.subList(from, minutes.size); val n = own.sumOf { it.rows }
        fun mean(m: List<Minute>) = (m.sumOf { it.good * it.rows } / m.sumOf { it.rows } * 100).roundToInt().coerceIn(0, 100)
        val k = minOf(SLICES, own.size)
        return if (n == 0) null else RecordingFact(own.first().firstMs, own.last().lastMs, mean(own), (0 until k).map { i -> mean(own.subList(i * own.size / k, (i + 1) * own.size / k)) }, lastRow)
    }
}

/** What is remembered of the headset between two runs of the app. Never its name: a person may have named it after themselves. */
data class LinkFact(val live: Boolean = false, val sinceMs: Long = 0, val battery: Int? = null, val readMs: Long = 0) {
    fun toJson(): String = JsonObject(mapOf("live" to JsonPrimitive(live), "since" to JsonPrimitive(sinceMs), "battery" to JsonPrimitive(battery), "read" to JsonPrimitive(readMs))).toString()

    /** After the link changed. The headset tells its battery once, just before the stream opens ([opening]). */
    fun next(recording: Boolean, opening: Boolean, told: Int?, now: Long): LinkFact {
        val l = if (recording != live) copy(live = recording, sinceMs = now) else this
        return if (opening && told != null) l.copy(battery = told.coerceIn(0, 100), readMs = now) else l
    }

    companion object {
        fun parse(text: String): LinkFact? = runCatching {
            val f = Json.parseToJsonElement(text).jsonObject
            LinkFact(f["live"]?.jsonPrimitive?.booleanOrNull ?: false, f["since"]?.jsonPrimitive?.longOrNull ?: 0, f["battery"]?.jsonPrimitive?.doubleOrNull?.roundToInt(), f["read"]?.jsonPrimitive?.longOrNull ?: 0)
        }.getOrNull()
    }
}
