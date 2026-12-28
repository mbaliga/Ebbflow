package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import java.time.Instant
import java.time.LocalDate

/**
 * Gadgetbridge's database, as its own export writes it. It holds data of many watches, bands and rings,
 * each kind in tables of its own, and names every device it was paired with.
 *
 * Steps and heart rate are read from every table that has them. Sleep is written differently by each
 * maker, so only the kinds listed in [sleep] are read; for another one the steps still come in.
 */
internal class Gadgetbridge(private val db: Sqlite, private val into: Collect) {
    private class Device(val ref: SourceRef, val type: String)
    private val devices = HashMap<Long, Device>()

    fun read() {
        db.each("SELECT * FROM DEVICE") { r ->
            val alias = r.getString("ALIAS").orEmpty().trim(); val name = r.getString("NAME").orEmpty().trim()
            val type = r.getString("TYPE_NAME").orEmpty()
            devices[r.getLong("_id")] = Device(SourceRef("gadgetbridge", alias.ifEmpty { name }.ifEmpty { "Watch" }.take(80), kind(type, name)), type)
        }
        for ((id, d) in devices) {
            db.tables.keys.filter { it.endsWith("ACTIVITY_SAMPLE") && db.has(it, "TIMESTAMP", "DEVICE_ID", "STEPS") }.forEach { activity(it, id, d) }
            db.tables.keys.filter { it.endsWith("HEART_RATE_SAMPLE") && db.has(it, "TIMESTAMP", "DEVICE_ID", "HEART_RATE") }.forEach { t ->
                db.each("SELECT TIMESTAMP, HEART_RATE FROM $t WHERE DEVICE_ID = ?", id) { into.level(d.ref, "hr", it.getLong(1), it.getDouble(2)) }
            }
            db.tables.keys.filter { it.endsWith("HEART_RATE_RESTING_SAMPLE") && db.has(it, "TIMESTAMP", "DEVICE_ID", "HEART_RATE") }.forEach { t ->
                db.each("SELECT TIMESTAMP, HEART_RATE FROM $t WHERE DEVICE_ID = ? AND HEART_RATE BETWEEN 25 AND 150", id) { into.once(d.ref, "hr.resting", it.getLong(1), it.getDouble(2)) }
            }
            if (db.has("GARMIN_HRV_VALUE_SAMPLE", "TIMESTAMP", "DEVICE_ID", "VALUE"))
                db.each("SELECT TIMESTAMP, VALUE FROM GARMIN_HRV_VALUE_SAMPLE WHERE DEVICE_ID = ? AND VALUE BETWEEN 1 AND 400", id) { into.level(d.ref, "hrv.rmssd", it.getLong(1), it.getDouble(2)) }
            if (db.has("BASE_ACTIVITY_SUMMARY", "START_TIME", "END_TIME", "ACTIVITY_KIND", "DEVICE_ID"))
                db.each("SELECT START_TIME, END_TIME, ACTIVITY_KIND FROM BASE_ACTIVITY_SUMMARY WHERE DEVICE_ID = ?", id) { into.workout(d.ref, activityOf(it.getInt(3)), it.getLong(1), it.getLong(2)) }
            sleep(id, d)
        }
    }

    private fun activity(table: String, id: Long, d: Device) {
        val heart = if (db.has(table, "HEART_RATE")) "HEART_RATE" else "0"
        // Huawei writes each stretch twice, as a start and as an end that looks back at it.
        val span = db.has(table, "OTHER_TIMESTAMP")
        val where = if (span) " AND TIMESTAMP <= OTHER_TIMESTAMP" else ""
        val runningTotal = table in RUNNING_TOTAL
        var day: LocalDate? = null; var before = 0.0
        db.each("SELECT TIMESTAMP, STEPS, $heart, ${if (span) "OTHER_TIMESTAMP" else "TIMESTAMP + 60"} FROM $table WHERE DEVICE_ID = ?$where ORDER BY TIMESTAMP", id) { r ->
            val at = r.getLong(1) * 1000; var steps = r.getDouble(2)
            if (steps > 0) {
                if (runningTotal) {
                    val today = Instant.ofEpochMilli(at).atZone(into.here).toLocalDate()
                    if (today != day) { day = today; before = 0.0 }
                    val total = steps
                    steps = if (total >= before) total - before else total
                    before = total
                }
                into.amount(d.ref, "steps", at, maxOf(r.getLong(4) * 1000, at + Collect.MINUTE_MS), steps)
            }
            into.level(d.ref, "hr", at, r.getDouble(3))
        }
    }

