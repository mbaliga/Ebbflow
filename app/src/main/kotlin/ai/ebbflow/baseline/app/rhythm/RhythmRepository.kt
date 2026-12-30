package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.RoomRecordStore
import ai.ebbflow.baseline.app.ingest.EegSource
import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.ingest.PhoneWatcher
import ai.ebbflow.baseline.app.ingest.UsageSource
import ai.ebbflow.baseline.app.widget.Widgets
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.DayLines
import ai.ebbflow.rhythm.Evenings
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.HabitsView
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.LifeGraph
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PhoneStates
import ai.ebbflow.rhythm.RepoImport
import ai.ebbflow.rhythm.RulesPreview
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.StateLook
import ai.ebbflow.rhythm.TodayView
import ai.ebbflow.rhythm.Why
import ai.ebbflow.rhythm.ZipSink
import ai.ebbflow.rhythm.asByteSource
import ai.ebbflow.rhythm.atMs
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.decrypt
import ai.ebbflow.rhythm.localDay
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.plusDays
import ai.ebbflow.rhythm.startMs
import ai.ebbflow.rhythm.toEpochDay
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

/** What the screens draw. Everything in it was worked out on this phone from this phone's record. */
data class RhythmState(
    /** Null until the record has been read once. */
    val a: Analysis? = null,
    val habits: HabitsView? = null,
    /** Today as it was last drawn, shown at once while the record is read. */
    val firstLook: TodayView? = null,
    val names: SourceNames = SourceNames(),
    val lastSyncMs: Long? = null,
    val syncing: Boolean = false,
    val sources: Sources = Sources(),
    /** False until the person has started: then nothing is read. */
    val started: Boolean = true,
    /** True while the record shown is made up, from its own database file. */
    val sample: Boolean = false,
) {
    val empty: Boolean get() = a != null && a.readings == 0L

    /** Two devices of the same kind that recorded together while nobody has said which one leads. */
    fun undecided(): Pair<String, String>? = a?.resolved?.values.orEmpty().asSequence().flatMap { it.values }.filter { it.provisional }
        .flatMap { d -> val lead = d.stretches.first { it.why == Why.PROVISIONAL }.device
            d.others.asSequence().filter { !it.copy && it.kind == names.kindOf(lead) }.map { listOf(lead, it.device).sorted() } }
        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let { it[0] to it[1] }

    data class Sources(
        val healthConnect: HealthConnectSource.Status = HealthConnectSource.Status.UNAVAILABLE,
        val health: Set<String> = emptySet(),
        val usageAllowed: Boolean = false,
        val feeds: List<FeedSource.Status> = emptyList(),
        /** Readings in the person's own record per source id ([SourceIds]), withdrawn ones not counted. */
        val counts: Map<String, Long> = emptyMap(),
        /** Sources the person withdrew; Ebbflow does not read them until they connect them again. */
        val off: Set<String> = emptySet(),
        /** Extra Health Connect permissions this phone offers. */
        val extras: Set<String> = emptySet(),
        /** Not to be asked about on Today again. */
        val quiet: Set<String> = emptySet(),
    ) {
        val healthOn: Boolean get() = health.any { it in HealthConnectSource.PERMISSIONS } && SourceIds.HEALTH !in off
        val usageOn: Boolean get() = usageAllowed && SourceIds.USAGE !in off
    }
}

/** The ids the Sources view uses, and the `src` values each one wrote into the record. */
object SourceIds {
    const val HEALTH = "health"
    const val USAGE = "usage"
    const val EEG = "eeg"
    const val PHONE = "phone"
    fun feed(pkg: String) = "feed:$pkg"

    fun srcs(id: String): List<String> = when {
        id == HEALTH -> listOf(HealthConnectSource.SRC)
        id == USAGE -> listOf(UsageSource.SRC, UsageSource.SRC_DAILY, PhoneStates.SRC)
        id == PHONE -> listOf(PhoneStates.SRC_LOOKS)
        id == EEG -> listOf(EegSource.SRC)
        // A source only another phone has, such as Apple Health in a backup from an iPhone.
        id.startsWith("src:") -> listOf(id.removePrefix("src:"))
        id.startsWith("feed:") -> listOf(FeedSource.srcFor(id.removePrefix("feed:")))
        else -> emptyList()
    }

    fun idOf(src: String): String? = when {
        src == HealthConnectSource.SRC -> HEALTH
        src == UsageSource.SRC || src == UsageSource.SRC_DAILY || src == PhoneStates.SRC -> USAGE
        src == PhoneStates.SRC_LOOKS -> PHONE
        src == EegSource.SRC -> EEG
        src.startsWith("app:") -> feed(src.removePrefix("app:"))
        else -> null
    }
}

/**
 * Brings this phone's sources into the shared engine's [Ledger], one caller at a time, and hands the
 * screens what it worked out. Reading Android is done here; everything else is the engine's.
 */
