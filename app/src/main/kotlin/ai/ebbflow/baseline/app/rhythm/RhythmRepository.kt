package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.data.BaselineRow
import ai.ebbflow.baseline.app.data.LabelRow
import ai.ebbflow.baseline.app.data.ObservationRow
import ai.ebbflow.baseline.app.ingest.EegSource
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.ingest.UsageSource
import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.RepoExport
import ai.ebbflow.rhythm.RhythmEngine
import ai.ebbflow.rhythm.RhythmSnapshot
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
) {
    fun labelOf(key: String): String = labels[key] ?: Signals.kindOf(key).label

    data class Sources(
        val healthConnect: HealthConnectSource.Status,
        val healthGranted: Int,
        val usageAllowed: Boolean,
        val eegMinutes: Long,
    )

    companion object {
        val EMPTY = RhythmState(null, emptyList(), emptyMap(), emptyList(), emptySet(), emptyList(), null, false,
            Sources(HealthConnectSource.Status.UNAVAILABLE, 0, false, 0))
    }
}

/**
 * The one place the record is read, written and analysed. Sync appends what the sources have that the
 * record does not; analysis runs the open engine over everything and writes a new Baseline file when the
 * last one is a week old or the selection changed.
 */
class RhythmRepository private constructor(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val dao = db.rhythmDao()
    private val prefs = context.getSharedPreferences("rhythm", Context.MODE_PRIVATE)
    private val health = HealthConnectSource(context)
    private val usage = UsageSource(context)
    private val eeg = EegSource(db.signalQualitySampleDao())
    private val engine = RhythmEngine(appVersion = VERSION)
    private val lock = Mutex()

    private val _state = MutableStateFlow(RhythmState.EMPTY)
    val state: StateFlow<RhythmState> = _state

    val healthSource get() = health
    val usageSource get() = usage

    /** Pulls new readings from every allowed source, then re-analyses. Safe to call often. */
    suspend fun sync(): Unit = lock.withLock {
        withContext(Dispatchers.IO) {
            _state.value = _state.value.copy(syncing = true)
            val now = Instant.now()
            val zone = ZoneId.systemDefault()

            runCatching {
                val since = prefs.getLong(K_HC, 0L).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).minus(Duration.ofDays(1)) }
                    ?: now.minus(Duration.ofDays(30))
                store(health.read(since, now))
                prefs.edit().putLong(K_HC, now.toEpochMilli()).apply()
            }.onFailure { Log.w(TAG, "Health Connect read skipped: ${it.message}") }

            runCatching {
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

            runCatching {
                val minuteNow = now.toEpochMilli() / EegSource.MINUTE_MS * EegSource.MINUTE_MS
                store(eeg.read(prefs.getLong(K_EEG, 0L), minuteNow))
                prefs.edit().putLong(K_EEG, minuteNow).apply()
            }.onFailure { Log.w(TAG, "EEG read skipped: ${it.message}") }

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
        )
    }

    suspend fun refreshSources() {
        _state.value = _state.value.copy(sources = sources())
    }

    private suspend fun sources() = RhythmState.Sources(
        healthConnect = health.status(),
        healthGranted = runCatching { health.granted().count { it in HealthConnectSource.PERMISSIONS } }.getOrDefault(0),
        usageAllowed = usage.allowed(),
        eegMinutes = dao.countBySource(EegSource.SRC) / 2,
    )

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

    /** Writes the whole record as a personal-data-repo zip to a place the person picked. */
    suspend fun export(out: OutputStream) = withContext(Dispatchers.IO) {
        val s = _state.value
        val all = dao.all().map { it.toObservation() } // retracted rows too: the export is the full record
        ZipSink(out).use { sink ->
            RepoExport(VERSION, ZoneId.systemDefault()).export(
                sink, all, s.baselineHistory, s.snapshot?.changes.orEmpty(), s.snapshot?.graph,
            )
        }
    }

    /** Withdraws everything one source wrote (rows are retracted, not deleted, so history stays honest). */
    suspend fun retract(src: String) {
        dao.retractSource(src, System.currentTimeMillis())
        analyse()
    }

    private suspend fun store(observations: List<Observation>, labels: Map<String, String> = emptyMap()) {
        if (observations.isNotEmpty()) observations.chunked(500).forEach { dao.insertAll(it.map(ObservationRow::of)) }
        if (labels.isNotEmpty()) dao.upsertLabels(labels.map { LabelRow(it.key, it.value) })
    }

    companion object {
        const val VERSION = "0.2.0-beta"
        private const val TAG = "Rhythm"
        private const val K_HC = "hc.last"
        private const val K_USAGE = "usage.lastHour"
        private const val K_EEG = "eeg.last"
        private const val K_SYNC = "sync.last"
        private const val K_SELECTED = "selected"

        @Volatile private var instance: RhythmRepository? = null

        fun get(context: Context): RhythmRepository = instance ?: synchronized(this) {
            instance ?: RhythmRepository(context.applicationContext).also { instance = it }
        }
    }
}