    private fun sleep(id: Long, d: Device) {
        sessions(id, d, "XIAOMI_SLEEP_TIME_SAMPLE", stages(id, "XIAOMI_SLEEP_STAGE_SAMPLE", 0) { when (it) { 2 -> SleepStage.DEEP; 3 -> SleepStage.LIGHT; 4 -> SleepStage.REM; else -> SleepStage.AWAKE } })
        sessions(id, d, "COLMI_SLEEP_SESSION_SAMPLE", stages(id, "COLMI_SLEEP_STAGE_SAMPLE", Collect.MINUTE_MS) { when (it) { 2 -> SleepStage.LIGHT; 3 -> SleepStage.DEEP; 4 -> SleepStage.REM; 5 -> SleepStage.AWAKE; else -> null } })
        sessions(id, d, "CMF_SLEEP_SESSION_SAMPLE", stages(id, "CMF_SLEEP_STAGE_SAMPLE", 1000L) { when (it) { 1 -> SleepStage.DEEP; 2 -> SleepStage.LIGHT; 3 -> SleepStage.REM; else -> null } })
        garmin(id, d)
        if (db.has("HUAMI_EXTENDED_ACTIVITY_SAMPLE", "RAW_KIND", "DEEP_SLEEP", "REM_SLEEP")) {
            val minutes = mutableListOf<Pair<Span, SleepStage>>()
            db.each("SELECT TIMESTAMP, DEEP_SLEEP, REM_SLEEP FROM HUAMI_EXTENDED_ACTIVITY_SAMPLE WHERE DEVICE_ID = ? AND RAW_KIND = 120 ORDER BY TIMESTAMP", id) { r ->
                val stage = if (r.getInt(3) and 127 > 55) SleepStage.REM else if (r.getInt(2) and 127 > 42) SleepStage.DEEP else SleepStage.LIGHT
                minutes += minute(r.getLong(1)) to stage
            }
            joined(d, minutes)
        }
        if (db.has("MI_BAND_ACTIVITY_SAMPLE", "RAW_KIND")) joined(d, huamiMinutes(d.type == "MIBAND") { row -> db.each("SELECT TIMESTAMP, RAW_KIND FROM MI_BAND_ACTIVITY_SAMPLE WHERE DEVICE_ID = ? ORDER BY TIMESTAMP", id) { row(it.getLong(1), it.getInt(2)) } })
        if (db.has("HUAWEI_ACTIVITY_SAMPLE", "RAW_KIND", "OTHER_TIMESTAMP")) {
            val spans = mutableListOf<Pair<Span, SleepStage>>()
            db.each("SELECT TIMESTAMP, OTHER_TIMESTAMP, RAW_KIND FROM HUAWEI_ACTIVITY_SAMPLE WHERE DEVICE_ID = ? AND RAW_KIND IN (6, 7) AND TIMESTAMP < OTHER_TIMESTAMP ORDER BY TIMESTAMP", id) { r ->
                spans += Span(r.getLong(1) * 1000, r.getLong(2) * 1000) to if (r.getInt(3) == 7) SleepStage.DEEP else SleepStage.LIGHT
            }
            joined(d, spans)
        }
    }

    private fun joined(d: Device, minutes: List<Pair<Span, SleepStage>>) = Collect.sleeps(minutes).forEach { (s, stages) -> into.sleep(d.ref, s.start, s.end, stages) }

    /** [unit] is what a stage's duration is counted in; 0 when a stage lasts until the next one. */
    private fun stages(id: Long, table: String, unit: Long, of: (Int) -> SleepStage?): List<Pair<Span, SleepStage>> {
        if (!db.has(table, "TIMESTAMP", "DEVICE_ID", "STAGE")) return emptyList()
        val rows = mutableListOf<Triple<Long, Long, SleepStage>>()
        db.each("SELECT TIMESTAMP, STAGE, ${if (unit > 0) "DURATION" else "0"} FROM $table WHERE DEVICE_ID = ? ORDER BY TIMESTAMP", id) { r ->
            of(r.getInt(2))?.let { rows += Triple(r.getLong(1), r.getLong(3) * unit, it) }
        }
        return rows.mapIndexed { i, (at, length, stage) -> Span(at, if (unit > 0) at + maxOf(0, length) else rows.getOrNull(i + 1)?.first ?: (at + Collect.DAY_MS)) to stage }
    }

