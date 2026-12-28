package ai.ebbflow.touch

import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Reconcile
import ai.ebbflow.rhythm.RecordStore
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolved
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.toEpochDay
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import kotlinx.serialization.json.Json

/** The record in one SQLite file. What each call means is in [RecordStore]; `StoreContract` checks this one. */
class SqliteStore(file: File) : RecordStore, AutoCloseable {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite:$file")
    private var depth = 0

    init { try { open() } catch (e: Throwable) { runCatching { db.close() }; throw e } }

    private fun open() {
        run("PRAGMA journal_mode = WAL"); run("PRAGMA synchronous = NORMAL"); run("PRAGMA busy_timeout = 5000"); run("PRAGMA secure_delete = ON")
        val version = one("PRAGMA user_version") { getInt(1) } ?: 0
        if (version > VERSION) { db.close(); throw NewerRecord() }
        together {
            SCHEMA.forEach(::run)
            run("PRAGMA user_version = $VERSION")
            // The engine decides which signals several devices record. A new engine may decide otherwise.
            val wrong = all("SELECT DISTINCT key, body FROM obs") { getString(1) to (getInt(2) == 1) }.filter { (k, b) -> Resolver.isBody(k) != b }
            change("UPDATE obs SET body = ? WHERE key = ?", wrong) { (k, b) -> setInt(1, if (b) 0 else 1); setString(2, k) }
        }
    }

    override fun <T> together(work: () -> T): T {
        if (depth > 0) return work()
        db.autoCommit = false; depth++
        try { return work().also { db.commit() } } catch (e: Throwable) {
            // On a full phone SQLite has already gone back by itself. What went wrong first is what counts.
            runCatching { db.rollback() }; throw e
        } finally { depth--; try { db.autoCommit = true } catch (_: java.sql.SQLException) {} }
    }

    override fun insert(rows: List<Observation>) = write("INSERT OR IGNORE", rows)
    override fun replace(rows: List<Observation>) = write("INSERT OR REPLACE", rows)

    private fun write(how: String, rows: List<Observation>) = change("$how INTO obs ($COLUMNS, day, body) VALUES (${List(19) { "?" }.joinToString(",")})", rows) { o ->
        setString(1, o.id); setString(2, o.key); setLong(3, o.atMs); long(4, o.untilMs); setDouble(5, o.value); setString(6, o.unit)
        setString(7, o.res.name); setString(8, o.src); setString(9, o.device); setString(10, o.privacy.name); setString(11, o.algo); setString(12, o.zone)
        long(13, o.retractedAtMs); setString(14, o.supersedes); setString(15, o.retractedBy); setString(16, o.app); setString(17, listOfNotNull(o.deviceKind?.name, o.edgeMs?.toString()?.let { "~$it" }).joinToString("").ifEmpty { null })
        setLong(18, Series.localDate(o).toEpochDay()); setInt(19, if (Resolver.isBody(o.key)) 1 else 0)
    }

    override fun withdraw(ids: List<String>, atMs: Long, by: String) =
        change("UPDATE obs SET retracted = ?, retracted_by = ? WHERE id = ?", ids) { setLong(1, atMs); setString(2, by); setString(3, it) }

    override fun withdrawSource(src: String, atMs: Long): Int = db.prepareStatement("UPDATE obs SET retracted = ?, retracted_by = ? WHERE src = ? AND retracted IS NULL").use {
        it.setLong(1, atMs); it.setString(2, Reconcile.BY_PERSON); it.setString(3, src); it.executeUpdate()
    }

    override fun resumeSource(src: String): Int = db.prepareStatement("UPDATE obs SET retracted = NULL, retracted_by = NULL WHERE src = ? AND retracted_by = '${Reconcile.BY_PERSON}'").use { it.setString(1, src); it.executeUpdate() }
    override fun daysOf(keys: Collection<String>): Map<String, Int> = if (keys.isEmpty()) emptyMap() else
        all("SELECT key, COUNT(DISTINCT day) FROM obs WHERE key IN (${marks(keys.size)}) GROUP BY key", *keys.toTypedArray()) { getString(1) to getInt(2) }.toMap()
    override fun dropBaselines(ids: Collection<String>) = change("DELETE FROM baselines WHERE id = ?", ids) { setString(1, it) }
    override fun thinBaselines(keys: Collection<String>) = together { super.thinBaselines(keys) }
    override fun drop(keys: Collection<String>): Int = together {
        without { it in keys }
        keys.sumOf { key -> db.prepareStatement("DELETE FROM obs WHERE key = ?").use { it.setString(1, key); it.executeUpdate() } }
    }

