package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.BaselineRow
import ai.ebbflow.baseline.app.data.LabelRow
import ai.ebbflow.baseline.app.data.ObservationRow
import ai.ebbflow.baseline.app.ingest.EegSource
import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.ingest.UsageSource
import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.RepoExport
import ai.ebbflow.rhythm.RhythmEngine
import ai.ebbflow.rhythm.RhythmSnapshot
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.ZipSink
import ai.ebbflow.rhythm.activeOnly
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the views draw. Everything in it was computed on this phone from this phone's record. */
data class RhythmState(
    val snapshot: RhythmSnapshot?,
    val observations: List<Observation>,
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
    )

    companion object {
        val EMPTY = RhythmState(null, emptyList(), emptyMap(), emptyList(), emptySet(), emptyList(), null, false,
            Sources(HealthConnectSource.Status.UNAVAILABLE, 0, false, 0))
    }
}

/** The ids the Sources view uses, and the `src` values each one wrote into the record. */
object SourceIds {
    const val HEALTH = "health"
    const val USAGE = "usage"
    const val EEG = "eeg"
    fun feed(pkg: String) = "feed:$pkg"

    fun srcs(id: String): List<String> = when {
        id == HEALTH -> listOf(HealthConnectSource.SRC)
        id == USAGE -> listOf(UsageSource.SRC, UsageSource.SRC_DAILY)
        id == EEG -> listOf(EegSource.SRC)
        id.startsWith("feed:") -> listOf(FeedSource.srcFor(id.removePrefix("feed:")))
        else -> emptyList()
    }

    fun idOf(src: String): String? = when {
        src == HealthConnectSource.SRC -> HEALTH
        src == UsageSource.SRC || src == UsageSource.SRC_DAILY -> USAGE
        src == EegSource.SRC -> EEG
        src.startsWith("app:") -> feed(src.removePrefix("app:"))
        else -> null
    }
}