    private fun sessions(id: Long, d: Device, table: String, stages: List<Pair<Span, SleepStage>>) {
        if (!db.has(table, "TIMESTAMP", "DEVICE_ID", "WAKEUP_TIME")) return
        db.each("SELECT TIMESTAMP, WAKEUP_TIME FROM $table WHERE DEVICE_ID = ? AND WAKEUP_TIME > TIMESTAMP ORDER BY TIMESTAMP", id) { r ->
            val s = Span(r.getLong(1), r.getLong(2))
            into.sleep(d.ref, s.start, s.end, stages.filter { it.first.overlaps(s) })
        }
    }

    /** Garmin marks where a sleep starts and stops, and stamps each stage with the moment it ended. */
    private fun garmin(id: Long, d: Device) {
        if (!db.has("GARMIN_EVENT_SAMPLE", "TIMESTAMP", "EVENT", "EVENT_TYPE", "DEVICE_ID")) return
        val ends = mutableListOf<Pair<Long, SleepStage>>()
        if (db.has("GARMIN_SLEEP_STAGE_SAMPLE", "TIMESTAMP", "STAGE", "DEVICE_ID"))
            db.each("SELECT TIMESTAMP, STAGE FROM GARMIN_SLEEP_STAGE_SAMPLE WHERE DEVICE_ID = ? ORDER BY TIMESTAMP", id) { r ->
                when (r.getInt(2)) { 1 -> SleepStage.AWAKE; 2 -> SleepStage.LIGHT; 3 -> SleepStage.DEEP; 4 -> SleepStage.REM; else -> null }?.let { ends += r.getLong(1) to it }
            }
        var start: Long? = null
        db.each("SELECT TIMESTAMP, EVENT_TYPE FROM GARMIN_EVENT_SAMPLE WHERE DEVICE_ID = ? AND EVENT = 74 ORDER BY TIMESTAMP", id) { r ->
            val at = r.getLong(1); val from = start
            if (r.getInt(2) == 0) start = at
            else if (from != null) {
                var last: Long = from
                val stages = ends.filter { it.first > from && it.first <= at }.map { (end, stage) -> (Span(last, end) to stage).also { last = end } }
                into.sleep(d.ref, from, at, stages); start = null
            }
        }
    }

    companion object {
        /** These count up through the day, so a reading is what was added since the one before. */
        private val RUNNING_TOTAL = setOf("GARMIN_ACTIVITY_SAMPLE", "CMF_ACTIVITY_SAMPLE")

        fun minute(seconds: Long) = Span(seconds * 1000, seconds * 1000 + Collect.MINUTE_MS)

        /**
         * Older Huami bands and watches put what the wearer did in the low four bits: 9 is light sleep, 11 deep.
         * 0 and 10 mean "as before". The very first Mi Band used 5 and 4 instead, and newer watches write 120.
         */
        fun huamiMinutes(first: Boolean, rows: ((Long, Int) -> Unit) -> Unit): List<Pair<Span, SleepStage>> {
            val out = mutableListOf<Pair<Span, SleepStage>>(); var last: SleepStage? = null
            rows { at, raw ->
                last = when {
                    first -> when (raw) { 5 -> SleepStage.LIGHT; 4 -> SleepStage.DEEP; else -> null }
                    raw == 120 -> SleepStage.ASLEEP
                    else -> when (raw and 0xf) { 9 -> SleepStage.LIGHT; 11 -> SleepStage.DEEP; 0, 10 -> last; else -> null }
                }
                last?.let { out += minute(at) to it }
            }
            return out
        }

        fun kind(type: String, name: String): DeviceKind {
            val t = "$type $name".uppercase()
            return when {
                "COLMI" in t || Regex("\\bRING\\b").containsMatchIn(t) -> DeviceKind.RING
                "SCALE" in t -> DeviceKind.SCALE
                "BAND" in t -> DeviceKind.BAND
                else -> DeviceKind.WATCH
            }
        }

        /** Gadgetbridge's numbers for the kinds of workout a rule can name. */
        fun activityOf(kind: Int): String = when (kind) {
            0x10, 0x100 -> "running"
            0x20, 0x04000012 -> "walking"
            0x400000, 0x040000e2 -> "hiking"
            0x80, 0x800, 0x04000003, 0x04000004 -> "cycling"
            0x40, 0x400, 0x0400000a -> "swimming"
            0x200000 -> "strength"
            0x4000 -> "yoga"
            else -> "other"
        }
    }
}