    override fun between(from: Long, until: Long) = rows("day BETWEEN ? AND ? ORDER BY at", from, until)
    override fun ofSource(src: String, from: Long, until: Long) = rows("src = ? AND day BETWEEN ? AND ?", src, from, until)
    override fun withdrawnAmong(ids: List<String>) = ids.chunked(500).flatMap { some -> all("SELECT id FROM obs WHERE retracted IS NOT NULL AND id IN (${marks(some.size)})", *some.toTypedArray()) { getString(1) } }

    override fun body(from: Long, until: Long) = rows("body = 1 AND day BETWEEN ? AND ? AND $LIVE ORDER BY at", from, until)
    override fun bodySeen(from: Long, until: Long): List<RecordStore.Seen> =
        all("SELECT DISTINCT key, src, app, device, kind, day FROM obs WHERE body = 1 AND day BETWEEN ? AND ? AND $LIVE", from, until) {
            val app = getString(3); val device = getString(4)
            RecordStore.Seen(getString(1), SourceRef(app ?: device ?: getString(2), device.takeIf { app != null }, kindOf(getString(5)) ?: DeviceKind.UNKNOWN), getLong(6))
        }.distinct()
    override fun bodyDays(): List<Long> = all("SELECT DISTINCT day FROM obs WHERE body = 1 AND $LIVE ORDER BY day") { getLong(1) }

    // SQLite gives the plain columns of a query with one MAX from the row that holds it, so `value` is the last reading.
    override fun plainDays() = all("SELECT key, day, SUM(value), AVG(value), value, unit, MAX(at) FROM obs WHERE $PLAIN GROUP BY key, day") {
        RecordStore.DayTotal(getString(1), getLong(2), getDouble(3), getDouble(4), getDouble(5), getString(6))
    }
    override fun plainSources() = all("SELECT key, src, COUNT(DISTINCT day) FROM obs WHERE $PLAIN GROUP BY key, src") { RecordStore.KeySource(getString(1), getString(2), getInt(3)) }
    override fun plainReadings(keys: Collection<String>, from: Long, until: Long): List<Observation> =
        if (keys.isEmpty()) emptyList() else rows("key IN (${marks(keys.size)}) AND day BETWEEN ? AND ? AND $PLAIN ORDER BY at", *keys.toTypedArray(), from, until)

    override fun span(): LongRange? = one("SELECT MIN(day), MAX(day) FROM obs") { val a = getLong(1); if (wasNull()) null else a..getLong(2) }
    override fun counts() = all("SELECT src, COUNT(*) FROM obs WHERE retracted IS NULL GROUP BY src") { getString(1) to getLong(2) }.toMap()
    override fun latestAt(src: String): Long? = one("SELECT MAX(at) FROM obs WHERE src = ?", src) { val a = getLong(1); if (wasNull()) null else a }

    /** Set when the settled days could not be read: they are to be worked out again. */
    var lost = false
    /** Worked out from the readings, so when a line of it can't be read all of it is worked out again. */
    override fun settled() = try { all("SELECT told FROM settled ORDER BY day, key") { JSON.decodeFromString(Resolved.serializer(), getString(1)) } } catch (e: IllegalArgumentException) {
        together { run("DELETE FROM settled"); putText("settled.algo", null) }; lost = true; emptyList()
    }
    override fun settle(days: Collection<Long>, rows: List<Resolved>) = together {
        change("DELETE FROM settled WHERE day = ?", days) { setLong(1, it) }
        change("INSERT OR REPLACE INTO settled (key, day, told) VALUES (?, ?, ?)", rows) { setString(1, it.key); setLong(2, it.day.toEpochDay()); setString(3, JSON.encodeToString(Resolved.serializer(), it)) }
    }

    override fun cover(src: String, days: Collection<Long>) = change("INSERT OR IGNORE INTO coverage (src, day) VALUES (?, ?)", days) { setString(1, src); setLong(2, it) }
    override fun coverage(): Map<String, Collection<Long>> = all("SELECT src, day FROM coverage") { getString(1) to getLong(2) }.groupBy({ it.first }, { it.second })