/**
 * The one place the record is read, written and analysed. Sync appends what the sources have that the
 * record does not; analysis runs the open engine over everything and writes a new Baseline file when the
 * last one is a week old or the selection changed.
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

    /** Pulls new readings from every allowed source, then re-analyses. Safe to call often. */
    suspend fun sync(): Unit = lock.withLock {
        withContext(Dispatchers.IO) {
            if (sampleMode) { analyse(); return@withContext } // sample mode reads nothing from the phone
            _state.value = _state.value.copy(syncing = true)
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val off = off()

            if (SourceIds.HEALTH !in off) runCatching {
                // Watches and apps often write Health Connect late (a night's sleep after the morning
                // sync), so the last week is read again every time; the same reading keeps one copy.
                // When the person allows something new, the whole last month is read for it.
                val grants = health.granted().filter { it in HealthConnectSource.PERMISSIONS }.sorted().joinToString(",")
                if (grants.isNotEmpty()) {
                    val last = prefs.getLong(K_HC, 0L)
                    val since = if (last == 0L || grants != prefs.getString(K_HC_GRANTS, "")) now.minus(Duration.ofDays(30))
                    else Instant.ofEpochMilli(last).minus(Duration.ofDays(HC_REREAD_DAYS))
                    store(health.read(since, now))
                    prefs.edit().putLong(K_HC, now.toEpochMilli()).putString(K_HC_GRANTS, grants).apply()
                }
            }.onFailure { Log.w(TAG, "Health Connect read skipped: ${it.message}") }

            if (SourceIds.USAGE !in off) runCatching {
                if (usage.allowed()) {
                    // Only complete clock hours, so an hour is written once and whole.
                    val hourNow = now.atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant()
                    val first = prefs.getLong(K_USAGE, 0L) == 0L
                    val since = if (first) hourNow.minus(Duration.ofDays(6)) else Instant.ofEpochMilli(prefs.getLong(K_USAGE, 0L))
                    if (first) {
                        val dayStart = since.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
                        val older = usage.readDailyBefore(dayStart.minus(Duration.ofDays(30)), dayStart)
                        store(older.observations, older.labels)
                    }
                    val recent = usage.read(since, hourNow)
                    store(recent.observations, recent.labels)
                    prefs.edit().putLong(K_USAGE, hourNow.toEpochMilli()).apply()
                }
            }.onFailure { Log.w(TAG, "Usage read skipped: ${it.message}") }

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
                    val since = (dao.latestAt(FeedSource.srcFor(pkg)) ?: 0L).let { if (it > 0) it - FEED_OVERLAP_MS else 0L }
                    val read = feeds.read(st.producer, pkg, since)
                    read.kinds.forEach(Signals::declare)
                    val withdrawn = read.observations.map { it.id }.chunked(500).flatMap { dao.retractedAmong(it) }.toSet()
                    val fresh = read.observations.filter { it.id !in withdrawn }
                    fresh.chunked(500).forEach { chunk -> dao.upsertAll(chunk.map(ObservationRow::of)) }
                    if (read.labels.isNotEmpty()) dao.upsertLabels(read.labels.map { LabelRow(it.key, it.value) })
                }.onFailure { Log.w(TAG, "${st.producer.name} feed skipped: ${it.message}") }
            }

            prefs.edit().putLong(K_SYNC, now.toEpochMilli()).apply()
            analyse()
        }
    }

    /** Re-reads the record and recomputes everything the views show. */
    suspend fun analyse() = withContext(Dispatchers.Default) {
        val observations = dao.all().map { it.toObservation() }
        val labels = dao.labels().associate { it.key to it.label }
        val active = observations.activeOnly()
        val available = Series.keys(active).toList()
        val selected = selectedKeys(available)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val history = dao.baselines().mapNotNull { runCatching { BaselineFile.parse(it.json) }.getOrNull() }
        val previous = history.firstOrNull()

        val snapshot = if (selected.isEmpty()) null else engine.analyse(active, selected, today, zone, Instant.now(), previous)
        var allBaselines = history
        if (snapshot != null && snapshot.baseline.signals.isNotEmpty() && engine.needsNewBaseline(previous, snapshot.baseline.signals.map { it.key }, today)) {
            val file = snapshot.baseline
            dao.insertBaseline(BaselineRow(file.id, file.window.until, System.currentTimeMillis(), file.toJson()))
            allBaselines = listOf(file) + history
        }

        _state.value = RhythmState(
            snapshot = snapshot,
            observations = active,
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
            eegMinutes = (counts[SourceIds.EEG] ?: 0) / 2,
            feeds = runCatching { feeds.statuses() }.getOrDefault(emptyList()),
            counts = counts,
            off = off(),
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
    suspend fun export(out: OutputStream) = withContext(Dispatchers.IO) {
        check(!sampleMode) { "Sample data is never exported" }
        val s = _state.value
        val all = dao.all().map { it.toObservation() } // retracted rows too: the export is the full record
        ZipSink(out).use { sink ->
            RepoExport(VERSION, ZoneId.systemDefault()).export(
                sink, all, s.baselineHistory, s.snapshot?.changes.orEmpty(), s.snapshot?.graph,
            )
        }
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
            val sample = SampleRecord.generate(days, LocalDate.now(zone), zone, density = density)
            store(sample.observations, sample.labels)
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
            analyse()
        }
    }

    private suspend fun store(observations: List<Observation>, labels: Map<String, String> = emptyMap()) {
        if (observations.isNotEmpty()) observations.chunked(500).forEach { dao.insertAll(it.map(ObservationRow::of)) }
        if (labels.isNotEmpty()) dao.upsertLabels(labels.map { LabelRow(it.key, it.value) })
    }

    companion object {
        const val VERSION = "0.2.0-beta"
        private const val TAG = "Rhythm"
        private const val K_HC = "hc.last"
        private const val K_HC_GRANTS = "hc.grants"
        private const val HC_REREAD_DAYS = 7L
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
