package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PhoneStates
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.ScreenEvent
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.Span
import ai.ebbflow.rhythm.UsageEvent
import ai.ebbflow.rhythm.UsageSessions
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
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

    data class Result(
        val observations: List<Observation>, val labels: Map<String, String>,
        /** False when Android would not answer (the phone is still locked after a restart): try again, do not call it a day without use. */
        val read: Boolean = true,
        /** True when Android's log knew the theme, so looks are not needed for it. */
        val themeFrom: Long? = null,
    )

    fun read(since: Instant, now: Instant = Instant.now()): Result {
        if (!allowed()) return Result(emptyList(), emptyMap())
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val zone = ZoneId.systemDefault()
        val from = since.toEpochMilli(); val to = now.toEpochMilli()
        // Read from a while before the window, so an app that was open across its edge is not lost.
        val events = usm.queryEvents(from - UsageSessions.LEAD_MS, to) ?: return Result(emptyList(), emptyMap(), read = false)
        val seen = mutableListOf<UsageEvent>(); val screen = mutableListOf<ScreenEvent>()
        collect(events, seen, screen)
        val sessions = UsageSessions.sessions(seen, from, to)

        val minutes = HashMap<Pair<String, Long>, Double>() // (package, hour start) -> minutes
        val starts = HashMap<Long, Int>() // hour start -> sessions begun
        for (s in sessions) {
            if (s.startedHere) starts.merge(hourStart(s.span.start, zone), 1, Int::plus)
            var t = s.span.start
            while (t < s.span.end) {
                val hour = hourStart(t, zone)
                val end = minOf(s.span.end, hour + HOUR_MS)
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
        minutes.entries.groupBy { (k, _) -> kindOf(k.first) to k.second }.forEach { (k, own) ->
            k.first?.let { out += obs(Signals.APP_KIND_PREFIX + it, k.second, k.second + HOUR_MS, own.sumOf { e -> e.value }, "min", Resolution.SAMPLE, zone) }
        }
        minutes.entries.groupBy({ it.key.second }, { it.value }).forEach { (hour, mins) ->
            out += obs(Signals.SCREEN_MINUTES.key, hour, hour + HOUR_MS, mins.sum(), "min", Resolution.SAMPLE, zone)
        }
        starts.forEach { (hour, n) ->
            out += obs(Signals.APP_SESSIONS.key, hour, hour + HOUR_MS, n.toDouble(), "count", Resolution.SAMPLE, zone)
        }
        out += PhoneStates.screen(screen, from, to, zone.id) + PhoneStates.theme(screen, from, to, zone.id)
        return Result(out, labels, themeFrom = screen.filter { it.type == ScreenEvent.Type.THEME && it.atMs < to }.minOfOrNull { it.atMs })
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
                perApp.entries.groupBy { kindOf(it.key) }.forEach { (kind, own) -> if (kind != null) out += obs(Signals.APP_KIND_PREFIX + kind, at, null, own.sumOf { it.value }, "min", Resolution.DAY, zone, src = SRC_DAILY) }
                out += obs(Signals.SCREEN_MINUTES.key, at, null, perApp.values.sum(), "min", Resolution.DAY, zone, src = SRC_DAILY)
            }
        return Result(out, labels)
    }

    /** The stretches with the screen on in a stretch of time, for the longest rest from the phone. */
    fun screenOn(from: Instant, to: Instant): List<Span> {
        if (!allowed()) return emptyList()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(from.toEpochMilli(), to.toEpochMilli()) ?: return emptyList()
        val screen = mutableListOf<ScreenEvent>()
        collect(events, mutableListOf(), screen)
        return PhoneStates.onSpans(screen, to.toEpochMilli())
    }

    private fun collect(events: UsageEvents, apps: MutableList<UsageEvent>, screen: MutableList<ScreenEvent>) {
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> apps += UsageEvent(e.packageName, e.timeStamp, UsageEvent.Type.FRONT)
                // Not ACTIVITY_STOPPED: it comes a moment after the app's next screen has opened, and would end that one.
                UsageEvents.Event.ACTIVITY_PAUSED -> apps += UsageEvent(e.packageName, e.timeStamp, UsageEvent.Type.BACK)
                UsageEvents.Event.SCREEN_INTERACTIVE -> screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.ON)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> { screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.OFF); apps += UsageEvent(null, e.timeStamp, UsageEvent.Type.DARK) }
                UsageEvents.Event.KEYGUARD_SHOWN -> apps += UsageEvent(null, e.timeStamp, UsageEvent.Type.DARK)
                UsageEvents.Event.KEYGUARD_HIDDEN -> screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.UNLOCK)
                UsageEvents.Event.DEVICE_SHUTDOWN -> { screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.SHUTDOWN); apps += UsageEvent(null, e.timeStamp, UsageEvent.Type.DARK) }
                UsageEvents.Event.DEVICE_STARTUP -> screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.STARTUP)
                UsageEvents.Event.CONFIGURATION_CHANGE -> e.configuration?.let {
                    val night = it.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    if (night != Configuration.UI_MODE_NIGHT_UNDEFINED) screen += ScreenEvent(e.timeStamp, ScreenEvent.Type.THEME, night == Configuration.UI_MODE_NIGHT_YES)
                }
            }
        }
    }

    private val kinds = HashMap<String, String>()
    /** What kind of app it is, as its maker declared it to Android. Null when they did not say. */
    private fun kindOf(pkg: String): String? = kinds.getOrPut(pkg) {
        when (runCatching { context.packageManager.getApplicationInfo(pkg, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)) {
            ApplicationInfo.CATEGORY_SOCIAL -> "social"
            ApplicationInfo.CATEGORY_VIDEO -> "video"
            ApplicationInfo.CATEGORY_AUDIO -> "audio"
            ApplicationInfo.CATEGORY_GAME -> "game"
            ApplicationInfo.CATEGORY_NEWS -> "news"
            ApplicationInfo.CATEGORY_IMAGE -> "photo"
            ApplicationInfo.CATEGORY_MAPS -> "map"
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> "work"
            else -> ""
        }
    }.ifEmpty { null }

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

        /** Package names become signal keys: lower case, separators collapsed (see Signals.KEY_PATTERN). */
        fun keyFor(pkg: String): String = pkg.lowercase()
            .replace(Regex("[^a-z0-9.]+"), "-")
            .replace(Regex("[.-]{2,}"), ".")
            .trim('.', '-')
            .ifEmpty { "unknown" }
    }
}
