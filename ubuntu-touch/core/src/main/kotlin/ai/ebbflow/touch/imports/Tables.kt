package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import java.io.BufferedReader
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Rows of a comma-separated file, with quotes as spreadsheets write them. */
internal class Csv(private val input: BufferedReader) {
    fun row(): List<String>? {
        var line = input.readLine() ?: return null
        val out = mutableListOf<String>(); val cell = StringBuilder(); var quoted = false; var i = 0; var lines = 0
        while (true) {
            if (i >= line.length) {
                if (!quoted) break
                line = input.readLine() ?: break // a line break inside quotes
                if (++lines > 1000) throw CannotRead("damaged")
                cell.append('\n'); i = 0; continue
            }
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cell.toString().trim(); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        out += cell.toString().trim()
        return out
    }
}

/**
 * Samsung Health's own export: one table a file, the first line names the table and the second its columns.
 * Column names carry the table's name in some files and not in others, so only their last word is used.
 */
internal class Samsung(private val into: Collect) {
    private val devices = HashMap<String, SourceRef>()
    private val sleeps = mutableListOf<Triple<Span, SourceRef, Pair<String, String>>>()
    private val stages = HashMap<String, MutableList<Pair<Span, SleepStage>>>()

    fun wants(name: String) = TABLES.any { it in name } && name.endsWith(".csv")
    /** Devices first, so that every reading finds the name of what took it. */
    fun order(name: String) = if ("device_profile" in name) 0 else 1

    fun read(name: String, text: BufferedReader) {
        val table = TABLES.first { it in name }
        text.readLine() ?: return
        val csv = Csv(text)
        val head = csv.row()?.map { it.substringAfterLast('.') } ?: return
        fun List<String>.of(c: String) = head.indexOf(c).let { getOrNull(it) }.orEmpty()
        while (true) {
            val r = csv.row() ?: break
            if (table == "device_profile") {
                val title = r.of("name").ifEmpty { r.of("model") }
                val kind = when (r.of("device_group")) { "360001" -> DeviceKind.PHONE; "360003" -> if ("Ring" in title) DeviceKind.RING else if ("Fit" in title) DeviceKind.BAND else DeviceKind.WATCH; else -> DeviceKind.UNKNOWN }
                if (title.isNotEmpty()) devices[r.of("deviceuuid")] = SourceRef("samsung.health", title.take(80), kind)
                continue
            }
            val offset = offset(r.of("time_offset"))
            val at = time(r.of("start_time"), offset) ?: continue; val until = time(r.of("end_time"), offset) ?: at
            val ref = devices[r.of("deviceuuid")] ?: SourceRef("samsung.health", null, DeviceKind.UNKNOWN); val zone = into.zone(offset, at)
            when (table) {
                "pedometer_step_count" -> {
                    into.amount(ref, "steps", at, until, r.of("count").toDoubleOrNull() ?: 0.0, zone)
                    into.amount(ref, "distance", at, until, r.of("distance").toDoubleOrNull() ?: 0.0, zone)
                }
                "tracker.heart_rate" -> into.level(ref, "hr", at, r.of("heart_rate").toDoubleOrNull() ?: 0.0, zone)
                "sleep_stage" -> when (r.of("stage")) { "40001" -> SleepStage.AWAKE; "40002" -> SleepStage.LIGHT; "40003" -> SleepStage.DEEP; "40004" -> SleepStage.REM; else -> null }
                    ?.let { if (until > at) stages.getOrPut(r.of("sleep_id")) { mutableListOf() } += Span(at, until) to it }
                "shealth.sleep." -> if (until > at) sleeps += Triple(Span(at, until), ref, r.of("datauuid") to zone)
                "shealth.exercise." -> into.workout(ref, when (r.of("exercise_type")) { "1001" -> "walking"; "1002" -> "running"; "11007" -> "cycling"; "13001" -> "hiking"; "14001" -> "swimming"; "15002" -> "strength"; "9002" -> "yoga"; else -> "other" }, at, until, zone)
            }
        }
    }

    fun close() = sleeps.forEach { (s, ref, id) -> into.sleep(ref, s.start, s.end, stages[id.first].orEmpty(), id.second) }

    private fun offset(text: String) = text.removePrefix("UTC").takeIf { it.isNotBlank() }?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }
    /** Written in universal time; the offset says where the person was. */
    private fun time(text: String, offset: ZoneOffset?): Long? = text.toLongOrNull() ?: runCatching { LocalDateTime.parse(text, TIME).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()

    companion object {
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.SSS]")
        private val TABLES = listOf("device_profile", "pedometer_step_count", "tracker.heart_rate", "sleep_stage", "shealth.sleep.", "shealth.exercise.")
    }
}

/**
 * A plain table anyone can make: `signal,start,end,value,device,kind`. Only signal, start and value (or
 * end, for sleep and workouts) are needed. Times are ISO 8601; one without an offset is the phone's own time.
 */
internal class PlainTable(private val into: Collect) {
    fun read(text: BufferedReader): Int {
        val csv = Csv(text); val head = csv.row()?.map { it.lowercase().removePrefix("\uFEFF") } ?: throw CannotRead("unknown")
        if (!isHead(head)) throw CannotRead("unknown")
        fun List<String>.of(c: String) = head.indexOf(c).let { getOrNull(it) }.orEmpty()
        val sleeps = HashMap<SourceRef, MutableList<Pair<Span, SleepStage>>>(); var skipped = 0
        while (true) {
            val r = csv.row() ?: break
            if (r.all { it.isEmpty() }) continue
            val from = moment(r.of("start")); val key = r.of("signal").lowercase()
            val kind = DeviceKind.entries.firstOrNull { it.name.equals(r.of("kind"), ignoreCase = true) } ?: DeviceKind.UNKNOWN
            val ref = SourceRef("table", r.of("device").take(80).ifEmpty { "Table" }, kind)
            val value = r.of("value").toDoubleOrNull()
            if (from == null) { skipped++; continue }
            val (at, zone) = from; val until = moment(r.of("end"))?.first ?: at
            when {
                key == "sleep" && until > at -> sleeps.getOrPut(ref) { mutableListOf() } += Span(at, until) to (SleepStage.entries.firstOrNull { it.name.equals(r.of("value"), ignoreCase = true) } ?: SleepStage.ASLEEP)
                key.startsWith("workout") && until > at -> into.workout(ref, key.substringAfter(':', "other").ifEmpty { "other" }, at, until, zone)
                Collect.knows(key) && value != null -> if (key == "hr.resting") into.once(ref, key, at, value, zone = zone) else if (Collect.isLevel(key)) into.level(ref, key, at, value, zone) else into.amount(ref, key, at, until, value, zone)
                else -> skipped++
            }
        }
        for ((ref, rows) in sleeps) Collect.sleeps(rows).forEach { (s, stages) -> into.sleep(ref, s.start, s.end, stages) }
        return skipped + into.refused
    }

    private fun moment(text: String): Pair<Long, String>? {
        val t = text.replace(' ', 'T')
        runCatching { OffsetDateTime.parse(t) }.getOrNull()?.let { o -> val ms = o.toInstant().toEpochMilli(); return ms to into.zone(o.offset, ms) }
        val local = runCatching { LocalDateTime.parse(t) }.getOrNull() ?: runCatching { LocalDate.parse(t).atTime(12, 0) }.getOrNull() ?: return null
        return local.atZone(into.here).toInstant().toEpochMilli() to into.here.id
    }

    companion object { fun isHead(head: List<String>) = "signal" in head && "start" in head }
}
