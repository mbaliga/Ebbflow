package ai.ebbflow.baseline.app.data

import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.RecordStore
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceRef
import kotlinx.serialization.json.Json
import java.util.Optional
import java.util.concurrent.CompletableFuture

/** The shared engine's record, kept in Room. What each call means is written at [RecordStore]; the core's `StoreContract` checks it. */
class RoomRecordStore(private val db: AppDatabase) : RecordStore {
    private val dao = db.rhythmDao()

    override fun <T> together(work: () -> T): T = db.runInTransaction<T> { work() }

    override fun insert(rows: List<Observation>) = each(rows) { dao.insertAll(it.map(ObservationRow::of)) }
    override fun replace(rows: List<Observation>) = each(rows) { dao.upsertAll(it.map(ObservationRow::of)) }
    override fun withdraw(ids: List<String>, atMs: Long, by: String) = each(ids) { dao.retract(it, atMs, by) }
    override fun withdrawSource(src: String, atMs: Long): Int = dao.retractSource(src, atMs)

    override fun resumeSource(src: String): Int = dao.resumeSource(src)
    override fun daysOf(keys: Collection<String>) = if (keys.isEmpty()) emptyMap() else dao.daysOf(keys.toList()).associate { it.src to it.n.toInt() }
    override fun drop(keys: Collection<String>): Int {
        thinBaselines(keys)
        return keys.chunked(SOME).sumOf(dao::drop)
    }

    override fun between(from: Long, until: Long) = dao.between(from, until).map { it.toObservation() }
    override fun ofSource(src: String, from: Long, until: Long) = dao.ofSource(src, from, until).map { it.toObservation() }
    override fun withdrawnAmong(ids: List<String>) = ids.chunked(SOME).flatMap(dao::retractedAmong)
    override fun body(from: Long, until: Long) = dao.body(from, until).map { it.toObservation() }
    override fun bodySeen(from: Long, until: Long) = dao.bodySeen(from, until).map { r ->
        RecordStore.Seen(r.key, SourceRef(r.app ?: r.device ?: r.src, r.device.takeIf { r.app != null }, r.deviceKind?.let(DeviceKind::valueOf) ?: DeviceKind.UNKNOWN), r.day)
    }.distinct()
    /** The three slow reads side by side. Room keeps several readers open, so none waits for another. */
    override fun opening(): RecordStore.Opening {
        val days = CompletableFuture.supplyAsync(::plainDays); val sources = CompletableFuture.supplyAsync(::plainSources)
        return RecordStore.Opening(settled(), days.get(), sources.get())
    }
    override fun bodyDays() = dao.bodyDays()
    override fun plainDays(): List<RecordStore.DayTotal> {
        val totals = dao.plainDays()
        val last = totals.mapTo(HashSet()) { it.key }.filter { Signals.kindOf(it).rollup == DailyRollup.LAST }.chunked(SOME).flatMap(dao::plainLast).associateBy({ it.key to it.day }, { it.value })
        return totals.map { RecordStore.DayTotal(it.key, it.day, it.total, it.mean, last[it.key to it.day] ?: it.mean, it.unit) }
    }
    override fun plainSources() = dao.plainSources().map { RecordStore.KeySource(it.key, it.src, it.days) }
    override fun plainReadings(keys: Collection<String>, from: Long, until: Long) = keys.chunked(SOME).flatMap { dao.plainReadings(it, from, until) }.map { it.toObservation() }
    override fun span(): LongRange? { val a = dao.firstDay() ?: return null; return a..(dao.lastDay() ?: a) }
    override fun counts() = dao.counts().associate { it.src to it.n }
    override fun latestAt(src: String) = dao.latestAt(src)

    /** Years of days, each a small JSON text: read on every core the phone has. */
    override fun settled(): List<Resolved> = dao.resolved().parallelStream()
        .map { r -> Optional.ofNullable(runCatching { JSON.decodeFromString(Resolved.serializer(), r.json) }.getOrNull()) }
        .toArray().mapNotNull { (it as Optional<*>).orElse(null) as Resolved? }
    override fun settle(days: Collection<Long>, rows: List<Resolved>) = db.runInTransaction {
        each(days.toList()) { dao.clearResolved(it) }
        each(rows) { some -> dao.putResolved(some.map { ResolvedRow(it.key, it.day.toEpochDays().toLong(), it.value, JSON.encodeToString(Resolved.serializer(), it)) }) }
    }

    override fun cover(src: String, days: Collection<Long>) = each(days.toList()) { some -> dao.cover(some.map { CoverageRow(src, it) }) }
    override fun coverage(): Map<String, Collection<Long>> = dao.coverage().groupBy({ it.src }, { it.day })

    override fun keepBaseline(file: BaselineFile) {
        val made = runCatching { java.time.OffsetDateTime.parse(file.at).toInstant().toEpochMilli() }.getOrDefault(0L)
        dao.insertBaseline(BaselineRow(file.id, file.window.until, made, file.toJson()))
    }
    override fun thinBaselines(keys: Collection<String>) = dao.baselines().forEach { row -> runCatching { BaselineFile.parse(row.json) }.getOrNull()?.let { f -> val less = f.without(keys); if (less !== f) dao.putBaseline(row.copy(json = less.toJson())) } }
    override fun baselines() = dao.baselines().mapNotNull { runCatching { BaselineFile.parse(it.json) }.getOrNull() }

    override fun putLabels(labels: Map<String, String>) = dao.upsertLabels(labels.map { LabelRow(it.key, it.value) })
    override fun labels() = dao.labels().associate { it.key to it.label }

    override fun text(name: String) = dao.text(name)
    override fun putText(name: String, text: String?) = if (text == null) dao.dropText(name) else dao.putText(TextRow(name, text))

    override fun clear() = db.clearAllTables()

    /** SQLite takes a limited number of values in one statement. */
    private fun <T> each(all: List<T>, work: (List<T>) -> Unit) = all.chunked(SOME).forEach(work)

    private companion object {
        const val SOME = 500
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}
