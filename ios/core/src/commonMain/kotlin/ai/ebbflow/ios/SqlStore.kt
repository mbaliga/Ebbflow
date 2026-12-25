package ai.ebbflow.ios

import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Nights
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Reconcile
import ai.ebbflow.rhythm.RecordStore
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.SourceGraph
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.toEpochDay
import kotlinx.serialization.json.Json

/** SQLite with nothing around it. Values are String, Long, Double or null. */
interface Sql {
    fun run(sql: String, rows: List<List<Any?>> = listOf(emptyList()))
    fun <T> all(sql: String, args: List<Any?> = emptyList(), each: (Row) -> T): List<T>
    /** Rows the last [run] changed. */
    fun changed(): Int
    /** Lets go of the file. Whatever is asked after this fails. */
    fun close() {}

    interface Row { fun text(i: Int): String?; fun long(i: Int): Long?; fun real(i: Int): Double? }
}

/** The record in one SQLite file. The same SQL runs in the tests on any machine and on the iPhone. */
class SqlStore(private val db: Sql) : RecordStore {
    init {
        db.run("PRAGMA foreign_keys=OFF")
        db.run(
            "CREATE TABLE IF NOT EXISTS observations(id TEXT PRIMARY KEY NOT NULL, key TEXT NOT NULL, at INTEGER NOT NULL, until INTEGER, value REAL NOT NULL, unit TEXT NOT NULL, res TEXT NOT NULL, " +
                "src TEXT NOT NULL, device TEXT, privacy TEXT NOT NULL, algo TEXT, zone TEXT NOT NULL, retracted INTEGER, supersedes TEXT, retracted_by TEXT, app TEXT, kind TEXT, edge INTEGER, " +
                "day INTEGER NOT NULL, body INTEGER NOT NULL) WITHOUT ROWID",
        )
        db.run("CREATE INDEX IF NOT EXISTS by_day ON observations(day)")
        db.run("CREATE INDEX IF NOT EXISTS by_key ON observations(body, key, day)")
        db.run("CREATE INDEX IF NOT EXISTS by_src ON observations(src, day)")
        db.run("CREATE INDEX IF NOT EXISTS by_newer ON observations(supersedes) WHERE supersedes IS NOT NULL")
        db.run("CREATE TABLE IF NOT EXISTS settled(key TEXT NOT NULL, day INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(day, key)) WITHOUT ROWID")
        db.run("CREATE TABLE IF NOT EXISTS coverage(src TEXT NOT NULL, day INTEGER NOT NULL, PRIMARY KEY(src, day)) WITHOUT ROWID")
        db.run("CREATE TABLE IF NOT EXISTS baselines(id TEXT PRIMARY KEY NOT NULL, until TEXT NOT NULL, n INTEGER NOT NULL, json TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS labels(key TEXT PRIMARY KEY NOT NULL, label TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS texts(name TEXT PRIMARY KEY NOT NULL, text TEXT NOT NULL)")
    }

    private var depth = 0
    private var closed = false
    fun close() { closed = true; db.close() }
    /** What was deleted can still lie in pages of the file that nothing uses, and in its log. This writes the file anew without them. */
    fun wipe() { db.run("VACUUM"); check(db.all("PRAGMA wal_checkpoint(TRUNCATE)") { it.long(0) }.firstOrNull() == 0L) { "the file is in use" } }

    override fun <T> together(work: () -> T): T {
        if (depth > 0) return work()
        db.run("BEGIN IMMEDIATE"); depth++
        try { val r = work(); db.run("COMMIT"); return r } catch (e: Throwable) { runCatching { db.run("ROLLBACK") }; throw e } finally { depth-- }
    }

    private fun put(verb: String, rows: List<Observation>) {
        if (rows.isEmpty()) return
        together {
            db.run("$verb INTO observations($COLUMNS, day, body) VALUES (${List(20) { "?" }.joinToString()})", rows.map { o ->
                listOf(o.id, o.key, o.atMs, o.untilMs, o.value, o.unit, o.res.name, o.src, o.device, o.privacy.name, o.algo, o.zone, o.retractedAtMs, o.supersedes, o.retractedBy, o.app, o.deviceKind?.name, o.edgeMs,
                    Series.localDate(o).toEpochDay(), if (Resolver.isBody(o.key)) 1L else 0L)
            })
        }
    }

    override fun insert(rows: List<Observation>) = put("INSERT OR IGNORE", rows)
    override fun replace(rows: List<Observation>) = put("INSERT OR REPLACE", rows)
    override fun withdraw(ids: List<String>, atMs: Long, by: String) {
        if (ids.isNotEmpty()) together { db.run("UPDATE observations SET retracted = ?, retracted_by = ? WHERE id = ?", ids.map { listOf(atMs, by, it) }) }
    }
    override fun withdrawSource(src: String, atMs: Long): Int {
        db.run("UPDATE observations SET retracted = ?, retracted_by = ? WHERE src = ? AND retracted IS NULL", listOf(listOf(atMs, Reconcile.BY_PERSON, src)))
        return db.changed()
    }

