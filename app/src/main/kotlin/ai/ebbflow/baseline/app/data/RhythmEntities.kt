package ai.ebbflow.baseline.app.data

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Series
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** One reading. The row is the repo envelope; see :core-rhythm `Observation`. */
@Entity(tableName = "observations", indices = [Index("key", "atMs"), Index("key", "day"), Index("src", "day"), Index("supersedes")])
data class ObservationRow(
    @PrimaryKey val id: String,
    val key: String,
    val atMs: Long,
    val untilMs: Long?,
    val value: Double,
    val unit: String,
    val res: String,
    val src: String,
    val device: String?,
    val privacy: String,
    val algo: String?,
    val zone: String,
    val retractedAtMs: Long?,
    val supersedes: String?,
    val retractedBy: String?,
    val app: String?,
    val deviceKind: String?,
    val edgeMs: Long?,
    /** The person's own day, as an epoch day in the zone the reading was taken in. */
    @ColumnInfo(defaultValue = "0") val day: Long,
) {
    fun toObservation() = Observation(
        id = id, key = key, atMs = atMs, untilMs = untilMs, value = value, unit = unit,
        res = Resolution.valueOf(res), src = src, device = device, privacy = PrivacyClass.valueOf(privacy),
        algo = algo, zone = zone, retractedAtMs = retractedAtMs, supersedes = supersedes,
        retractedBy = retractedBy, app = app, deviceKind = deviceKind?.let(DeviceKind::valueOf), edgeMs = edgeMs,
    )

    companion object {
        fun of(o: Observation) = ObservationRow(
            o.id, o.key, o.atMs, o.untilMs, o.value, o.unit, o.res.name, o.src, o.device, o.privacy.name,
            o.algo, o.zone, o.retractedAtMs, o.supersedes, o.retractedBy, o.app, o.deviceKind?.name, o.edgeMs,
            Series.localDate(o).toEpochDay(),
        )
    }
}

/** A day of a signal after its sources were settled (core `Resolver`). Worked out from the readings, and again when a rule changes. */
@Entity(tableName = "resolved", primaryKeys = ["key", "day"])
data class ResolvedRow(val key: String, val day: Long, val value: Double, val json: String)

/** A day on which a source was recording, so a habit without a reading that day is a zero and not unknown. */
@Entity(tableName = "coverage", primaryKeys = ["src", "day"])
data class CoverageRow(val src: String, val day: Long)

/** The phone's sound mode, Do Not Disturb and theme at one moment. Kept until it is turned into readings. */
@Entity(tableName = "looks")
data class LookRow(@PrimaryKey val atMs: Long, val sound: String, val dnd: Boolean, val dark: Boolean?, val seen: Boolean)

data class DayTotal(val key: String, val day: Long, val total: Double, val mean: Double, val unit: String)
data class DayLast(val key: String, val day: Long, val value: Double, val at: Long)
data class KeySource(val key: String, val src: String, val app: String?, val device: String?, val deviceKind: String?, val day: Long)
data class KeySrc(val key: String, val src: String, val days: Int)

data class SourceCount(val src: String, val n: Long)

/** Every Baseline file ever written. Kept: a newer one supersedes, never replaces. */
@Entity(tableName = "baselines")
data class BaselineRow(
    @PrimaryKey val id: String,
    val untilDate: String,
    val createdAtMs: Long,
    val json: String,
)

/** Display names for keys a source names itself (an app's label for `app.minutes:<package>`). */
@Entity(tableName = "labels")
data class LabelRow(
    @PrimaryKey val key: String,
    val label: String,
)

/** The signals several devices can record at once. The same list as `Resolver.settles`, checked by a test. */
internal const val BODY = "(`key` IN ('steps','distance','energy.active','hr','hr.resting','hrv.rmssd') OR `key` LIKE 'sleep.%' OR `key` LIKE 'exercise.%')"
internal const val PLAIN = "retractedAtMs IS NULL AND res != 'PERIOD' AND NOT $BODY AND id NOT IN (SELECT supersedes FROM observations WHERE supersedes IS NOT NULL)"

@Dao
interface RhythmDao {
    /** The same reading imported twice has the same id, so the first copy is kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rows: List<ObservationRow>): List<Long>

    /** The same, for a restore: it runs as one transaction on one thread, so it must not suspend. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAllNow(rows: List<ObservationRow>): List<Long>

    /** For readings a source may serve again with a grown value (an app's current hour): newest wins. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ObservationRow>)

    /** Every reading of whole days, withdrawn ones too. The record is never loaded at once: ask for a month at most. */
    @Query("SELECT * FROM observations WHERE day BETWEEN :from AND :until ORDER BY atMs")
    suspend fun between(from: Long, until: Long): List<ObservationRow>

    @Query("SELECT * FROM observations WHERE src = :src AND day BETWEEN :from AND :until")
    suspend fun ofSource(src: String, from: Long, until: Long): List<ObservationRow>