    override fun keepBaseline(file: BaselineFile) = change("INSERT OR IGNORE INTO baselines (id, until, file) VALUES (?, ?, ?)", listOf(file)) { setString(1, it.id); setString(2, it.window.until); setString(3, it.toJson()) }
    override fun baselines() = all("SELECT file FROM baselines ORDER BY until DESC, rowid DESC") { runCatching { BaselineFile.parse(getString(1)) }.getOrNull() }.filterNotNull()

    override fun putLabels(labels: Map<String, String>) = change("INSERT OR REPLACE INTO labels (key, label) VALUES (?, ?)", labels.entries) { setString(1, it.key); setString(2, it.value) }
    override fun labels() = all("SELECT key, label FROM labels") { getString(1) to getString(2) }.toMap()

    override fun text(name: String): String? = one("SELECT text FROM texts WHERE name = ?", name) { getString(1) }
    override fun putText(name: String, text: String?) =
        if (text == null) change("DELETE FROM texts WHERE name = ?", listOf(name)) { setString(1, it) }
        else change("INSERT OR REPLACE INTO texts (name, text) VALUES (?, ?)", listOf(name)) { setString(1, it); setString(2, text) }

    /** The file is rewritten too, so nothing of the record is left in its free pages. */
    override fun clear() { together { TABLES.forEach { run("DELETE FROM $it") } }; scrub() }
    override fun close() = db.close()

    /**
     * After something was deleted for good. What is deleted is written over with zeros, but a page that was moved can leave an old copy
     * of a reading in the empty part of another. So the file is written anew, and the log beside it is emptied.
     */
    fun scrub() { try { run("VACUUM") } finally { run("PRAGMA wal_checkpoint(TRUNCATE)") } }

    /** Every device that recorded something, as its own name has it. */
    fun devices(): List<SourceRef> = refs("WHERE body = 1 AND $LIVE")
    private fun refs(where: String): List<SourceRef> = all("SELECT DISTINCT src, app, device, kind FROM obs $where") {
        val app = getString(2); val device = getString(3)
        SourceRef(app ?: device ?: getString(1), device.takeIf { app != null }, kindOf(getString(4)) ?: DeviceKind.UNKNOWN)
    }.distinct()

