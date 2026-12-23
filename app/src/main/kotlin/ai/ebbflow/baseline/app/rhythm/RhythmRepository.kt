package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.BaselineRow
import ai.ebbflow.baseline.app.data.CoverageRow
import ai.ebbflow.baseline.app.data.LabelRow
import ai.ebbflow.baseline.app.data.ObservationRow
import ai.ebbflow.baseline.app.data.ResolvedRow
import ai.ebbflow.baseline.app.ingest.EegSource
import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.ingest.PhoneWatcher
import ai.ebbflow.baseline.app.ingest.UsageSource
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.DayInPerspective
import ai.ebbflow.rhythm.DayLines
import ai.ebbflow.rhythm.DayTable
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.EbbflowState
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Perspective
import ai.ebbflow.rhythm.PhoneStates
import ai.ebbflow.rhythm.Reconcile
import ai.ebbflow.rhythm.RepoExport
import ai.ebbflow.rhythm.RepoImport
import ai.ebbflow.rhythm.RepoSink
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.RhythmEngine
import ai.ebbflow.rhythm.RhythmSnapshot
import ai.ebbflow.rhythm.RulesPreview
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceGraph
import ai.ebbflow.rhythm.SourceOrder
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.StateLook
import ai.ebbflow.rhythm.Why
import ai.ebbflow.rhythm.ZipSink
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.SortedMap
import java.util.SortedSet
import java.util.TreeMap
import java.util.TreeSet