    /** Readings that several devices may have taken, for settling. Keep the list of keys in step with `Resolver.settles`. */
    @Query("SELECT * FROM observations WHERE retractedAtMs IS NULL AND $BODY AND day BETWEEN :from AND :until ORDER BY atMs")
    suspend fun body(from: Long, until: Long): List<ObservationRow>

    /** Which source recorded what on which day. */
    @Query("SELECT `key`, src, app, device, deviceKind, day FROM observations WHERE retractedAtMs IS NULL AND $BODY AND day BETWEEN :from AND :until GROUP BY `key`, src, app, device, deviceKind, day")
    suspend fun bodySources(from: Long, until: Long): List<KeySource>

    @Query("SELECT DISTINCT day FROM observations WHERE $BODY ORDER BY day")
    suspend fun bodyDays(): List<Long>

    /** Day totals of the signals only one source can tell. Added up here, so a long record costs days and not readings. */
    @Query("SELECT `key`, day, SUM(value) AS total, AVG(value) AS mean, MIN(unit) AS unit FROM observations WHERE $PLAIN GROUP BY `key`, day")
    suspend fun plainDays(): List<DayTotal>

    /** SQLite takes the other columns from the row that holds the maximum. */
    @Query("SELECT `key`, day, value, MAX(atMs) AS at FROM observations WHERE $PLAIN AND `key` IN (:keys) GROUP BY `key`, day")
    suspend fun plainLast(keys: List<String>): List<DayLast>

    @Query("SELECT `key`, src, COUNT(DISTINCT day) AS days FROM observations WHERE $PLAIN GROUP BY `key`, src")
    suspend fun plainSources(): List<KeySrc>

    @Query("SELECT * FROM observations WHERE $PLAIN AND `key` IN (:keys) AND day BETWEEN :from AND :until")
    suspend fun plainReadings(keys: List<String>, from: Long, until: Long): List<ObservationRow>

    @Query("SELECT MIN(day) FROM observations")
    suspend fun firstDay(): Long?

    @Query("SELECT MAX(day) FROM observations")
    suspend fun lastDay(): Long?

    @Query("SELECT id FROM observations WHERE id IN (:ids) AND retractedAtMs IS NOT NULL")
    suspend fun retractedAmong(ids: List<String>): List<String>

    @Query("SELECT src, COUNT(*) AS n FROM observations WHERE retractedAtMs IS NULL GROUP BY src")
    suspend fun countsBySource(): List<SourceCount>

    @Query("SELECT COUNT(*) FROM observations WHERE retractedAtMs IS NULL")
    suspend fun activeCount(): Long

    @Query("SELECT MAX(atMs) FROM observations WHERE src = :src")
    suspend fun latestAt(src: String): Long?

    @Query("UPDATE observations SET retractedAtMs = :atMs, retractedBy = 'person' WHERE src = :src AND retractedAtMs IS NULL")
    suspend fun retractSource(src: String, atMs: Long): Int

    @Query("UPDATE observations SET retractedAtMs = :atMs, retractedBy = 'source' WHERE id IN (:ids)")
    suspend fun retractGone(ids: List<String>, atMs: Long)

    /**
     * Android's day totals of app use stand in for days before the hour by hour log began. A restored record can
     * hold the hours of such a day; the total then gives way to them, so the day is not counted twice.
     */
    @Query("UPDATE observations SET retractedAtMs = :nowMs, retractedBy = 'source' WHERE src = :daily AND retractedAtMs IS NULL " +
        "AND day IN (SELECT DISTINCT day FROM observations WHERE src = :hourly AND retractedAtMs IS NULL)")
    suspend fun preferHours(daily: String, hourly: String, nowMs: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putResolved(rows: List<ResolvedRow>)

    @Query("DELETE FROM resolved WHERE day BETWEEN :from AND :until")
    suspend fun clearResolved(from: Long, until: Long)

    @Query("SELECT * FROM resolved")
    suspend fun resolved(): List<ResolvedRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun cover(rows: List<CoverageRow>)

    @Query("SELECT * FROM coverage")
    suspend fun coverage(): List<CoverageRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addLook(row: LookRow)

    @Query("SELECT * FROM looks WHERE atMs >= :from ORDER BY atMs")
    suspend fun looks(from: Long): List<LookRow>

    @Query("DELETE FROM looks WHERE atMs < :before")
    suspend fun dropLooks(before: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBaseline(row: BaselineRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertBaselineNow(row: BaselineRow)

    @Query("SELECT * FROM baselines ORDER BY untilDate DESC, createdAtMs DESC")
    suspend fun baselines(): List<BaselineRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLabels(rows: List<LabelRow>)

    @Query("SELECT * FROM labels")
    suspend fun labels(): List<LabelRow>
}