    /** Sources the person took out, and how many readings of each are still here. */
    fun takenOut() = all("SELECT src, COUNT(*) FROM obs WHERE retracted_by = '${Reconcile.BY_PERSON}' AND src <> 'me' GROUP BY src ORDER BY src") { getString(1) to getLong(2) }.toMap()
    /** Deletes what was taken out, for good, with what the source itself had taken back. Which devices are not in the record any more. */
    fun forget(src: String) = together {
        val was = refs("WHERE src = '${src.replace("'", "''")}'").map { it.deviceId }.toSet(); val told = all("SELECT DISTINCT key FROM obs WHERE src = ?", src) { getString(1) }.map { Resolver.groupKey(it) }.toSet()
        change("DELETE FROM obs WHERE src = ? AND retracted IS NOT NULL", listOf(src)) { setString(1, it) }
        change("DELETE FROM coverage WHERE src = ? AND NOT EXISTS (SELECT 1 FROM obs WHERE src = coverage.src)", listOf(src)) { setString(1, it) }
        // The normals kept so far may hold what it said about these signals.
        val left = refs("").map { it.deviceId }.toSet()
        without { Resolver.groupKey(it) in told }
        change("DELETE FROM labels WHERE key = ?", (was - left)) { setString(1, it) }
        was - left
    }
    /** The signals [src] told something about. */
    fun toldBy(src: String): Set<String> = all("SELECT DISTINCT key FROM obs WHERE src = ?", src) { getString(1) }.toSet()
    /** The names of [keys] that have no reading here any more go. Which ones. */
    fun unlabelKeys(keys: Set<String>): Set<String> = keys.filterTo(HashSet()) { held(it) == 0 }.also { gone -> change("DELETE FROM labels WHERE key = ?", gone) { setString(1, it) } }
    /** When [src] was last taken out, and puts back what was taken out then, and nothing from before. */
    fun outAt(src: String): Long? = one("SELECT MAX(retracted) FROM obs WHERE src = ? AND retracted_by = '${Reconcile.BY_PERSON}'", src) { getLong(1).takeIf { !wasNull() } }
    fun resumeFrom(src: String, at: Long) = change("UPDATE obs SET retracted = NULL, retracted_by = NULL WHERE src = ? AND retracted = ? AND retracted_by = '${Reconcile.BY_PERSON}'", listOf(src)) { setString(1, it); setLong(2, at) }
    override fun withdrawnSources() = takenOut().keys.toList()
    /** A file the person wrote themselves says what they mean. Another app's older one can end in the middle of a stretch: a count that is less than what is here already takes nothing back. */
    fun grown(rows: List<Observation>): List<Observation> { if (rows.first().src == "import:table") return rows; val last = latestAt(rows.first().src) ?: return rows; val until = rows.maxOf { it.atMs }; if (until >= last) return rows
        val end = rows.filter { it.untilMs != null && it.atMs >= until - 3_600_000 }; val here = end.chunked(500).flatMap { l -> all("SELECT id, value FROM obs WHERE id IN (${marks(l.size)})", *l.map { it.id }.toTypedArray()) { getString(1) to getDouble(2) } }.toMap()
        return rows.filter { r -> here[r.id].let { it == null || r.value >= it } } }
    /** The names of devices that have no reading here any more go. Which ones. */
    fun unlabel(): Set<String> { val here = refs("").map { it.deviceId }.toSet(); return labels().keys.filterTo(HashSet()) { it.startsWith("device:") && it !in here }.also { gone -> change("DELETE FROM labels WHERE key = ?", gone) { setString(1, it) } } }
    /** Which of [keys] have readings here: those that count, or any that a source brought, taken out or not. */
    fun told(keys: Collection<String>, byMe: Boolean): Set<String> = all("SELECT DISTINCT key FROM obs WHERE key IN (${marks(keys.size)}) AND " + if (byMe) "retracted IS NULL" else "src <> '${Mine.ME}' AND (retracted IS NULL OR retracted_by = '${Reconcile.BY_PERSON}')", *keys.toTypedArray()) { getString(1) }.toSet()
    /** What the person wrote down for [key] is [heir]'s from now on. Where [heir] has a day of its own, that stands. The ids are new, or the same reading typed or brought in again would take its place. */
    fun handOver(key: String, heir: String) = together { without { it == key }
        change("DELETE FROM obs WHERE key = ? AND src = '${Mine.ME}' AND (retracted IS NOT NULL OR day IN (SELECT day FROM obs WHERE key = ? AND src = '${Mine.ME}' AND retracted IS NULL))", listOf(key)) { setString(1, it); setString(2, heir) }
        change("UPDATE OR REPLACE obs SET key = ?, id = id || '+' WHERE key = ? AND src = '${Mine.ME}'", listOf(key)) { setString(1, heir); setString(2, it) } }
    /** What the person wrote down for a signal, for good. */
    fun dropMine(key: String) = together { without { it == key }; change("DELETE FROM obs WHERE key = ? AND src = '${Mine.ME}'", listOf(key)) { setString(1, it) } }
    private fun without(gone: (String) -> Boolean) = thinBaselines(baselines().flatMapTo(HashSet()) { b -> b.signals.map { it.key }.filter(gone) })
    /** Readings the person took out count again: these, and no others of their source. */
    fun resume(ids: Collection<String>) = change("UPDATE obs SET retracted = NULL, retracted_by = NULL WHERE id = ? AND retracted_by = '${Reconcile.BY_PERSON}'", ids) { setString(1, it) }

    /** How many readings of a signal are here, withdrawn ones too. */
    fun held(key: String): Int = one("SELECT COUNT(*) FROM obs WHERE key = ?", key) { getInt(1) } ?: 0

    // SQL, in small.

    private fun run(sql: String) { db.createStatement().use { it.execute(sql) } }
    private fun <T> all(sql: String, vararg args: Any, read: ResultSet.() -> T): List<T> = db.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, a -> s.setObject(i + 1, a) }
        s.executeQuery().use { r -> buildList { while (r.next()) add(r.read()) } }
    }
    private fun <T> one(sql: String, vararg args: Any, read: ResultSet.() -> T): T? = db.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, a -> s.setObject(i + 1, a) }
        s.executeQuery().use { r -> if (r.next()) r.read() else null }
    }
    private fun <T> change(sql: String, rows: Collection<T>, bind: PreparedStatement.(T) -> Unit) {
        if (rows.isEmpty()) return
        together { db.prepareStatement(sql).use { s -> rows.chunked(1000).forEach { some -> some.forEach { s.bind(it); s.addBatch() }; s.executeBatch() } } }
    }
    private fun PreparedStatement.long(i: Int, v: Long?) = if (v == null) setNull(i, Types.INTEGER) else setLong(i, v)
    private fun marks(n: Int) = List(n) { "?" }.joinToString(",")

    /** A row that makes no sense is left out: the others still count. */
    private fun rows(where: String, vararg args: Any): List<Observation> = all("SELECT $COLUMNS FROM obs WHERE $where", *args) { try { row() } catch (e: IllegalArgumentException) { null } }.filterNotNull()
    private fun ResultSet.row(): Observation {
        fun long(i: Int): Long? { val v = getLong(i); return if (wasNull()) null else v }
        return Observation(getString(1), getString(2), getLong(3), long(4), getDouble(5), getString(6), Resolution.valueOf(getString(7)), getString(8), getString(9), PrivacyClass.valueOf(getString(10)),
            getString(11), getString(12), long(13), getString(14), getString(15), getString(16), kindOf(getString(17)), getString(17)?.substringAfter('~', "")?.toLongOrNull())
    }
    private fun kindOf(text: String?): DeviceKind? = text?.substringBefore('~')?.let { k -> DeviceKind.entries.firstOrNull { it.name == k } }

    companion object {
        /** Whether a record's file is whole, looked at from end to end. Only one that is not may ever be thrown away. */
        fun whole(file: File): Boolean = !file.exists() || try {
            DriverManager.getConnection("jdbc:sqlite:$file").use { c -> c.createStatement().use { s -> s.executeQuery("PRAGMA integrity_check(1)").use { it.next() && it.getString(1) == "ok" } } }
        } catch (e: java.sql.SQLException) { (e.errorCode and 0xff) !in setOf(11, 26) }

        private const val VERSION = 1
        private const val COLUMNS = "id, key, at, until, value, unit, res, src, device, class, algo, zone, retracted, supersedes, retracted_by, app, kind"
        private const val LIVE = "retracted IS NULL AND id NOT IN (SELECT supersedes FROM obs WHERE supersedes IS NOT NULL)"
        private const val PLAIN = "body = 0 AND res <> 'PERIOD' AND $LIVE"
        private val TABLES = listOf("obs", "settled", "coverage", "baselines", "labels", "texts")
        private val SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS obs (id TEXT PRIMARY KEY, key TEXT NOT NULL, at INTEGER NOT NULL, until INTEGER, value REAL NOT NULL, unit TEXT NOT NULL,
                res TEXT NOT NULL, src TEXT NOT NULL, device TEXT, class TEXT NOT NULL, algo TEXT, zone TEXT NOT NULL, retracted INTEGER, supersedes TEXT, retracted_by TEXT,
                app TEXT, kind TEXT, day INTEGER NOT NULL, body INTEGER NOT NULL)""",
            "CREATE INDEX IF NOT EXISTS obs_day ON obs (body, day)",
            "CREATE INDEX IF NOT EXISTS obs_key ON obs (key, day)",
            "CREATE INDEX IF NOT EXISTS obs_src ON obs (src, day)",
            "CREATE INDEX IF NOT EXISTS obs_old ON obs (supersedes) WHERE supersedes IS NOT NULL",
            "CREATE TABLE IF NOT EXISTS settled (key TEXT NOT NULL, day INTEGER NOT NULL, told TEXT NOT NULL, PRIMARY KEY (day, key)) WITHOUT ROWID",
            "CREATE TABLE IF NOT EXISTS coverage (src TEXT NOT NULL, day INTEGER NOT NULL, PRIMARY KEY (src, day)) WITHOUT ROWID",
            "CREATE TABLE IF NOT EXISTS baselines (id TEXT PRIMARY KEY, until TEXT NOT NULL, file TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS labels (key TEXT PRIMARY KEY, label TEXT NOT NULL) WITHOUT ROWID",
            "CREATE TABLE IF NOT EXISTS texts (name TEXT PRIMARY KEY, text TEXT NOT NULL) WITHOUT ROWID",
        )
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}

/** The file was written by a later Ebbflow. It is left alone. */
class NewerRecord : Exception()