/** What the views draw. Everything in it was computed on this phone from this phone's record. */
data class RhythmState(
    val snapshot: RhythmSnapshot?,
    /** One value per signal per day, after sources were settled. */
    val days: DayTable,
    /** The settled days with who told them and why, for signals several devices can record. */
    val resolved: Map<String, SortedMap<LocalDate, Resolved>>,
    /** Today against the same weekday, up to the same hour. */
    val perspectives: Map<String, DayInPerspective>,
    /** Readings in the record, withdrawn ones not counted. */
    val readings: Long,
    val names: SourceNames,
    val sourceGraph: SourceGraph,
    val rules: SourceRules,
    val labels: Map<String, String>,
    val available: List<String>,
    val selected: Set<String>,
    val baselineHistory: List<BaselineFile>,
    val lastSyncMs: Long?,
    val syncing: Boolean,
    val sources: Sources,
    /** True while the record shown is made-up sample data from its own database file. */
    val sample: Boolean = false,
) {
    fun labelOf(key: String): String = labels[key] ?: Signals.kindOf(key).label

    /** Two devices of the same kind that recorded together while nobody has said which one leads. */
    fun undecided(): Pair<String, String>? = resolved.values.asSequence().flatMap { it.values }.filter { it.provisional }
        .flatMap { d -> val lead = d.stretches.first { it.why == Why.PROVISIONAL }.device
            d.others.asSequence().filter { !it.copy && it.kind == names.kindOf(lead) }.map { listOf(lead, it.device).sorted() } }
        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let { it[0] to it[1] }

    data class Sources(
        val healthConnect: HealthConnectSource.Status,
        val healthGranted: Int,
        val usageAllowed: Boolean,
        val eegMinutes: Long,
        val feeds: List<FeedSource.Status> = emptyList(),
        /** Readings in the record per source id ([SourceIds]), withdrawn ones not counted. */
        val counts: Map<String, Long> = emptyMap(),
        /** Sources the person withdrew; Ebbflow does not read them until they connect them again. */
        val off: Set<String> = emptySet(),
        /** Extra Health Connect permissions this phone offers, and the ones allowed. */
        val extrasOffered: Set<String> = emptySet(),
        val extrasGranted: Set<String> = emptySet(),
    )

    companion object {
        val EMPTY = RhythmState(null, DayTable(emptyMap()), emptyMap(), emptyMap(), 0, SourceNames(), SourceGraph(emptyList(), emptyList()), SourceRules(),
            emptyMap(), emptyList(), emptySet(), emptyList(), null, false,
            Sources(HealthConnectSource.Status.UNAVAILABLE, 0, false, 0))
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
 * The one place the record is read, written and analysed.
 *
 * Sync brings in what the sources have, takes back what they no longer have, settles the days that changed
 * and then runs the open engine over the day totals. The record is never loaded whole, so years of it cost
 * about as much as a month.
 */
class RhythmRepository private constructor(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val realPrefs = context.getSharedPreferences("rhythm", Context.MODE_PRIVATE)
    private val samplePrefs = context.getSharedPreferences("rhythm-sample", Context.MODE_PRIVATE)
    private val health = HealthConnectSource(context)
    private val usage = UsageSource(context)
    private val feeds = FeedSource(context)
    private val eeg = EegSource(db.signalQualitySampleDao())

    /** Sample mode swaps in a separate database file and preferences; the real record is never written. */
    val sampleMode: Boolean get() = realPrefs.getBoolean(K_SAMPLE, false)
    private val dao get() = if (sampleMode) AppDatabase.sample(context).rhythmDao() else db.rhythmDao()
    private val prefs get() = if (sampleMode) samplePrefs else realPrefs
    private val engine = RhythmEngine(appVersion = VERSION)
    private val lock = Mutex()

    private val _state = MutableStateFlow(RhythmState.EMPTY)
    val state: StateFlow<RhythmState> = _state

    val healthSource get() = health
    val usageSource get() = usage
    val feedSource get() = feeds

    /** Settled days by signal, kept in memory between runs and in step with the store. */
    private val settled = HashMap<String, TreeMap<LocalDate, Resolved>>()
    private var settledFor: Boolean? = null // which record the cache holds: sample or real

    /**
     * Pulls new readings from every allowed source, then re-analyses. Safe to call often. [closed] is true
     * when the app is not open: Health Connect may then be read only with its own permission for that.
     */
    suspend fun sync(closed: Boolean = false): Unit = lock.withLock {
        withContext(Dispatchers.IO) {
            if (sampleMode) { analyse(); return@withContext } // sample mode reads nothing from the phone
            _state.value = _state.value.copy(syncing = true)
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val off = off()
            val dirty = sortedSetOf<LocalDate>()

            if (SourceIds.HEALTH !in off) runCatching { syncHealth(now, zone, closed, dirty) }
                .onFailure { Log.w(TAG, "Health Connect read skipped: ${it.message}") }

            var themeKnown = false
            if (SourceIds.USAGE !in off) runCatching { if (usage.allowed()) themeKnown = syncUsage(now, zone) }
                .onFailure { Log.w(TAG, "Usage read skipped: ${it.message}") }

            if (watchesPhone()) runCatching { syncLooks(now, zone, themeKnown) }
                .onFailure { Log.w(TAG, "Phone state skipped: ${it.message}") }

            if (SourceIds.EEG !in off) runCatching {
                val minuteNow = now.toEpochMilli() / EegSource.MINUTE_MS * EegSource.MINUTE_MS
                store(eeg.read(prefs.getLong(K_EEG, 0L), minuteNow))
                prefs.edit().putLong(K_EEG, minuteNow).apply()
            }.onFailure { Log.w(TAG, "EEG read skipped: ${it.message}") }

            // The other apps' feeds, each only once the person has allowed it.
            feeds.statuses().filter { it.granted && it.installedPackage != null }.forEach { st ->
                val pkg = st.installedPackage!!
                if (SourceIds.feed(pkg) in off) return@forEach
                runCatching {
                    // Re-read the last hours: an app's current hour is served once it ends, and may grow
                    // if the app writes late. Those rows are replaced; rows withdrawn here stay withdrawn.
                    val src = FeedSource.srcFor(pkg)
                    val since = (dao.latestAt(src) ?: 0L).let { if (it > 0) it - FEED_OVERLAP_MS else 0L }
                    val read = feeds.read(st.producer, pkg, since)
                    read.kinds.forEach(Signals::declare)
                    val withdrawn = read.observations.map { it.id }.chunked(500).flatMap { dao.retractedAmong(it) }.toSet()
                    val fresh = read.observations.filter { it.id !in withdrawn }
                    fresh.chunked(500).forEach { chunk -> dao.upsertAll(chunk.map(ObservationRow::of)) }
                    if (read.labels.isNotEmpty()) dao.upsertLabels(read.labels.map { LabelRow(it.key, it.value) })
                    // The app answered, so a day without a reading is a day it did not happen.
                    val first = fresh.minOfOrNull { Series.localDate(it) }
                    if (first != null) cover(src, first, LocalDate.now(zone).minusDays(1))
                }.onFailure { Log.w(TAG, "${st.producer.name} feed skipped: ${it.message}") }
            }

            prefs.edit().putLong(K_SYNC, now.toEpochMilli()).apply()
            settleChanged(dirty)
            analyse()
        }
    }

    private suspend fun syncHealth(now: Instant, zone: ZoneId, closed: Boolean, dirty: MutableSet<LocalDate>) {
        val grants = health.granted()
        if (closed && HealthConnectSource.IN_BACKGROUND !in grants) return
        val month = LocalDate.now(zone).minusDays(HC_DAYS)
        // Health Connect says what changed, but its list of deletions is not something to rest a number on: the last
        // days are read again each time, and the whole month once a day.
        val near = LocalDate.now(zone).minusDays(2)
        val whole = now.toEpochMilli() - prefs.getLong(K_HC_WHOLE, 0L) > 20 * HOUR_MS
        for (kind in HealthConnectSource.Kind.entries) if (kind.permission in grants) runCatching {
            val mark = prefs.getString(K_HC_MARK + kind.name, null)
            val next: String; val from: LocalDate
            if (mark == null) { next = health.mark(kind); from = month }
            else {
                val since = health.since(kind, mark)
                next = since.next
                from = if (since.all || whole) month else maxOf(minOf(since.from?.atZone(zone)?.toLocalDate() ?: near, near), month)
            }
            readHealth(kind, from, now, zone, dirty)
            prefs.edit().putString(K_HC_MARK + kind.name, next).apply()
            if (HealthConnectSource.HISTORY in grants) readHistory(kind, month, zone, dirty)
        }.onFailure { Log.w(TAG, "Health Connect ${kind.name} skipped: ${it.message}") }
        if (whole) prefs.edit().putLong(K_HC_WHOLE, now.toEpochMilli()).apply()
    }

    /** Reads whole days again and brings the record in line with them: added, edited and deleted readings. */
    private suspend fun readHealth(kind: HealthConnectSource.Kind, from: LocalDate, now: Instant, zone: ZoneId, dirty: MutableSet<LocalDate>) {
        val step = if (kind == HealthConnectSource.Kind.HEART) 5L else 15L
        var day = from; val end = now.atZone(zone).toLocalDate()
        while (!day.isAfter(end)) {
            val last = minOf(day.plusDays(step - 1), end)
            val a = day.atStartOfDay(zone).toInstant(); val b = minOf(last.plusDays(1).atStartOfDay(zone).toInstant(), now)
            fun inside(o: Observation) = o.atMs >= a.toEpochMilli() && o.atMs < b.toEpochMilli()
            // A night starts the evening before, so read a little wider than what is brought in line.
            val fresh = health.read(kind, a.minus(Duration.ofHours(36)), b).filter(::inside)
            val stored = dao.ofSource(HealthConnectSource.SRC, day.toEpochDay() - 1, last.toEpochDay() + 1).map { it.toObservation() }.filter { kind.owns(it.key) && inside(it) }
            val plan = Reconcile.plan(stored, fresh)
            plan.write.chunked(500).forEach { dao.upsertAll(it.map(ObservationRow::of)) }
            plan.withdraw.chunked(500).forEach { dao.retractGone(it, now.toEpochMilli()) }
            val gone = plan.withdraw.toHashSet()
            (plan.write + stored.filter { it.id in gone }).forEach { dirty += Series.localDate(it) }
            day = last.plusDays(1)
        }
    }

    /** Once, going back in time a month at a go, and picking up where it stopped. Amounts are kept in quarter hours. */
    private suspend fun readHistory(kind: HealthConnectSource.Kind, month: LocalDate, zone: ZoneId, dirty: MutableSet<LocalDate>) {
        val oldest = month.minusDays(HISTORY_DAYS)
        var until = prefs.getLong(K_HC_BACK + kind.name, month.toEpochDay()).let(LocalDate::ofEpochDay)
        while (until.isAfter(oldest)) {
            val from = maxOf(until.minusDays(30), oldest)
            val a = from.atStartOfDay(zone).toInstant(); val b = until.atStartOfDay(zone).toInstant()
            val rows = health.read(kind, a.minus(Duration.ofHours(36)), b, coarse = true).filter { it.atMs >= a.toEpochMilli() && it.atMs < b.toEpochMilli() }
            store(rows)
            rows.forEach { dirty += Series.localDate(it) }
            prefs.edit().putLong(K_HC_BACK + kind.name, from.toEpochDay()).apply()
            until = from
        }
    }

    /** Whole clock hours only, so an hour is written once. Returns whether Android's log knew the theme. */
    private suspend fun syncUsage(now: Instant, zone: ZoneId): Boolean {
        val hourNow = now.atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant()
        val last = prefs.getLong(K_USAGE, 0L)
        val kept = hourNow.minus(Duration.ofDays(USAGE_DAYS)).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        val since = if (last == 0L) kept else maxOf(Instant.ofEpochMilli(last), kept)
        if (last == 0L) {
            val older = usage.readDailyBefore(since.minus(Duration.ofDays(30)), since)
            store(older.observations, older.labels)
            dao.preferHours(UsageSource.SRC_DAILY, UsageSource.SRC, now.toEpochMilli())
        }
        val recent = usage.read(since, hourNow)
        if (!recent.read) return false
        store(recent.observations, recent.labels)
        val today = LocalDate.now(zone); val first = since.atZone(zone).toLocalDate()
        for (src in listOf(UsageSource.SRC, PhoneStates.SRC)) cover(src, first, today.minusDays(1))
        // The night's rest from the phone, once the morning is over.
        var day = first
        while (!day.isAfter(today)) {
            val end = day.atTime(14, 0).atZone(zone).toInstant()
            if (end.isBefore(now)) PhoneStates.rest(usage.screenOn(day.minusDays(1).atTime(12, 0).atZone(zone).toInstant(), end), day, zone)?.let { store(listOf(it)) }
            day = day.plusDays(1)
        }
        prefs.edit().putLong(K_USAGE, hourNow.toEpochMilli()).apply()
        return recent.themeKnown
    }

    private suspend fun syncLooks(now: Instant, zone: ZoneId, themeKnown: Boolean) {
        PhoneWatcher.start(context)
        PhoneWatcher.note(context)
        val hourNow = now.atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val from = prefs.getLong(K_LOOKS, hourNow - 7 * DAY_MS)
        if (from >= hourNow) return
        val looks = dao.looks(from - 3 * HOUR_MS).map { StateLook(it.atMs, StateLook.Sound.valueOf(it.sound), it.dnd, it.dark, it.seen) }
        store(PhoneStates.looks(looks, from, hourNow, zone.id).filterNot { themeKnown && it.key == Signals.PHONE_DARK.key })
        // Half a day of looks is enough to call a state that never showed up a zero.
        looks.groupingBy { Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate() }.eachCount()
            .filter { it.value >= 24 && it.key < LocalDate.now(zone) }.keys.forEach { cover(PhoneStates.SRC_LOOKS, it, it) }
        dao.dropLooks(hourNow - 14 * DAY_MS)
        prefs.edit().putLong(K_LOOKS, hourNow).apply()
    }

    /** Sound mode, Do Not Disturb and theme are noted once app usage is allowed or the person starts it, until they stop it. */
    fun watchesPhone(): Boolean = SourceIds.PHONE !in off() && (realPrefs.getBoolean(K_WATCH, false) || usage.allowed())

    suspend fun watchPhone() { realPrefs.edit().putBoolean(K_WATCH, true).putStringSet(K_OFF, off() - SourceIds.PHONE).apply(); sync() }

    private suspend fun cover(src: String, from: LocalDate, until: LocalDate) {
        if (until < from) return
        dao.cover((from.toEpochDay()..until.toEpochDay()).map { CoverageRow(src, it) })
    }

    // Settling: which device is believed for which stretch.

    private fun rules(): SourceRules = prefs.getString(K_RULES, null)?.let { runCatching { JSON.decodeFromString(SourceRules.serializer(), it) }.getOrNull() } ?: SourceRules()

    /** Settles the days that changed, and the night after each, or the whole record when the rules of settling are new. */
    private suspend fun settleChanged(dirty: Set<LocalDate>) {
        loadSettled()
        if (prefs.getString(K_ALGO, null) != Resolver.ALGO) return settleAll()
        settle(dirty.flatMapTo(sortedSetOf()) { listOf(it, it.plusDays(1)) }, rules()).let { keep(it) }
    }

    private suspend fun settleAll() {
        loadSettled()
        val days = dao.bodyDays().map(LocalDate::ofEpochDay)
        keep(settle(days.flatMapTo(sortedSetOf()) { listOf(it, it.plusDays(1)) }, rules()))
        prefs.edit().putString(K_ALGO, Resolver.ALGO).apply()
    }

    /** Works out [days] under [rules], a few weeks of readings in memory at a time. Nothing is stored. */
    private suspend fun settle(days: SortedSet<LocalDate>, rules: SourceRules): Map<LocalDate, List<Resolved>> {
        if (days.isEmpty()) return emptyMap()
        val seen = dao.bodySources(days.first().toEpochDay() - SourceOrder.LOOK_BACK, days.last().toEpochDay() + 1)
        val recorded = seen.groupBy { Resolver.groupKey(it.key) }.mapValues { (_, rows) ->
            rows.groupBy { SourceRef(it.app ?: it.device ?: it.src, it.device.takeIf { _ -> it.app != null }, it.deviceKind?.let(DeviceKind::valueOf) ?: DeviceKind.UNKNOWN) }
                .mapValues { (_, r) -> r.mapTo(TreeSet()) { LocalDate.ofEpochDay(it.day) } as SortedSet<LocalDate> }
        }
        val resolver = Resolver(SourceOrder(recorded, rules))
        val out = HashMap<LocalDate, List<Resolved>>()
        for (some in days.chunked(14)) {
            val rows = dao.body(some.first().toEpochDay() - 2, some.last().toEpochDay() + 1).map { it.toObservation() }.groupBy { Series.localDate(it) }
            for (d in some) out[d] = resolver.day(listOf(d.minusDays(2), d.minusDays(1), d, d.plusDays(1)).flatMap { rows[it].orEmpty() }, d).map { it.resolved }
        }
        return out
    }

    private suspend fun keep(days: Map<LocalDate, List<Resolved>>) {
        for ((day, told) in days) {
            settled.values.forEach { it.remove(day) }
            told.forEach { settled.getOrPut(it.key) { TreeMap() }[day] = it }
            dao.clearResolved(day.toEpochDay(), day.toEpochDay())
        }
        days.values.flatten().chunked(500).forEach { rows -> dao.putResolved(rows.map { ResolvedRow(it.key, it.day.toEpochDay(), it.value, JSON.encodeToString(Resolved.serializer(), it)) }) }
        settled.values.removeAll { it.isEmpty() }
    }

    private suspend fun loadSettled() {
        if (settledFor == sampleMode) return
        settled.clear()
        dao.resolved().forEach { r -> runCatching { JSON.decodeFromString(Resolved.serializer(), r.json) }.getOrNull()?.let { settled.getOrPut(r.key) { TreeMap() }[it.day] = it } }
        settledFor = sampleMode
    }

    /** Keeps new rules and settles the whole record again under them. The readings are not touched. */
    suspend fun setRules(rules: SourceRules) = lock.withLock {
        withContext(Dispatchers.IO) {
            prefs.edit().putString(K_RULES, JSON.encodeToString(SourceRules.serializer(), rules)).apply()
            settleAll(); analyse()
        }
    }

    /** What [rules] would do to the last three months, without keeping anything. */
    suspend fun preview(rules: SourceRules): List<RulesPreview> = lock.withLock {
        withContext(Dispatchers.IO) {
            loadSettled()
            val from = LocalDate.now().minusDays(89)
            val before = settled.values.flatMap { it.tailMap(from).values }
            val after = settle(before.mapTo(sortedSetOf()) { it.day }, rules).values.flatten()
            RulesPreview.compare(before, after)
        }
    }

    /** One day as lines across time. [key] limits the device lines to one signal. */
    suspend fun lines(day: LocalDate, key: String? = null): DayLines = withContext(Dispatchers.IO) {
        val d = day.toEpochDay()
        val rows = dao.body(d - 1, d + 1) + dao.plainReadings(DayLines.PHONE_KEYS, d, d)
        DayLines.of(day, ZoneId.systemDefault(), rows.map { it.toObservation() }, lock.withLock { loadSettled(); settled.values.mapNotNull { it[day] } }, key)
    }

    /** Health Connect's own step total for a day, to show beside Ebbflow's. Null when it cannot be read. */
    suspend fun healthConnectSteps(day: LocalDate): Long? = if (sampleMode) null else withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        runCatching { health.ownStepTotal(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant()) }.getOrNull()
    }

    /** Recomputes everything the views show from the day totals. */
    suspend fun analyse() = withContext(Dispatchers.Default) {
        loadSettled()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val labels = dao.labels().associate { it.key to it.label }
        val table = table()
        val available = table.keys.filterNot(Resolver::isRaw).sorted()
        val selected = selectedKeys(available)
        val history = dao.baselines().mapNotNull { runCatching { BaselineFile.parse(it.json) }.getOrNull() }
        val previous = history.firstOrNull()

        // The last weeks hour by hour: settled hours for signals several devices record, readings for the rest.
        val from = today.minusWeeks(Perspective.WEEKS.toLong())
        val plain = selected.filterNot(Resolver::settles)
        val recent = selected.filter(Resolver::settles).flatMap { k -> settled[k]?.tailMap(from)?.values.orEmpty().flatMap { it.hourly(zone) } } +
            plain.chunked(200).flatMap { dao.plainReadings(it, from.toEpochDay(), today.toEpochDay()) }.map { it.toObservation() }

        val snapshot = if (selected.isEmpty()) null else engine.analyse(table, recent, selected, today, zone, Instant.now(), previous)
        var allBaselines = history
        if (snapshot != null && snapshot.baseline.signals.isNotEmpty() && engine.needsNewBaseline(previous, snapshot.baseline.signals.map { it.key }, today)) {
            val file = snapshot.baseline
            dao.insertBaseline(BaselineRow(file.id, file.window.until, System.currentTimeMillis(), file.toJson()))
            allBaselines = listOf(file) + history.filter { it.id != file.id }
        }
        val byKey = recent.groupBy { it.key }
        val hour = java.time.LocalTime.now(zone).hour

        _state.value = RhythmState(
            snapshot = snapshot,
            days = table,
            resolved = settled.mapValues { (_, d) -> TreeMap(d) },
            perspectives = selected.mapNotNull { k -> Perspective.of(table, k, today, byKey[k].orEmpty(), hour)?.let { k to it } }.toMap(),
            readings = dao.activeCount(),
            names = SourceNames.of(context, dao.bodySources(0, Long.MAX_VALUE)),
            sourceGraph = SourceGraph.of(settled.values.flatMap { it.tailMap(today.minusDays(89)).values },
                dao.plainSources().filterNot { it.key.startsWith(Signals.APP_MINUTES_PREFIX) }.map { Triple(it.key, it.src, it.days) }),
            rules = rules(),
            labels = labels,
            available = available,
            selected = selected,
            baselineHistory = allBaselines,
            lastSyncMs = prefs.getLong(K_SYNC, 0L).takeIf { it > 0 },
            syncing = false,
            sources = sources(),
            sample = sampleMode,
        )
    }

    /** Every signal's days: totals added up by the store, and the settled days. */
    private suspend fun table(): DayTable {
        val covered = dao.coverage().groupBy({ it.src }, { LocalDate.ofEpochDay(it.day) })
        val srcs = dao.plainSources().groupBy({ it.key }, { it.src })
        val totals = dao.plainDays()
        val lasts = totals.mapTo(HashSet()) { it.key }.filter { Signals.kindOf(it).rollup == DailyRollup.LAST }
        val last = lasts.chunked(200).flatMap { dao.plainLast(it) }.associateBy({ it.key to it.day }, { it.value })
        val plain = totals.groupBy { it.key }.mapValues { (key, rows) ->
            val rollup = Signals.kindOf(key).rollup
            val days = rows.associateTo(TreeMap<LocalDate, Double>()) { r ->
                LocalDate.ofEpochDay(r.day) to when (rollup) { DailyRollup.SUM -> r.total; DailyRollup.MEAN -> r.mean; DailyRollup.LAST -> last[r.key to r.day] ?: r.mean }
            }
            DayTable.withZeros(key, days, srcs[key].orEmpty().flatMapTo(HashSet()) { covered[it].orEmpty() })
        }
        val body = settled.values.flatMap { it.values }
        return DayTable.of(body, DayTable(plain, totals.associate { it.key to it.unit }), body.mapTo(HashSet()) { it.day }.apply { remove(LocalDate.now()) })
    }

    suspend fun refreshSources() {
        _state.value = _state.value.copy(sources = sources())
    }

    private suspend fun sources(): RhythmState.Sources {
        // Counts come from the real record even in sample mode: the Sources view always describes the phone.
        val real = db.rhythmDao()
        val counts = mutableMapOf<String, Long>()
        real.countsBySource().forEach { sc -> SourceIds.idOf(sc.src)?.let { counts[it] = (counts[it] ?: 0) + sc.n } }
        return RhythmState.Sources(
            healthConnect = health.status(),
            healthGranted = runCatching { health.granted().count { it in HealthConnectSource.PERMISSIONS } }.getOrDefault(0),
            usageAllowed = usage.allowed(),
            eegMinutes = (counts[SourceIds.EEG] ?: 0) / 2, // two readings a minute
            feeds = runCatching { feeds.statuses() }.getOrDefault(emptyList()),
            counts = counts,
            off = off(),
            extrasOffered = runCatching { health.extras() }.getOrDefault(emptySet()),
            extrasGranted = runCatching { health.granted() }.getOrDefault(emptySet()).filterTo(HashSet()) { it == HealthConnectSource.IN_BACKGROUND || it == HealthConnectSource.HISTORY },
        )
    }

    private fun off(): Set<String> = realPrefs.getStringSet(K_OFF, emptySet()).orEmpty()

    /** Lets a withdrawn source be read again. Readings it wrote before stay withdrawn. */
    suspend fun reconnect(id: String) {
        realPrefs.edit().putStringSet(K_OFF, off() - id).apply()
        refreshSources()
    }

    /** The person's choice of signals for their normal. Until they choose, every non-app signal with data. */
    private fun selectedKeys(available: List<String>): Set<String> {
        val chosen = prefs.getStringSet(K_SELECTED, null)
        return chosen?.filter { it in available }?.toSet()
            ?: available.filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) }.toSet()
    }

    suspend fun setSelected(key: String, on: Boolean) {
        val current = _state.value.selected.toMutableSet()
        if (on) current += key else current -= key
        prefs.edit().putStringSet(K_SELECTED, current).apply()
        analyse()
    }

    /**
     * Writes the whole record as a personal-data-repo zip to a place the person picked. Refused in sample
     * mode: an export is the person's record, and sample data is not theirs.
     */
    suspend fun export(out: OutputStream) = lock.withLock {
        check(!sampleMode) { "Sample data is never exported" }
        withContext(Dispatchers.IO) { ZipSink(out).use { write(it) } }
    }

    /** The person's own record, whatever is on screen: a backup is never made of samples. */
    suspend fun writeRecord(out: OutputStream) = lock.withLock {
        check(!sampleMode) { "Sample data is never backed up" }
        withContext(Dispatchers.IO) { ZipSink(out).use { write(it) } }
    }

    /** Looks through an export or a backup without keeping anything: what is in it, or why it cannot be used. */
    suspend fun check(open: () -> InputStream, passphrase: CharArray?): RepoImport.Summary = withContext(Dispatchers.IO) { plain(open(), passphrase).use { RepoImport().read(it) } }

    /**
     * Brings an export or a backup into the record. Readings already here are kept as they are, so the
     * same file can be restored twice, and what the person withdrew stays withdrawn. Choices made on this
     * phone are not overwritten. All of it happens, or none.
     */
    suspend fun restore(open: () -> InputStream, passphrase: CharArray?): RepoImport.Summary = lock.withLock {
        check(!sampleMode) { "Leave sample data first" }
        withContext(Dispatchers.IO) {
            var state: EbbflowState? = null
            val summary = db.runInTransaction<RepoImport.Summary> {
                plain(open(), passphrase).use { input ->
                    RepoImport().read(input, object : RepoImport.Keeper {
                        override fun readings(rows: List<Observation>) { dao.insertAllNow(rows.map(ObservationRow::of)) }
                        override fun baseline(file: BaselineFile) {
                            val made = runCatching { java.time.OffsetDateTime.parse(file.at).toInstant().toEpochMilli() }.getOrDefault(0L)
                            dao.insertBaselineNow(BaselineRow(file.id, file.window.until, made, file.toJson()))
                        }
                        override fun state(s: EbbflowState) { state = s }
                    })
                }
            }
            state?.let { s ->
                val here = dao.labels().mapTo(HashSet()) { it.key }
                dao.upsertLabels(s.labels.filterKeys { it !in here }.map { LabelRow(it.key, it.value) })
                s.coverage.forEach { (src, ranges) -> EbbflowState.days(ranges).chunked(500).forEach { days -> dao.cover(days.map { CoverageRow(src, it) }) } }
                prefs.edit().apply {
                    if (!prefs.contains(K_SELECTED)) s.selected?.let { putStringSet(K_SELECTED, it) }
                    if (!prefs.contains(K_RULES)) s.rules?.let { putString(K_RULES, JSON.encodeToString(SourceRules.serializer(), it)) }
                }.apply()
            }
            // A beta record names the app and not the device. Reading the last month again replaces those rows.
            prefs.edit().apply { HealthConnectSource.Kind.entries.forEach { remove(K_HC_MARK + it.name) } }.apply()
            dao.preferHours(UsageSource.SRC_DAILY, UsageSource.SRC, System.currentTimeMillis())
            settleAll(); analyse()
            summary
        }
    }

    /** The zip inside: opened with the passphrase when the file is locked. */
    private fun plain(input: InputStream, passphrase: CharArray?): InputStream {
        val file = java.io.BufferedInputStream(input)
        file.mark(64); val head = ByteArray(32); val n = file.read(head); file.reset()
        return if (n > 0 && Age.looksLike(head)) Age.decrypt(file, passphrase ?: throw Locked()).buffered() else file
    }

    /** The file is locked and needs its passphrase. */
    class Locked : Exception("This backup is locked. It needs its passphrase.")

    /** A month of readings in memory at a time. Withdrawn readings are written too: the export is the full record. */
    private suspend fun write(sink: RepoSink) {
        loadSettled()
        val s = _state.value
        val repo = RepoExport(VERSION, ZoneId.systemDefault())
        repo.writeManifest(sink)
        repo.writeState(sink, EbbflowState(dao.labels().associate { it.key to it.label }, prefs.getStringSet(K_SELECTED, null)?.toSet(), off(),
            dao.coverage().groupBy({ it.src }, { it.day }).mapValues { EbbflowState.ranges(it.value) }, rules()))
        val first = dao.firstDay(); val last = dao.lastDay()
        if (first != null && last != null) {
            var month = YearMonth.from(LocalDate.ofEpochDay(first))
            while (!month.isAfter(YearMonth.from(LocalDate.ofEpochDay(last)))) {
                dao.between(month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay()).map { it.toObservation() }
                    .groupBy { it.src }.toSortedMap().forEach { (src, rows) -> repo.writeStream(sink, src, month, rows) }
                month = month.plusMonths(1)
            }
        }
        repo.writeMetrics(sink, table())
        repo.writeResolved(sink, settled.values.flatMap { it.values }, s.sourceGraph)
        repo.writeBaselines(sink, s.baselineHistory)
        repo.writeDerived(sink, s.snapshot?.changes.orEmpty(), s.snapshot?.graph)
    }

    /**
     * Withdraws everything one source wrote and stops reading it. Rows are retracted, not deleted, so the
     * export still shows what was recorded and when it was withdrawn; nothing views or analysis use.
     */
    suspend fun withdraw(id: String): Int = lock.withLock {
        val real = db.rhythmDao()
        val at = System.currentTimeMillis()
        realPrefs.edit().putStringSet(K_OFF, off() + id).apply()
        val n = SourceIds.srcs(id).sumOf { real.retractSource(it, at) }
        if (id == SourceIds.HEALTH && !sampleMode) {
            // Reading starts afresh if it is connected again; what was withdrawn stays withdrawn.
            realPrefs.edit().apply { HealthConnectSource.Kind.entries.forEach { remove(K_HC_MARK + it.name) } }.apply()
            real.clearResolved(Long.MIN_VALUE, Long.MAX_VALUE); settled.clear(); settleAll()
        }
        if (id == SourceIds.PHONE) PhoneWatcher.stop(context)
        analyse()
        n
    }

    /**
     * Shows a made-up record instead of the person's: [days] of it, with gaps when [density] is below 1.
     * It goes into its own database file; the person's record is not read or written while it is shown.
     */
    suspend fun enterSample(days: Int = 120, density: Double = 1.0) = lock.withLock {
        withContext(Dispatchers.IO) {
            AppDatabase.dropSample(context)
            samplePrefs.edit().clear().apply()
            realPrefs.edit().putBoolean(K_SAMPLE, true).apply()
            val zone = ZoneId.systemDefault()
            val sample = SampleRecord.generate(days, LocalDate.now(zone), zone, density = density, until = System.currentTimeMillis())
            store(sample.observations, sample.labels)
            settledFor = null; settleAll()
            samplePrefs.edit().putLong(K_SYNC, System.currentTimeMillis()).apply()
            analyse()
        }
    }

    /** Leaves sample mode and deletes the sample file. The person's record is shown again as it was. */
    suspend fun leaveSample() = lock.withLock {
        withContext(Dispatchers.IO) {
            realPrefs.edit().putBoolean(K_SAMPLE, false).apply()
            AppDatabase.dropSample(context)
            samplePrefs.edit().clear().apply()
            settledFor = null
            analyse()
        }
    }

    private suspend fun store(observations: List<Observation>, labels: Map<String, String> = emptyMap()) {
        if (observations.isNotEmpty()) observations.chunked(500).forEach { dao.insertAll(it.map(ObservationRow::of)) }
        if (labels.isNotEmpty()) dao.upsertLabels(labels.map { LabelRow(it.key, it.value) })
    }

    companion object {
        const val VERSION = "0.3.0-beta"
        private const val TAG = "Rhythm"
        private const val K_HC_MARK = "hc.mark."
        private const val K_HC_BACK = "hc.back."
        private const val K_HC_WHOLE = "hc.whole"
        /** How far back Health Connect lets an app read without the history permission. */
        private const val HC_DAYS = 29L
        private const val HISTORY_DAYS = 730L
        /** Android keeps detailed usage events for about a week. */
        private const val USAGE_DAYS = 6L
        private const val K_LOOKS = "looks.lastHour"
        private const val K_WATCH = "phone.watch"
        private const val K_RULES = "source.rules"
        private const val K_ALGO = "settled.algo"
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 24 * HOUR_MS
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        private const val K_USAGE = "usage.lastHour"
        private const val K_EEG = "eeg.last"
        private const val K_SYNC = "sync.last"
        private const val K_SELECTED = "selected"
        private const val K_SAMPLE = "mode.sample"
        private const val K_OFF = "sources.off"
        private const val FEED_OVERLAP_MS = 6L * 3_600_000L

        @Volatile private var instance: RhythmRepository? = null

        fun get(context: Context): RhythmRepository = instance ?: synchronized(this) {
            instance ?: RhythmRepository(context.applicationContext).also { instance = it }
        }
    }
}