    override fun resumeSource(src: String): Int {
        db.run("UPDATE observations SET retracted = NULL, retracted_by = NULL WHERE src = ? AND retracted_by = ?", listOf(listOf(src, Reconcile.BY_PERSON)))
        return db.changed()
    }
    override fun daysOf(keys: Collection<String>) = keys.distinct().chunked(500).flatMap { some ->
        db.all("SELECT key, COUNT(DISTINCT day) FROM observations WHERE key IN (${marks(some.size)}) GROUP BY key", some) { it.text(0)!! to it.long(1)!!.toInt() }
    }.toMap()
    override fun thinBaselines(keys: Collection<String>) = together {
        db.all("SELECT id, json FROM baselines") { it.text(0)!! to it.text(1)!! }.forEach { (id, json) ->
            val was = runCatching { BaselineFile.parse(json) }.getOrNull() ?: return@forEach; val less = was.without(keys)
            if (less !== was) db.run("UPDATE baselines SET json = ? WHERE id = ?", listOf(listOf(less.toJson(), id)))
        }
    }
    private fun nodes(where: String, args: List<Any?>) = db.all("SELECT DISTINCT app, device, kind FROM observations$where", args) { r ->
        r.text(0)?.let { app -> listOf(SourceGraph.appNode(app), SourceRef(app, r.text(1), r.text(2)?.let { k -> DeviceKind.entries.firstOrNull { it.name == k } } ?: DeviceKind.UNKNOWN).deviceId) }.orEmpty()
    }.flatten()
    override fun drop(keys: Collection<String>): Int = together {
        thinBaselines(keys); val some = keys.distinct().chunked(500)
        // The names of apps and devices that told of nothing else go too: a name can say as much as a reading.
        val told = some.flatMap { nodes(" WHERE key IN (${marks(it.size)})", it) }.toSet()
        some.sumOf { k -> db.run("DELETE FROM observations WHERE key IN (${marks(k.size)})", listOf(k)); db.changed() }
            .also { val left = if (told.isEmpty()) emptySet() else nodes("", emptyList()).toSet(); (told - left).forEach { db.run("DELETE FROM labels WHERE key = ?", listOf(listOf(it))) } }
    }

    private fun rows(where: String, args: List<Any?>) = db.all("SELECT $COLUMNS FROM observations WHERE $where ORDER BY at", args, ::observation)

    override fun between(from: Long, until: Long) = rows("day BETWEEN ? AND ?", listOf(from, until))
    override fun ofSource(src: String, from: Long, until: Long) = rows("src = ? AND day BETWEEN ? AND ?", listOf(src, from, until))
    override fun withdrawnAmong(ids: List<String>) = ids.chunked(500).flatMap { some -> db.all("SELECT id FROM observations WHERE retracted IS NOT NULL AND id IN (${marks(some.size)})", some) { it.text(0)!! } }
    override fun body(from: Long, until: Long) = rows("body = 1 AND $ACTIVE AND day BETWEEN ? AND ?", listOf(from, until))
    override fun bodySeen(from: Long, until: Long) = db.all("SELECT DISTINCT key, src, app, device, kind, day FROM observations WHERE body = 1 AND $ACTIVE AND day BETWEEN ? AND ?", listOf(from, until)) { r ->
        // The same reading of the three columns as SourceRef.of.
        val app = r.text(2); val device = r.text(3)
        RecordStore.Seen(r.text(0)!!, SourceRef(app ?: device ?: r.text(1)!!, device.takeIf { app != null }, r.text(4)?.let(DeviceKind::valueOf) ?: DeviceKind.UNKNOWN), r.long(5)!!)
    }
    override fun bodyDays() = db.all("SELECT DISTINCT day FROM observations WHERE body = 1 AND $ACTIVE ORDER BY day") { it.long(0)!! }

