package ai.ebbflow.touch.imports

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import java.time.Instant
import java.time.LocalTime

/** The database of Amazfish, the watch app that runs on Ubuntu Touch itself. It keeps no name for the watch. */
internal class Amazfish(private val db: Sqlite, private val into: Collect) {
    fun read() {
        val ids = mutableListOf<Long>()
        db.each("SELECT DISTINCT device_id FROM mi_band_activity") { ids += it.getLong(1) }
        fun ref(id: Long) = SourceRef("amazfish", if (ids.size < 2) "Amazfish watch" else "Amazfish watch ${ids.indexOf(id) + 1}", DeviceKind.WATCH)
        val only = ref(ids.lastOrNull() ?: 0)
        val nights = db.has("sleep_session", "sleep_session_timestamp", "sleep_start", "sleep_end") && nights(only)
        for (id in ids) {
            val ref = ref(id)
            db.each("SELECT timestamp, steps, heartrate FROM mi_band_activity WHERE device_id = ?", id) { r ->
                val at = r.getLong(1) * 1000
                into.amount(ref, "steps", at, at + Collect.MINUTE_MS, r.getDouble(2))
                into.level(ref, "hr", at, r.getDouble(3))
            }
            if (nights) continue
            val minutes = Gadgetbridge.huamiMinutes(false) { row -> db.each("SELECT timestamp, raw_kind FROM mi_band_activity WHERE device_id = ? ORDER BY timestamp", id) { row(it.getLong(1), it.getInt(2)) } }
            Collect.sleeps(minutes).forEach { (s, stages) -> into.sleep(ref, s.start, s.end, stages) }
        }
        if (db.has("hrv", "hrv_timestamp", "hrv_value"))
            db.each("SELECT hrv_timestamp, hrv_value FROM hrv WHERE hrv_value BETWEEN 1 AND 400") { into.level(only, "hrv.rmssd", it.getLong(1) * 1000, it.getDouble(2)) }
        if (db.has("sports_data", "start_timestamp", "end_timestamp", "kind"))
            db.each("SELECT start_timestamp, end_timestamp, kind, device_id FROM sports_data") { into.workout(ref(it.getLong(4)), Gadgetbridge.activityOf(it.getInt(3)), it.getLong(1) * 1000, it.getLong(2) * 1000) }
    }

    /** Only the moment the session began is a date; the rest are times of day that follow it. */
    private fun nights(ref: SourceRef): Boolean {
        val stages = HashMap<Long, MutableList<Triple<Long, Long, Int>>>()
        if (db.has("sleep_stage", "sleep_session_id", "stage_start", "stage_end", "stage_type"))
            db.each("SELECT sleep_session_id, stage_start, stage_end, stage_type FROM sleep_stage ORDER BY sleep_stage_id") { stages.getOrPut(it.getLong(1)) { mutableListOf() } += Triple(it.getLong(2), it.getLong(3), it.getInt(4)) }
        var any = false
        db.each("SELECT sleep_id, sleep_session_timestamp, sleep_start, sleep_end FROM sleep_session") { r ->
            val from = after(r.getLong(2) * 1000 - Collect.MINUTE_MS, r.getLong(3)); val to = after(from, r.getLong(4))
            var t = from
            val told = stages[r.getLong(1)].orEmpty().mapNotNull { (a, b, type) ->
                val s = after(t - Collect.MINUTE_MS, a); val e = after(s, b)
                if (e > to + Collect.MINUTE_MS) return@mapNotNull null
                t = e
                Span(s, e) to when (type) { 0x2 -> SleepStage.LIGHT; 0x4 -> SleepStage.DEEP; 0x01000000 -> SleepStage.REM; 0x02000000 -> SleepStage.AWAKE; else -> SleepStage.ASLEEP }
            }
            into.sleep(ref, from, to, told); any = true
        }
        return any
    }

    /** The first moment from [ms] on when the clock showed [seconds] past midnight. */
    private fun after(ms: Long, seconds: Long): Long {
        val z = Instant.ofEpochMilli(ms).atZone(into.here)
        val t = z.toLocalDate().atTime(LocalTime.ofSecondOfDay(seconds.coerceIn(0, 86_399))).atZone(into.here)
        return (if (t.isBefore(z)) t.plusDays(1) else t).toInstant().toEpochMilli()
    }
}
