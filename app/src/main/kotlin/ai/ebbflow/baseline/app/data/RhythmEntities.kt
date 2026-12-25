package ai.ebbflow.baseline.app.data

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.toEpochDay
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

data class DayTotalRow(val key: String, val day: Long, val total: Double, val mean: Double, val unit: String)
data class DayLastRow(val key: String, val day: Long, val value: Double, val at: Long)
data class SeenRow(val key: String, val src: String, val app: String?, val device: String?, val deviceKind: String?, val day: Long)
data class KeySrcRow(val key: String, val src: String, val days: Int)
data class SourceCountRow(val src: String, val n: Long)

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

/** Small texts by name: rules, choices, and what the person makes. See the core's `Ledger`. */
@Entity(tableName = "texts")
data class TextRow(@PrimaryKey val name: String, val text: String)

/** The signals several devices can record at once: the same list as the core's `Resolver.isBody`, checked by a test. */
internal const val BODY = "(`key` IN ('steps','distance','energy.active','flights','hr','hr.resting','hrv.rmssd','hrv.sdnn','breath.rate','spo2','skin.temp') OR `key` LIKE 'sleep.%' OR `key` LIKE 'exercise.%')"
internal const val STANDING = "retractedAtMs IS NULL AND id NOT IN (SELECT supersedes FROM observations WHERE supersedes IS NOT NULL)"
internal const val PLAIN = "$STANDING AND res != 'PERIOD' AND NOT $BODY"

/** Every call blocks: the core's `RecordStore` asks one thing at a time, off the main thread. */
@Dao
interface RhythmDao {
    /** The same reading imported twice has the same id, so the first copy is kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAll(rows: List<ObservationRow>)

    /** For readings a source may serve again with a grown value (an app's current hour): newest wins. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(rows: List<ObservationRow>)

    @Query("UPDATE observations SET retractedAtMs = :atMs, retractedBy = :by WHERE id IN (:ids)")
    fun retract(ids: List<String>, atMs: Long, by: String)

    @Query("UPDATE observations SET retractedAtMs = :atMs, retractedBy = 'person' WHERE src = :src AND retractedAtMs IS NULL")
    fun retractSource(src: String, atMs: Long): Int

    @Query("SELECT DISTINCT src FROM observations WHERE retractedBy = 'person'")
    fun withdrawnSources(): List<String>

    @Query("UPDATE observations SET retractedAtMs = NULL, retractedBy = NULL WHERE src = :src AND retractedBy = 'person'")
    fun resumeSource(src: String): Int

    @Query("SELECT `key` AS src, COUNT(DISTINCT day) AS n FROM observations WHERE `key` IN (:keys) GROUP BY `key`")
    fun daysOf(keys: List<String>): List<SourceCountRow>

    @Query("DELETE FROM observations WHERE `key` IN (:keys)")
    fun drop(keys: List<String>): Int

    @Query("SELECT COUNT(*) FROM observations WHERE `key` = :key AND src = :src AND day = :day AND retractedAtMs IS NULL")
    fun countOn(key: String, src: String, day: Long): Int

    /** Every reading of whole days, withdrawn ones too. The record is never loaded at once: ask for a month at most. */
    @Query("SELECT * FROM observations WHERE day BETWEEN :from AND :until ORDER BY atMs")
    fun between(from: Long, until: Long): List<ObservationRow>

    @Query("SELECT * FROM observations WHERE src = :src AND day BETWEEN :from AND :until")
    fun ofSource(src: String, from: Long, until: Long): List<ObservationRow>

    @Query("SELECT id FROM observations WHERE id IN (:ids) AND retractedAtMs IS NOT NULL")
    fun retractedAmong(ids: List<String>): List<String>

    @Query("SELECT * FROM observations WHERE $STANDING AND $BODY AND day BETWEEN :from AND :until ORDER BY atMs")
    fun body(from: Long, until: Long): List<ObservationRow>

    @Query("SELECT DISTINCT `key`, src, app, device, deviceKind, day FROM observations WHERE $STANDING AND $BODY AND day BETWEEN :from AND :until")
    fun bodySeen(from: Long, until: Long): List<SeenRow>

    @Query("SELECT DISTINCT day FROM observations WHERE $STANDING AND $BODY ORDER BY day")
    fun bodyDays(): List<Long>

    /** Day totals of the signals only one source can tell. Added up here, so a long record costs days and not readings. */
    @Query("SELECT `key`, day, SUM(value) AS total, AVG(value) AS mean, MIN(unit) AS unit FROM observations WHERE $PLAIN GROUP BY `key`, day")
    fun plainDays(): List<DayTotalRow>

    /** SQLite takes the other columns from the row that holds the maximum. */
    @Query("SELECT `key`, day, value, MAX(atMs) AS at FROM observations WHERE $PLAIN AND `key` IN (:keys) GROUP BY `key`, day")
    fun plainLast(keys: List<String>): List<DayLastRow>

    @Query("SELECT `key`, src, COUNT(DISTINCT day) AS days FROM observations WHERE $PLAIN GROUP BY `key`, src")
    fun plainSources(): List<KeySrcRow>

    @Query("SELECT * FROM observations WHERE $PLAIN AND `key` IN (:keys) AND day BETWEEN :from AND :until")
    fun plainReadings(keys: List<String>, from: Long, until: Long): List<ObservationRow>

    @Query("SELECT MIN(day) FROM observations")
    fun firstDay(): Long?

    @Query("SELECT MAX(day) FROM observations")
    fun lastDay(): Long?

    @Query("SELECT src, COUNT(*) AS n FROM observations WHERE retractedAtMs IS NULL GROUP BY src")
    fun counts(): List<SourceCountRow>

    @Query("SELECT COUNT(*) FROM observations WHERE retractedAtMs IS NULL")
    fun activeCount(): Long

    @Query("SELECT MAX(atMs) FROM observations WHERE src = :src")
    fun latestAt(src: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putResolved(rows: List<ResolvedRow>)

    @Query("DELETE FROM resolved WHERE day IN (:days)")
    fun clearResolved(days: List<Long>)

    @Query("SELECT * FROM resolved")
    fun resolved(): List<ResolvedRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun cover(rows: List<CoverageRow>)

    @Query("SELECT * FROM coverage")
    fun coverage(): List<CoverageRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun addLook(row: LookRow)

    @Query("SELECT * FROM looks WHERE atMs >= :from ORDER BY atMs")
    fun looks(from: Long): List<LookRow>

    @Query("DELETE FROM looks WHERE atMs < :before")
    fun dropLooks(before: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertBaseline(row: BaselineRow)

    @Query("DELETE FROM baselines WHERE id IN (:ids)")
    fun dropBaselines(ids: List<String>)

    @Query("SELECT * FROM baselines ORDER BY untilDate DESC, createdAtMs DESC")
    fun baselines(): List<BaselineRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertLabels(rows: List<LabelRow>)

    @Query("SELECT * FROM labels")
    fun labels(): List<LabelRow>

    @Query("SELECT text FROM texts WHERE name = :name")
    fun text(name: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putText(row: TextRow)

    @Query("DELETE FROM texts WHERE name = :name")
    fun dropText(name: String)
}