    // With MAX in the list, SQLite takes the bare columns from the row that holds it: the last reading of the day.
    override fun plainDays() = db.all("SELECT key, day, SUM(value), AVG(value), value, unit, MAX(at) FROM observations WHERE $PLAIN GROUP BY key, day") { r ->
        RecordStore.DayTotal(r.text(0)!!, r.long(1)!!, r.real(2)!!, r.real(3)!!, r.real(4)!!, r.text(5)!!)
    }
    override fun plainSources() = db.all("SELECT key, src, COUNT(DISTINCT day) FROM observations WHERE $PLAIN GROUP BY key, src") { RecordStore.KeySource(it.text(0)!!, it.text(1)!!, it.long(2)!!.toInt()) }
    override fun plainReadings(keys: Collection<String>, from: Long, until: Long) =
        keys.distinct().chunked(500).flatMap { some -> rows("$PLAIN AND key IN (${marks(some.size)}) AND day BETWEEN ? AND ?", some + listOf(from, until)) }
    override fun span(): LongRange? = db.all("SELECT MIN(day), MAX(day) FROM observations") { r -> r.long(0)?.let { it..r.long(1)!! } }.first()
    override fun counts() = db.all("SELECT src, COUNT(*) FROM observations WHERE retracted IS NULL GROUP BY src") { it.text(0)!! to it.long(1)!! }.toMap()
    override fun latestAt(src: String) = db.all("SELECT MAX(at) FROM observations WHERE src = ?", listOf(src)) { it.long(0) }.first()

    override fun settled() = db.all("SELECT json FROM settled") { it.text(0)!! }.mapNotNull { runCatching { JSON.decodeFromString(Resolved.serializer(), it) }.getOrNull() }
    override fun settle(days: Collection<Long>, rows: List<Resolved>) = together {
        if (days.isNotEmpty()) db.run("DELETE FROM settled WHERE day = ?", days.map { listOf(it) })
        if (rows.isNotEmpty()) db.run("INSERT OR REPLACE INTO settled(key, day, json) VALUES (?, ?, ?)", rows.map { listOf(it.key, it.day.toEpochDay(), JSON.encodeToString(Resolved.serializer(), it)) })
    }

    override fun cover(src: String, days: Collection<Long>) { if (days.isNotEmpty()) together { db.run("INSERT OR IGNORE INTO coverage(src, day) VALUES (?, ?)", days.map { listOf(src, it) }) } }
    override fun coverage(): Map<String, Collection<Long>> = db.all("SELECT src, day FROM coverage") { it.text(0)!! to it.long(1)!! }.groupBy({ it.first }, { it.second })

    override fun keepBaseline(file: BaselineFile) = db.run("INSERT OR IGNORE INTO baselines(id, until, n, json) VALUES (?, ?, (SELECT COALESCE(MAX(n), 0) + 1 FROM baselines), ?)", listOf(listOf(file.id, file.window.until, file.toJson())))
    override fun baselines() = db.all("SELECT json FROM baselines ORDER BY until DESC, n DESC") { it.text(0)!! }.mapNotNull { runCatching { BaselineFile.parse(it) }.getOrNull() }

    override fun putLabels(labels: Map<String, String>) { if (labels.isNotEmpty()) db.run("INSERT OR REPLACE INTO labels(key, label) VALUES (?, ?)", labels.map { listOf(it.key, it.value) }) }
    override fun labels() = db.all("SELECT key, label FROM labels") { it.text(0)!! to it.text(1)!! }.toMap()
    override fun text(name: String) = if (closed) null else db.all("SELECT text FROM texts WHERE name = ?", listOf(name)) { it.text(0) }.firstOrNull()
    override fun putText(name: String, text: String?) = if (text == null) db.run("DELETE FROM texts WHERE name = ?", listOf(listOf(name))) else db.run("INSERT OR REPLACE INTO texts(name, text) VALUES (?, ?)", listOf(listOf(name, text)))
    override fun clear() = together { listOf("observations", "settled", "coverage", "baselines", "labels", "texts").forEach { db.run("DELETE FROM $it") } }

    private fun observation(r: Sql.Row) = Observation(
        id = r.text(0)!!, key = r.text(1)!!, atMs = r.long(2)!!, untilMs = r.long(3), value = r.real(4)!!, unit = r.text(5)!!, res = Resolution.valueOf(r.text(6)!!), src = r.text(7)!!, device = r.text(8),
        privacy = PrivacyClass.valueOf(r.text(9)!!), algo = r.text(10), zone = r.text(11)!!, retractedAtMs = r.long(12), supersedes = r.text(13), retractedBy = r.text(14), app = r.text(15),
        deviceKind = r.text(16)?.let(DeviceKind::valueOf), edgeMs = r.long(17),
    )

    private companion object {
        const val COLUMNS = "id, key, at, until, value, unit, res, src, device, privacy, algo, zone, retracted, supersedes, retracted_by, app, kind, edge"
        /** A reading that a newer one takes the place of does not count, nor does one that was withdrawn. */
        const val ACTIVE = "retracted IS NULL AND id NOT IN (SELECT supersedes FROM observations WHERE supersedes IS NOT NULL)"
        const val PLAIN = "body = 0 AND res != 'PERIOD' AND $ACTIVE"
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun marks(n: Int) = List(n) { "?" }.joinToString()
    }
}