class RhythmRepository private constructor(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val realPrefs = context.getSharedPreferences("rhythm", Context.MODE_PRIVATE)
    private val samplePrefs = context.getSharedPreferences("rhythm-sample", Context.MODE_PRIVATE)
    private val health = HealthConnectSource(context)
    private val usage = UsageSource(context)
    private val feeds = FeedSource(context)
    private val eeg = EegSource(db.signalQualitySampleDao())
    private val lock = Mutex()
    /** One sync at a time. It lets go of [lock] between its steps, so that a tap never waits for all of it. */
    private val reading = Mutex()
    /** Health Connect was left halfway: it is read again as soon as Ebbflow is looked at. */
    @Volatile private var cut = false
    /** What a person taps is written also when the screen it was tapped on is gone. */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)

    /** Sample mode swaps in a separate database file and preferences; the real record is never written. */
    val sampleMode: Boolean get() = realPrefs.getBoolean(K_SAMPLE, false)
    private val prefs get() = if (sampleMode) samplePrefs else realPrefs
    private val real: Ledger by lazy { Ledger(RoomRecordStore(db), VERSION).also(::bringIn) }
    private var made: Ledger? = null
    private val ledger: Ledger get() = if (sampleMode) made ?: Ledger(RoomRecordStore(AppDatabase.sample(context)), VERSION).also { made = it } else real

    private val _state = MutableStateFlow(RhythmState(started = started(), firstLook = firstLook()))
    val state: StateFlow<RhythmState> = _state

    val healthSource get() = health
    val usageSource get() = usage
    val feedSource get() = feeds

    private val zone get() = TimeZone.currentSystemDefault()

    /** One thing at a time, off the main thread, and the screens drawn again after it. */
    private suspend fun <T> work(redraw: Boolean = true, plan: Boolean = true, what: suspend (Ledger) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) { val out = what(ledger); if (redraw) draw(plan); out }
    }

    private fun started(): Boolean = realPrefs.getBoolean(K_STARTED, false) || realPrefs.getLong(K_SYNC, 0L) > 0

    /** The person pressed Start: from now on what they allow is read. */
    suspend fun start() { realPrefs.edit().putBoolean(K_STARTED, true).apply(); _state.value = _state.value.copy(started = true); sync() }

    /** Rules and choices of the first builds lived outside the record. They move in once. */
    private fun bringIn(l: Ledger) {
        realPrefs.getString("source.rules", null)?.let { old -> if (l.store.text(Ledger.RULES) == null) runCatching { JSON.decodeFromString(SourceRules.serializer(), old) }.getOrNull()?.let { l.store.putText(Ledger.RULES, old) } }
        realPrefs.getStringSet("selected", null)?.let { old -> if (l.chosen == null) l.chosen = old.toSet() }
        realPrefs.edit().remove("source.rules").remove("selected").remove("settled.algo").apply()
    }

    /**
     * Pulls new readings from every allowed source, then works everything out again. Safe to call often. [closed] is
     * true when the app is not open: Health Connect may then be read only with its own permission for that.
     */
    suspend fun sync(closed: Boolean = false) { reading.withLock { pull(closed) }; redraw(); if (!closed) dig() }

    /** The app is looked at again: what is new is read, unless that was done a moment ago. A new day always counts as new. */
    suspend fun catchUp() {
        val stale = cut || lock.withLock { System.currentTimeMillis() - prefs.getLong(K_SYNC, 0L) !in 0..MINUTE_MS || dayPassed() }
        // The day first, and then the reading, which can take a while: nothing may be answered on yesterday's page.
        if (_state.value.a != null && lock.withLock { dayPassed() }) redraw()
        if (stale) return sync()
        val was = _state.value.sources; refreshSources(); val now = _state.value.sources
        // Something was allowed meanwhile, here or in Android's own settings.
        fun open(s: RhythmState.Sources) = s.health + s.feeds.filter { it.granted }.mapNotNull { it.installedPackage } + (if (s.usageAllowed) setOf("usage") else emptySet())
        if ((open(now) - open(was)).isNotEmpty()) sync()
    }

    /** Whether what is drawn was worked out on another day than this one. */
    private fun dayPassed(): Boolean = _state.value.a?.let { it.today != ledger.today() } ?: true

    /** The record was swapped, emptied, or the source stopped while a sync was under way. */
    private class Halt : Exception("stopped meanwhile")

    /** One step of a sync, on the person's own record. What they decided a moment ago holds. */
    private suspend fun <T> step(id: String? = null, what: suspend (Ledger) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) { if (sampleMode || !started() || id != null && id in off()) throw Halt(); what(real) }
    }

    private suspend fun pull(closed: Boolean) {
        if (realPrefs.getBoolean(K_WIPE, false)) lock.withLock { withContext(Dispatchers.IO) { wipe() } }
        if (sampleMode || !started()) return
        val before = withContext(Dispatchers.IO) { sources() }; _state.update { it.copy(syncing = true, sources = before) }
        val now = System.currentTimeMillis()
        suspend fun trying(what: String, id: String?, f: suspend (Ledger) -> Unit) = runCatching { step(id, f) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Log.w(TAG, "$what skipped: ${it.message}") }
        try {
            suspend fun <T> body(f: suspend () -> T): T? = if (SourceIds.HEALTH in off()) null else runCatching { f() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; if (it is HealthConnectSource.Away) cut = true; Log.w(TAG, "Health Connect skipped: ${it.message}") }.getOrNull()
            // The last days of everything come first, and are shown: somebody who looks in for ten seconds wants last night.
            val owed = body { syncDays(now, closed).also { cut = false } }.orEmpty()
            trying("Clock", null) { clockWentBack(now) }
            var themeFrom: Long? = null
            if (usage.allowed()) trying("Usage", SourceIds.USAGE) { themeFrom = syncUsage(it, now) }
            if (watchesPhone()) trying("Phone state", SourceIds.PHONE) { syncLooks(it, now, themeFrom) }
            trying("EEG", SourceIds.EEG) { l ->
                val minuteNow = now / EegSource.MINUTE_MS * EegSource.MINUTE_MS
                l.add(eeg.read(prefs.getLong(K_EEG, 0L), minuteNow)); prefs.edit().putLong(K_EEG, minuteNow).apply()
            }
            withContext(Dispatchers.IO) { feeds.statuses() }.filter { it.granted && it.installedPackage != null }.forEach { st -> trying("${st.producer.name} feed", SourceIds.feed(st.installedPackage!!)) { syncFeed(it, st) } }
            trying("Settling", null) { prefs.edit().putLong(K_SYNC, now).apply(); it.settleChanged() }
            if (owed.isNotEmpty()) { lock.withLock { withContext(Dispatchers.IO) { draw(plan = false, keep = false) } }; body { syncMonth(owed, now) }; trying("Settling", null) { it.settleChanged() } }
        } finally { _state.update { it.copy(syncing = false) } }
    }

    /** The phone's clock was a month ahead for a while: marks that lie in the future would keep everything from being read until then. */
    private fun clockWentBack(now: Long) {
        if ((listOf(K_USAGE, K_LOOKS, K_HC_WHOLE, K_EEG) + HealthConnectSource.Kind.entries.map { K_HC_WHOLE + it.name }).none { prefs.getLong(it, 0L) > now + DAY_MS }) return
        prefs.edit().remove(K_USAGE).remove(K_LOOKS).remove(K_EVENING).remove(K_HC_WHOLE).remove(K_EEG).apply { HealthConnectSource.Kind.entries.forEach { remove(K_HC_DONE + it.name).remove(K_HC_WHOLE + it.name) } }.apply()
    }

    /** A kind whose month is still to be read: from here on it is known what changed since [mark]. */
    private class Owed(val kind: HealthConnectSource.Kind, val mark: String?, val next: String)

    private fun wholeAt(kind: HealthConnectSource.Kind): Long = prefs.getLong(K_HC_WHOLE + kind.name, prefs.getLong(K_HC_WHOLE, 0L))

    /** The last days of every kind, and what changed since the last time. Returns the kinds whose whole month is due as well. */
    private suspend fun syncDays(now: Long, closed: Boolean): List<Owed> {
        val grants = health.granted(); val owed = mutableListOf<Owed>()
        if (closed && HealthConnectSource.IN_BACKGROUND !in grants) throw HealthConnectSource.Away()
        val today = real.today(); val month = today.minusDays(HC_DAYS)
        // Health Connect says what changed, but its list of deletions is not something to rest a number on: the last
        // days are read again each time, and the whole month once a day.
        val near = today.minusDays(2)
        step(SourceIds.HEALTH) { it.blind("exercise.minutes", HealthConnectSource.Kind.EXERCISE.permission !in grants && grants.isNotEmpty()) }
        for (kind in HealthConnectSource.Kind.entries) if (kind.permission in grants) trying(kind) {
            // A sensitive signal that is off is not asked for, whatever Android would allow. On again, it is read from where it stopped.
            if (kind.sensitive?.let { it !in real.mine.open } == true) { if (prefs.contains(K_HC_MARK + kind.name)) unmark(prefs, kind); return@trying }
            val mark = prefs.getString(K_HC_MARK + kind.name, null)
            if (mark != null && !prefs.contains(K_HC_DONE + kind.name)) wholeAt(kind).takeIf { it > 0 }?.let { prefs.edit().putLong(K_HC_DONE + kind.name, localDay(it, zone).toEpochDay()).apply() }
            // The days since it was last read belong to the last days.
            val done = prefs.getLong(K_HC_DONE + kind.name, 0L).takeIf { it > 0 && mark != null }?.let(::dayOf) ?: near
            if (mark == null) {
                val next = health.mark(kind); if (!prefs.contains(K_HC_FIRST + kind.name)) prefs.edit().putLong(K_HC_FIRST + kind.name, month.toEpochDay()).apply()
                readHealth(kind, near, now); owed += Owed(kind, null, next)
            } else {
                val since = health.since(kind, mark); val from = maxOf(minOf(since.from?.let { localDay(it.toEpochMilli(), zone) } ?: near, near, done), month)
                // What was deleted, or came late, may be older than this month. Where Ebbflow may look back, it does, a month at a time ([sweep]).
                if (since.all || since.from?.let { localDay(it.toEpochMilli(), zone) < month } == true) prefs.edit().putBoolean(K_HC_GONE + kind.name, true).apply()
                readHealth(kind, from, now)
                if (since.all || done < month || now - wholeAt(kind) > 20 * HOUR_MS) owed += Owed(kind, mark, since.next) else keep(kind, mark, since.next, today)
            }
        }
        step(SourceIds.HEALTH) { it.readUntil(HealthConnectSource.SRC, now, body = true) }
        return owed
    }

    /** The month before, kind by kind. Left halfway, it goes on another time with the kinds that are missing. */
    private suspend fun syncMonth(owed: List<Owed>, now: Long) {
        val today = real.today(); val month = today.minusDays(HC_DAYS)
        // What a person asks after first, and the heart, which is the most to read, last.
        for (o in owed.sortedBy { it.kind == HealthConnectSource.Kind.HEART }) trying(o.kind) {
            val gap = readGap(o.kind, month); readHealth(o.kind, month, now)
            keep(o.kind, o.mark, o.next, gap ?: today) { putLong(K_HC_WHOLE + o.kind.name, now) }
        }
    }

    /** Whether Health Connect was read through once, so that an empty one can be called empty. */
    fun lookedThrough(): Boolean = realPrefs.all.keys.any { it.startsWith(K_HC_WHOLE) }

    /** One kind that Health Connect refuses must not cost the others. Being away, or stopped, ends it for all of them. */
    private suspend fun trying(kind: HealthConnectSource.Kind, what: suspend () -> Unit) = runCatching { what() }.onFailure {
        if (it is kotlinx.coroutines.CancellationException || it is HealthConnectSource.Away || it is Halt) throw it; Log.w(TAG, "Health Connect ${kind.name} skipped: ${it.message}")
    }

    /** From here on only what is new. A restore or a delete in between has taken the mark away: then it is all read again. */
    private suspend fun keep(kind: HealthConnectSource.Kind, mark: String?, next: String, done: LocalDate, also: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        step(SourceIds.HEALTH) { if (prefs.getString(K_HC_MARK + kind.name, null) == mark) prefs.edit().putString(K_HC_MARK + kind.name, next).putLong(K_HC_DONE + kind.name, done.toEpochDay()).apply(also).apply() }

    /** Reads whole days again and brings the record in line with them: added, edited and deleted readings. */
    private suspend fun readHealth(kind: HealthConnectSource.Kind, from: LocalDate, now: Long) {
        val days = if (kind == HealthConnectSource.Kind.HEART) 5 else 15
        var day = from; val end = real.today()
        while (day <= end) {
            val last = minOf(day.plusDays(days - 1), end)
            val a = day.startMs(zone); val b = minOf(last.plusDays(1).startMs(zone), now)
            // A night starts the evening before, so read a little wider than what is brought in line.
            val rows = health.read(kind, Instant.ofEpochMilli(a - 36 * HOUR_MS), Instant.ofEpochMilli(b))
            step(SourceIds.HEALTH) { l -> if (kind.sensitive?.let { it !in l.mine.open } == true) error("off meanwhile"); l.follow(HealthConnectSource.SRC, a, b, rows, kind.owns) }
            day = last.plusDays(1)
        }
    }

    /** A month at a time, but the heart five days at a time: some watches write a sample a second, and all of it is in memory at once. */
    private suspend fun readWide(kind: HealthConnectSource.Kind, a: Long, b: Long, coarse: Boolean = false): List<Observation> {
        if (kind != HealthConnectSource.Kind.HEART) return health.read(kind, Instant.ofEpochMilli(a - 36 * HOUR_MS), Instant.ofEpochMilli(b), coarse = coarse)
        val out = ArrayList<Observation>(); var at = a
        while (at < b) { val end = minOf(localDay(at, zone).plusDays(5).startMs(zone), b); out += health.read(kind, Instant.ofEpochMilli(at - 36 * HOUR_MS), Instant.ofEpochMilli(end), coarse = coarse).filter { it.atMs in at until end }; at = end }
        return out
    }

    /**
     * The days between the last one read and the month that is read anyway: a phone in a drawer, a source that was stopped. Health
     * Connect keeps what came after the permission readable, however old. These days are only added to, never taken from: it may
     * hold back some of them without saying so. Returns the day it could not get past, to try again from there, or null.
     */
    private suspend fun readGap(kind: HealthConnectSource.Kind, month: LocalDate): LocalDate? {
        var day = dayOf(prefs.getLong(K_HC_DONE + kind.name, month.toEpochDay())); val floor = month.minusDays(HISTORY_DAYS); if (day < floor) day = floor
        while (day < month) {
            val until = minOf(day.plusDays(30), month); val a = day.startMs(zone); val b = until.startMs(zone)
            val rows = runCatching { readWide(kind, a, b) }.getOrElse { if (it is kotlinx.coroutines.CancellationException || it is HealthConnectSource.Away) throw it; Log.w(TAG, "Health Connect ${kind.name} held back $day: ${it.message}"); return day }
            step(SourceIds.HEALTH) { l -> if (kind.sensitive?.let { it !in l.mine.open } == true) error("off meanwhile"); l.add(rows.filter { it.atMs in a until b }) }; day = until
        }
        return null
    }

    /**
     * Once, going back in time a month at a go, and picking up where it stopped. Amounts are kept in quarter hours. Two years take a
     * while, so it is read without the lock and only written down with it: a tap on a habit never waits for it.
     */
    private suspend fun dig() {
        var some = false
        for (kind in HealthConnectSource.Kind.entries) while (true) {
            val more = runCatching { withContext(Dispatchers.IO) { back(kind) } }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; if (it is HealthConnectSource.Away) cut = true; Log.w(TAG, "Health Connect ${kind.name} history skipped: ${it.message}"); false }
            if (!more) break; some = true
        }
        for (kind in HealthConnectSource.Kind.entries) while (true) {
            val more = runCatching { withContext(Dispatchers.IO) { sweep(kind) } }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; if (it is HealthConnectSource.Away) cut = true; Log.w(TAG, "Health Connect ${kind.name} sweep skipped: ${it.message}"); false }
            if (!more) break; some = true
        }
        if (some) redraw()
    }

    /**
     * After something was deleted in Health Connect: goes back over everything that was read, a month at a time, and takes out what
     * is not there any more. Only with leave to read older data, because without it Health Connect leaves things out and doesn't say so;
     * and once a week at most, because some apps delete and write again all day long.
     */
    private suspend fun sweep(kind: HealthConnectSource.Kind): Boolean {
        if (sampleMode || !started() || SourceIds.HEALTH in off()) return false
        val l = real; val grants = health.granted(); val today = l.today(); val at = K_HC_SWEEP + kind.name; val done = K_HC_SWEPT + kind.name
        if (HealthConnectSource.HISTORY !in grants || kind.permission !in grants || kind.sensitive?.let { l.mine.off(it) } == true) return false
        if (!realPrefs.contains(at)) {
            if (!realPrefs.getBoolean(K_HC_GONE + kind.name, false) || today.toEpochDay() - realPrefs.getLong(done, 0L) < 7) return false
            realPrefs.edit().remove(K_HC_GONE + kind.name).putLong(at, today.minusDays(HC_DAYS).toEpochDay()).apply()
        }
        val until = dayOf(realPrefs.getLong(at, 0L)); val first = realPrefs.getLong(K_HC_FIRST + kind.name, 0L).takeIf { it > 0 }?.let(::dayOf)
        val oldest = listOfNotNull(first, realPrefs.getLong(K_HC_BACK + kind.name, 0L).takeIf { it > 0 }?.let(::dayOf)).minOrNull()
        if (first == null || oldest == null || until <= oldest) { realPrefs.edit().remove(at).putLong(done, today.toEpochDay()).apply(); return false }
        // Health Connect can be set to clear out everything before a date. That is tidying, and no word on what was: the past stays here.
        val kept = health.earliest(kind)?.let { localDay(it.toEpochMilli(), zone) }
        if (kept == null || until <= kept.plusDays(1)) { realPrefs.edit().remove(at).putLong(done, today.toEpochDay()).apply(); return false }
        // Days read one by one and days read in quarter hours are each asked for the way they were.
        val from = maxOf(until.minusDays(30), maxOf(oldest, kept.plusDays(1)), if (until > first) first else oldest); val a = from.startMs(zone); val b = until.startMs(zone)
        // A backup can hold days read one by one from before this phone: beside them quarter hours would count twice.
        val single = if (!kind.summed || until > first) emptySet() else l.store.ofSource(HealthConnectSource.SRC, from.toEpochDay(), until.toEpochDay()).filter { it.isActive && kind.owns(it.key) && !HealthConnectSource.quarter(it) }.mapTo(HashSet(), ::dayOfRow)
        val rows = readWide(kind, a, b, coarse = until <= first)
        return step(SourceIds.HEALTH) {
            if (realPrefs.getLong(at, 0L) != until.toEpochDay() || kind.sensitive?.let { k -> l.mine.off(k) } == true) return@step false
            if (single.isEmpty()) l.follow(HealthConnectSource.SRC, a, b, rows, kind.owns)
            else { val held = l.store.ofSource(HealthConnectSource.SRC, from.toEpochDay(), until.toEpochDay()).filter { it.isActive && dayOfRow(it) in single }; l.follow(HealthConnectSource.SRC, a, b, rows.filter { dayOfRow(it) !in single } + held, kind.owns) }
            l.settleChanged()
            realPrefs.edit().putLong(at, from.toEpochDay()).apply()
            true
        }
    }

    /** One month further back. False when there is nothing left to read. */
    private suspend fun back(kind: HealthConnectSource.Kind): Boolean {
        if (sampleMode || !started() || SourceIds.HEALTH in off()) return false
        val l = real; val grants = health.granted(); val mark = K_HC_BACK + kind.name
        if (HealthConnectSource.HISTORY !in grants || kind.permission !in grants || kind.sensitive?.let { l.mine.off(it) } == true || !realPrefs.contains(K_HC_DONE + kind.name)) return false
        val month = l.today().minusDays(HC_DAYS); val oldest = month.minusDays(HISTORY_DAYS); val until = dayOf(realPrefs.getLong(mark, month.toEpochDay()))
        if (until <= oldest) return false
        val from = maxOf(until.minusDays(30), oldest); val a = from.startMs(zone); val b = until.startMs(zone)
        // Quarter hours never go beside the readings of a day that was read one by one: the same steps would count twice.
        val here = if (!kind.summed) emptySet() else l.store.ofSource(HealthConnectSource.SRC, from.toEpochDay(), until.toEpochDay()).filter { kind.owns(it.key) }.mapTo(HashSet(), ::dayOfRow)
        val rows = readWide(kind, a, b, coarse = true).filter { it.atMs in a until b && dayOfRow(it) !in here }
        return step(SourceIds.HEALTH) {
            // Stopped, emptied or switched off while it was read: then it was read for nothing.
            if (dayOf(realPrefs.getLong(mark, month.toEpochDay())) != until || !realPrefs.contains(K_HC_DONE + kind.name) || kind.sensitive?.let { k -> l.mine.off(k) } == true) return@step false
            l.add(rows); l.settleChanged(); realPrefs.edit().putLong(mark, from.toEpochDay()).apply(); true
        }
    }

    /** Health Connect is not listened to from here on. What is deleted meanwhile is looked for afterwards ([sweep]). */
    private fun unmark(p: android.content.SharedPreferences, kind: HealthConnectSource.Kind) = p.edit().remove(K_HC_MARK + kind.name).apply { if (p.contains(K_HC_FIRST + kind.name)) putBoolean(K_HC_GONE + kind.name, true) }.apply()
    private fun dayOfRow(o: Observation) = Series.localDate(o)
    private fun hour(ms: Long): Long { val d = localDay(ms, zone); val s = d.startMs(zone); return s + (ms - s) / HOUR_MS * HOUR_MS }

    /** Whole clock hours only, so an hour is written once. Returns from when on Android's log knew the theme. */
    private fun syncUsage(l: Ledger, now: Long): Long? {
        // Never back: on a flight west the clock's hours can start later than the last one that was read.
        val hourNow = maxOf(hour(now), prefs.getLong(K_USAGE, 0L)); val today = l.today()
        // A new kind of reading is taken from the days Android still holds. Readings already here are replaced.
        val again = prefs.getInt(K_USAGE_READS, 0) < USAGE_READS
        val last = prefs.getLong(K_USAGE, 0L)
        val kept = localDay(hourNow - USAGE_DAYS * DAY_MS, zone).startMs(zone)
        val since = if (last == 0L || again) kept else maxOf(last, kept)
        if (last == 0L) {
            usage.readDailyBefore(Instant.ofEpochMilli(since - 30 * DAY_MS), Instant.ofEpochMilli(since)).let { l.add(it.observations, it.labels) }
            l.preferHours(UsageSource.SRC_DAILY, UsageSource.SRC)
        }
        // Longer away than Android keeps its log: the days between come as daily sums.
        if (last in 1 until since) {
            usage.readDailyBefore(Instant.ofEpochMilli(maxOf(last, since - 30 * DAY_MS)), Instant.ofEpochMilli(since)).let { l.add(it.observations, it.labels) }
            // The day it was last read was only read up to that hour.
            l.preferTotal(UsageSource.SRC_DAILY, UsageSource.SRC, localDay(last, zone))
            l.preferHours(UsageSource.SRC_DAILY, UsageSource.SRC)
        }
        val recent = usage.read(Instant.ofEpochMilli(since), Instant.ofEpochMilli(hourNow))
        if (!recent.read) return null
        // Hours that were counted another way before are put right as far back as Android still knows.
        if (again) l.addNewest(recent.observations, recent.labels) else l.add(recent.observations, recent.labels)
        // A phone that is new since the backup knows nothing of the days before it: they are not days of no phone.
        val first = localDay(since, zone).let { d -> if (last != 0L && !again) d else recent.observations.minOfOrNull { Series.localDate(it) }?.let { maxOf(d, it) } ?: today }
        l.cover(UsageSource.SRC, first, today.minusDays(1))
        // An evening is over at four the next morning. A look at the phone before that must not cost the night: it is taken up again.
        val evening = prefs.getLong(K_EVENING, 0L).takeIf { it > 0 }?.let { dayOf(it).plusDays(1) }?.coerceAtLeast(localDay(kept, zone))?.let { if (last == 0L) maxOf(it, first) else it } ?: first
        var told: LocalDate? = null; var day = minOf(first.minusDays(1), evening)
        while (day <= today) {
            // The night's rest from the phone, once the morning is over; the evening, once the night is.
            val noon = day.atMs(14, 0, zone); val dawn = day.plusDays(1).atMs(4, 0, zone)
            if (noon < now) PhoneStates.rest(usage.screenOn(Instant.ofEpochMilli(day.minusDays(1).atMs(12, 0, zone)), Instant.ofEpochMilli(noon)), day, zone)?.let { l.add(listOf(it)) }
            if (dawn < now && day >= evening) { l.add(Evenings.rows(usage.screenOn(Instant.ofEpochMilli(day.atMs(4, 0, zone)), Instant.ofEpochMilli(dawn)), day, zone)); told = day }
            day = day.plusDays(1)
        }
        // Only a day whose evening was looked at can be a day without late use.
        told?.let { l.cover(PhoneStates.SRC, evening, it); prefs.edit().putLong(K_EVENING, it.toEpochDay()).apply() }
        l.readUntil(UsageSource.SRC, hourNow); l.readUntil(PhoneStates.SRC, hourNow)
        prefs.edit().putLong(K_USAGE, hourNow).putInt(K_USAGE_READS, USAGE_READS).apply()
        return recent.themeFrom
    }

    private fun syncLooks(l: Ledger, now: Long, themeFrom: Long?) {
        PhoneWatcher.start(context); PhoneWatcher.note(context)
        if (themeFrom != null) l.giveWay(PhoneStates.SRC_LOOKS, Signals.PHONE_DARK.key, themeFrom)
        val hourNow = hour(now); val from = prefs.getLong(K_LOOKS, hourNow - 7 * DAY_MS)
        if (from >= hourNow) return
        val dao = db.rhythmDao()
        val looks = dao.looks(from - 3 * HOUR_MS).map { StateLook(it.atMs, StateLook.Sound.valueOf(it.sound), it.dnd, it.dark, it.seen) }
        // The log's own word on the theme starts at its first change. Before that, the looks are all there is.
        val (dark, rest) = PhoneStates.looks(looks, from, hourNow, zone.id).partition { it.key == Signals.PHONE_DARK.key }
        l.add(rest + if (themeFrom == null) dark else PhoneStates.looks(looks, from, maxOf(from, minOf(hourNow, themeFrom)), zone.id).filter { it.key == Signals.PHONE_DARK.key })
        // Half a day of looks is enough to call a state that never showed up a zero.
        dao.looks(localDay(from, zone).minusDays(1).startMs(zone)).groupingBy { localDay(it.atMs, zone) }.eachCount().filter { it.value >= 24 && it.key < l.today() }.keys.forEach { l.cover(PhoneStates.SRC_LOOKS, it, it) }
        dao.dropLooks(hourNow - 14 * DAY_MS)
        l.readUntil(PhoneStates.SRC_LOOKS, hourNow)
        prefs.edit().putLong(K_LOOKS, hourNow).apply()
    }

    private fun syncFeed(l: Ledger, st: FeedSource.Status) {
        val pkg = st.installedPackage!!; val src = FeedSource.srcFor(pkg)
        // The last hours are read again: an app may write its current hour late. Newest wins.
        val read = feeds.read(st.producer, pkg, l.store.latestAt(src)?.let { it - FEED_OVERLAP_MS } ?: 0L)
        read.kinds.forEach(Signals::declare)
        l.addNewest(read.observations, read.labels); l.readUntil(src, System.currentTimeMillis())
        // The app answered, so a day without a reading is a day it did not happen.
        read.observations.minOfOrNull { Series.localDate(it) }?.let { l.cover(src, it, l.today().minusDays(1)) }
    }

    /** Sound mode, Do Not Disturb and theme are noted once app usage is allowed or the person starts it, until they stop it. */
    fun watchesPhone(): Boolean = started() && SourceIds.PHONE !in off() && (realPrefs.getBoolean(K_WATCH, false) || usage.allowed())

    suspend fun watchPhone() { realPrefs.edit().putBoolean(K_WATCH, true).putStringSet(K_OFF, off() - SourceIds.PHONE).apply(); sync() }

    // What the person decides.

    suspend fun changeRules(by: (SourceRules) -> SourceRules): SourceRules = work { l -> val was = l.rules; l.rules = by(was); was }
    /** What [rules] would do to the last three months, without keeping anything. */
    suspend fun preview(rules: SourceRules): List<RulesPreview> = work(redraw = false) { it.preview(rules) }
    suspend fun select(key: String, on: Boolean) = work { it.select(key, on) }
    /** Returns what was there, for an undo. */
    suspend fun change(by: (Mine) -> Mine): Mine = work { it.change(by) }

    suspend fun log(h: Habit, day: LocalDate, value: Double? = null): Observation = work { l -> l.log(h, day, value ?: if (h.how == HabitHow.AMOUNT) h.step else 1.0) }
    /**
     * One tap on a reminder or the widget: written to the person's own record, whatever is on screen. A reminder answered after midnight is
     * about the day it came for ([on]); the widget is about the day it is.
     * Returns false when there was nothing to write.
     */
    suspend fun tap(id: String, on: LocalDate? = null): Boolean = work { _ ->
        val h = real.mine.habits.firstOrNull { it.id == id && it.active } ?: return@work false; val day = on ?: real.today()
        val seen = h.how == HabitHow.DONE && db.rhythmDao().countOn(h.key, Mine.ME, day.toEpochDay()) > 0
        if (seen || Habits.typed(h.key) || real.mine.off(h.key) || h.how != HabitHow.AMOUNT && h.how != HabitHow.DONE) return@work false
        real.log(h, day, if (h.how == HabitHow.AMOUNT) h.step else 1.0); true
    }
    fun today(): LocalDate = localDay(System.currentTimeMillis(), zone)
    suspend fun logged(h: Habit, day: LocalDate): List<Observation> = work(redraw = false) { it.logged(h, day) }
    suspend fun unlog(h: Habit, day: LocalDate): List<Observation> = work { it.unlog(h, day) }
    suspend fun takeBack(o: Observation) = work { it.store.withdraw(listOf(o.id), System.currentTimeMillis(), ai.ebbflow.rhythm.Reconcile.BY_PERSON) }
    suspend fun putBack(rows: List<Observation>) = work { it.unretract(rows) }

    /** One day as lines across time. [key] limits the device lines to one signal. */
    suspend fun lines(day: LocalDate, key: String? = null): DayLines =
        // Only reads, so it need not wait behind a sync. If the record is swapped meanwhile, it waits its turn.
        withContext(Dispatchers.IO) { runCatching { ledger.lines(day, key) }.getOrNull() } ?: work(redraw = false) { it.lines(day, key) }

    private var graph: Pair<Analysis, LifeGraph>? = null
    suspend fun graph(a: Analysis): LifeGraph = graph?.takeIf { it.first === a }?.second ?: withContext(Dispatchers.Default) { LifeGraph.of(a).also { graph = a to it } }

    // Drawing.

    /** [plan] is false when the reminders' own worker asks: planning them anew would call that worker off before it has shown anything. */
    private suspend fun draw(plan: Boolean = true, keep: Boolean = true) {
        val l = ledger; val a = l.analyse(keep); val habits = l.habits(a)
        a.linkViews
        val now = _state.value
        _state.value = RhythmState(a, habits, now.firstLook, SourceNames.of(context, l.store.bodySeen(0, Long.MAX_VALUE).map { it.ref }.distinct()),
            prefs.getLong(K_SYNC, 0L).takeIf { it > 0 }, now.syncing, sources(), started(), sampleMode)
        if (!sampleMode) { runCatching { keepLook(a.views.today()) }; if (plan) Reminders.plan(context, a); Shared.changed(context) }
        Widgets.drawn(context, _state.value)
    }

    suspend fun redraw(plan: Boolean = true) = work(plan = plan) { }

    /** The last picture of the record, worked out now if this process has just started or the day has changed since. */
    suspend fun current(plan: Boolean = true): RhythmState { if (dayPassed()) redraw(plan); return _state.value }

    /** The person's own record, whatever is on screen. Null before Start. */
    suspend fun own(): Analysis? = work(redraw = false) { _ -> if (started()) real.analyse() else null }

    /** What an app the person allowed may read: the normal, or the links. Never readings, and never samples. */
    suspend fun shared(reader: String, what: String): String? = work(redraw = false) { _ ->
        if (reader !in real.mine.readers) return@work null
        val a = _state.value.a?.takeIf { !sampleMode } ?: real.analyse()
        when (what) {
            Shared.NORMAL -> a.snapshot?.baseline?.copy(supersedes = null)?.toJson()
            Shared.LINKS -> JSON.encodeToString(kotlinx.serialization.builtins.ListSerializer(ai.ebbflow.rhythm.LinkView.serializer()), a.linkViews.filter { it.explainedBy == null && !it.aside && !it.a.startsWith("app.") && !it.b.startsWith("app.") })
            else -> null
        }
    }

    private fun keepLook(t: TodayView) = context.cacheDir.resolve(LOOK).writeText(JSON.encodeToString(TodayView.serializer(), t))
    /** Only today's: yesterday's would be a wrong answer shown fast. */
    private fun firstLook(): TodayView? = if (sampleMode) null else runCatching { JSON.decodeFromString(TodayView.serializer(), context.cacheDir.resolve(LOOK).readText()) }.getOrNull()?.takeIf { it.day == localDay(System.currentTimeMillis(), zone).toEpochDay() }

    // Asked first and put in after: a reading written down meanwhile must not be taken off the screen again.
    suspend fun refreshSources() { val s = withContext(Dispatchers.IO) { sources() }; _state.update { it.copy(sources = s) } }

    /** Always about the phone and the person's own record, also while samples show. */
    private suspend fun sources(): RhythmState.Sources {
        val counts = HashMap<String, Long>()
        db.rhythmDao().counts().forEach { c -> if (c.src != ai.ebbflow.rhythm.Mine.ME) (SourceIds.idOf(c.src) ?: "src:${c.src}").let { counts[it] = (counts[it] ?: 0) + c.n } }
        return RhythmState.Sources(health.status(), runCatching { health.granted() }.getOrDefault(emptySet()), usage.allowed(),
            runCatching { feeds.statuses() }.getOrDefault(emptyList()), counts, off(), runCatching { health.extras() }.getOrDefault(emptySet()), quiet())
    }

    /** Sources the person doesn't want to be asked about on Today. */
    fun quiet(): Set<String> = realPrefs.getStringSet(K_QUIET, emptySet()).orEmpty()
    suspend fun hush(id: String) { realPrefs.edit().putStringSet(K_QUIET, quiet() + id).apply(); refreshSources() }

    private fun off(): Set<String> = realPrefs.getStringSet(K_OFF, emptySet()).orEmpty()

    /** Stops reading one source and hides everything it wrote, until [reconnect]. */
    suspend fun withdraw(id: String): Int = work { _ ->
        realPrefs.edit().putStringSet(K_OFF, off() + id).apply()
        if (id == SourceIds.HEALTH) HealthConnectSource.Kind.entries.forEach { unmark(realPrefs, it) }
        if (id == SourceIds.PHONE) PhoneWatcher.stop(context)
        real.withdraw(SourceIds.srcs(id))
    }

    /** Reads a stopped source again: everything it wrote before is back, and the days between are read. */
    suspend fun reconnect(id: String) {
        work { _ -> realPrefs.edit().putStringSet(K_OFF, off() - id).apply(); real.resume(SourceIds.srcs(id)) }
        sync()
    }

    /** Removes what is kept of a sensitive signal that is off, for good. */
    suspend fun dropKept(key: String): Int = work { l ->
        if (!sampleMode) HealthConnectSource.Kind.entries.filter { it.sensitive == key }.forEach { realPrefs.edit().remove(K_HC_MARK + it.name).remove(K_HC_GONE + it.name).remove(K_HC_DONE + it.name).remove(K_HC_BACK + it.name).remove(K_HC_FIRST + it.name).remove(K_HC_WHOLE + it.name).apply() }
        if (!sampleMode) realPrefs.edit().putBoolean(K_WIPE, true).commit()
        val n = l.dropKept(key); if (!sampleMode) wipe(); n
    }

    /**
     * What was deleted is gone from the tables, and copies of it can still lie in pages of the file that nothing uses any more, and in its
     * log. This writes the file anew without them. When it can't, on a full phone, the next sync tries again.
     */
    private fun wipe(tries: Int = 5) = runCatching {
        val file = db.openHelper.writableDatabase; file.execSQL("VACUUM")
        repeat(tries) {
            val busy = file.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c -> !c.moveToFirst() || c.getInt(0) != 0 }
            if (!busy) { realPrefs.edit().remove(K_WIPE).apply(); return@runCatching }
            Thread.sleep(200)
        }
        error("the file is in use")
    }.onFailure { Log.w(TAG, "Not wiped yet: ${it.message}") }

    // Taking it with you.

    /** The person's own record, whatever is on screen: neither an export nor a backup is ever made of samples. */
    suspend fun writeRecord(out: OutputStream, locked: Boolean = false) = work(redraw = false) { _ -> ZipSink(out).use { real.export(it, off(), locked) } }

    /** Looks through an export or a backup without keeping anything: what is in it, or why it cannot be used. */
    suspend fun check(open: () -> InputStream, passphrase: CharArray?): RepoImport.Summary = withContext(Dispatchers.IO) { plain(open(), passphrase).use { Ledger.check(it.asByteSource()) } }

    /** Brings an export or a backup into the record. The same file can be restored twice; choices made on this phone win. */
    suspend fun restore(open: () -> InputStream, passphrase: CharArray?): RepoImport.Summary = work { l ->
        check(!sampleMode) { "Leave samples first" }
        // Before, not after: a restore that is cut off must not open on Welcome with a record behind it.
        val read = l.store.counts().keys; val fresh = !started(); prefs.edit().putBoolean(K_STARTED, true).commit()
        val summary = runCatching { plain(open(), passphrase).use { l.restore(it.asByteSource(), off().flatMapTo(HashSet(), SourceIds::srcs)) } }.getOrElse { if (fresh) prefs.edit().remove(K_STARTED).apply(); throw it }
        // A beta record names the app and not the device. Reading the last month again replaces those rows.
        // What was stopped stays stopped, and can be read again under Sources like any other.
        val halted = summary.stopped.map { SourceIds.idOf(it) ?: "src:$it" } + summary.off.filter { id -> SourceIds.srcs(id).let { s -> s.isNotEmpty() && s.none(read::contains) } }
        HealthConnectSource.Kind.entries.forEach { unmark(prefs, it) }
        prefs.edit().putStringSet(K_OFF, off() + halted).apply(); if (SourceIds.PHONE in halted) PhoneWatcher.stop(context)
        l.preferHours(UsageSource.SRC_DAILY, UsageSource.SRC)
        summary
    }

    /** The zip inside: opened with the passphrase when the file is locked. */
    private fun plain(input: InputStream, passphrase: CharArray?): InputStream {
        val file = java.io.BufferedInputStream(input)
        file.mark(64); val head = ByteArray(32); val n = file.read(head); file.reset()
        return if (n > 0 && Age.looksLike(head)) Age.decrypt(file, passphrase ?: throw Locked()).buffered() else file
    }

    /** The file is locked and needs its passphrase. */
    class Locked : Exception("Locked")

    /** Everything Ebbflow holds on this phone: the record, the samples, every setting. Files the person saved elsewhere are theirs. */
    suspend fun deleteEverything() = work { _ ->
        // A headset that is still recording would write on into the empty record.
        runCatching { context.stopService(android.content.Intent(context, ai.ebbflow.baseline.app.service.Mw75StreamingService::class.java)) }
        PhoneWatcher.stop(context); Backup(context).stop(); Reminders.cancel(context)
        made = null; AppDatabase.dropSample(context)
        db.clearAllTables(); real.forget()
        realPrefs.edit().clear().putBoolean(K_WIPE, true).commit(); wipe(20); samplePrefs.edit().clear().apply()
        // The new record is not the old one's: it must never make room for itself among the backups of what was here.
        Backup.forgetPhone(context)
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        _state.value = RhythmState(started = false)
    }

    // Samples.

    /** Shows a made-up record in its own database file. The person's record is not read or written while it shows. */
    suspend fun enterSample(days: Int = SAMPLE_DAYS, density: Double = 1.0) = work { _ ->
        AppDatabase.dropSample(context); made = null
        samplePrefs.edit().clear().apply(); realPrefs.edit().putBoolean(K_SAMPLE, true).apply()
        val l = ledger; val r = SampleRecord.generate(days, l.today(), zone, density = density, until = System.currentTimeMillis())
        l.mine = r.mine; l.add(r.observations, r.labels); l.settleAll()
        samplePrefs.edit().putLong(K_SYNC, System.currentTimeMillis()).apply()
    }

    /** Leaves sample mode and deletes the sample file. The person's record is shown again as it was. */
    suspend fun leaveSample() = work { _ ->
        realPrefs.edit().putBoolean(K_SAMPLE, false).apply()
        made = null; AppDatabase.dropSample(context); samplePrefs.edit().clear().apply()
    }

    companion object {
        const val VERSION = "1.0.0"
        const val SAMPLE_DAYS = 150
        private const val TAG = "Rhythm"
        private const val LOOK = "today.json"
        private const val K_STARTED = "started"
        private const val K_HC_MARK = "hc.mark."
        private const val K_HC_BACK = "hc.back."
        private const val K_HC_FIRST = "hc.first."
        private const val K_HC_GONE = "hc.gone."
        private const val K_HC_SWEEP = "hc.sweep."
        private const val K_HC_SWEPT = "hc.swept."
        private const val K_HC_WHOLE = "hc.whole"
        /** How far back Health Connect lets an app read without the history permission. */
        private const val HC_DAYS = 29
        private const val HISTORY_DAYS = 730
        /** Android keeps detailed usage events for about a week. */
        private const val USAGE_DAYS = 6L
        /** Goes up when a new kind of reading is taken from Android's log. */
        private const val USAGE_READS = 3
        private const val K_USAGE_READS = "usage.reads"
        private const val K_LOOKS = "looks.lastHour"
        private const val K_WATCH = "phone.watch"
        private const val K_EVENING = "usage.evening"
        private const val K_QUIET = "sources.quiet"
        private const val K_HC_DONE = "hc.done."
        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 24 * HOUR_MS
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        private const val K_USAGE = "usage.lastHour"
        private const val K_EEG = "eeg.last"
        private const val K_SYNC = "sync.last"
        private const val K_SAMPLE = "mode.sample"
        private const val K_WIPE = "wipe"
        private const val K_OFF = "sources.off"
        private const val FEED_OVERLAP_MS = 6L * HOUR_MS

        @Volatile private var instance: RhythmRepository? = null

        fun get(context: Context): RhythmRepository = instance ?: synchronized(this) {
            instance ?: RhythmRepository(context.applicationContext).also { instance = it }
        }
    }
}
