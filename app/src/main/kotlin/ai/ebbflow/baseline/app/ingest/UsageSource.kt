package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Signals
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import java.time.Instant
import java.time.ZoneId

/**
 * Reads which app was in the foreground, and when, from Usage Access. On the phone only; the person
 * turns it on in Settings and can turn it off there at any time.
 *
 * Foreground time is split into the clock hours it fell in, so the hourly rhythm of phone use is real:
 * per hour, `screen.minutes` (all apps), `app.sessions` (switches into an app) and
 * `app.minutes:<package>` per app. Android keeps detailed events for about a week; older days come from
 * its daily totals, at day resolution, so they never pretend to have an hour.
 */
class UsageSource(private val context: Context) {

    fun allowed(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun settingsIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    data class Result(val observations: List<Observation>, val labels: Map<String, String>)

    fun read(since: Instant, now: Instant = Instant.now()): Result {
        if (!allowed()) return Result(emptyList(), emptyMap())
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val zone = ZoneId.systemDefault()
        val sessions = foregroundSessions(usm.queryEvents(since.toEpochMilli(), now.toEpochMilli()), now.toEpochMilli())

        val minutes = HashMap<Pair<String, Long>, Double>() // (package, hour start) -> minutes
        val starts = HashMap<Long, Int>() // hour start -> sessions begun
        for (s in sessions) {
            starts.merge(hourStart(s.startMs, zone), 1, Int::plus)
            var t = s.startMs
            while (t < s.endMs) {
                val hour = hourStart(t, zone)
                val end = minOf(s.endMs, hour + HOUR_MS)
                minutes.merge(s.pkg to hour, (end - t) / 60_000.0, Double::plus)
                t = end
            }
        }

        val out = mutableListOf<Observation>()
        val labels = HashMap<String, String>()
        minutes.forEach { (key, min) ->
            val (pkg, hour) = key
            val signal = Signals.APP_MINUTES_PREFIX + keyFor(pkg)
            labels[signal] = labelFor(pkg)
            out += obs(signal, hour, hour + HOUR_MS, min, "min", Resolution.SAMPLE, zone)
        }
        minutes.entries.groupBy({ it.key.second }, { it.value }).forEach { (hour, mins) ->
            out += obs(Signals.SCREEN_MINUTES.key, hour, hour + HOUR_MS, mins.sum(), "min", Resolution.SAMPLE, zone)
        }
        starts.forEach { (hour, n) ->
            out += obs(Signals.APP_SESSIONS.key, hour, hour + HOUR_MS, n.toDouble(), "count", Resolution.SAMPLE, zone)
        }
        return Result(out, labels)
    }

    /**
     * Daily totals for days before [until], from Android's own daily buckets. Used once, on first sync,
     * for the weeks the detailed events no longer cover.
     */
    fun readDailyBefore(from: Instant, until: Instant): Result {
        if (!allowed()) return Result(emptyList(), emptyMap())
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val zone = ZoneId.systemDefault()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from.toEpochMilli(), until.toEpochMilli())
        val out = mutableListOf<Observation>()
        val labels = HashMap<String, String>()
        stats.filter { it.totalTimeInForeground > 0 && it.lastTimeStamp < until.toEpochMilli() }
            .groupBy { Instant.ofEpochMilli(it.firstTimeStamp).atZone(zone).toLocalDate() }
            .forEach { (day, rows) ->
                val at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                val perApp = rows.groupBy { it.packageName }.mapValues { (_, r) -> r.sumOf { it.totalTimeInForeground } / 60_000.0 }
                perApp.forEach { (pkg, min) ->
                    val signal = Signals.APP_MINUTES_PREFIX + keyFor(pkg)
                    labels[signal] = labelFor(pkg)
                    out += obs(signal, at, null, min, "min", Resolution.DAY, zone, src = SRC_DAILY)
                }
                out += obs(Signals.SCREEN_MINUTES.key, at, null, perApp.values.sum(), "min", Resolution.DAY, zone, src = SRC_DAILY)
            }
        return Result(out, labels)
    }

    private data class Session(val pkg: String, val startMs: Long, val endMs: Long)

    private fun foregroundSessions(events: UsageEvents, nowMs: Long): List<Session> {
        val out = mutableListOf<Session>()
        var current: String? = null
        var startedAt = 0L
        fun close(at: Long) {
            val pkg = current ?: return
            if (at > startedAt) out += Session(pkg, startedAt, at)
            current = null
        }
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (current != e.packageName) { close(e.timeStamp); current = e.packageName; startedAt = e.timeStamp }
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                    if (current == e.packageName) close(e.timeStamp)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN,
                UsageEvents.Event.DEVICE_SHUTDOWN -> close(e.timeStamp)
            }
        }
        close(nowMs)
        // A session longer than 6 hours is almost always a missed pause event; cap it rather than invent a day.
        return out.map { if (it.endMs - it.startMs > MAX_SESSION_MS) it.copy(endMs = it.startMs + MAX_SESSION_MS) else it }
    }

    private fun labelFor(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun hourStart(ms: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(ms).atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()

    private fun obs(
        key: String, at: Long, until: Long?, value: Double, unit: String, res: Resolution, zone: ZoneId, src: String = SRC,
    ) = Observation.of(key, at, value, unit, res, src, zone.id, untilMs = until, privacy = PrivacyClass.PRIVATE, algo = "usage-hourly/1")

    companion object {
        const val SRC = "import:usage"
        const val SRC_DAILY = "import:usage-daily"
        private const val HOUR_MS = 3_600_000L
        private const val MAX_SESSION_MS = 6 * HOUR_MS

        /** Package names become signal keys: lower case, separators collapsed (see Signals.KEY_PATTERN). */
        fun keyFor(pkg: String): String = pkg.lowercase()
            .replace(Regex("[^a-z0-9.]+"), "-")
            .replace(Regex("[.-]{2,}"), ".")
            .trim('.', '-')
            .ifEmpty { "unknown" }
    }
}
