package ai.ebbflow.baseline.app.data

import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One reading. The row is the repo envelope; see :core-rhythm `Observation`. */
@Entity(tableName = "observations", indices = [Index("key", "atMs"), Index("src")])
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
) {
    fun toObservation() = Observation(
        id = id, key = key, atMs = atMs, untilMs = untilMs, value = value, unit = unit,
        res = Resolution.valueOf(res), src = src, device = device, privacy = PrivacyClass.valueOf(privacy),
        algo = algo, zone = zone, retractedAtMs = retractedAtMs, supersedes = supersedes,
    )

    companion object {
        fun of(o: Observation) = ObservationRow(
            o.id, o.key, o.atMs, o.untilMs, o.value, o.unit, o.res.name, o.src, o.device, o.privacy.name,
            o.algo, o.zone, o.retractedAtMs, o.supersedes,
        )
    }
}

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

@Dao
interface RhythmDao {
    /** The same reading imported twice has the same id, so the first copy is kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rows: List<ObservationRow>): List<Long>

    @Query("SELECT * FROM observations ORDER BY atMs")
    suspend fun all(): List<ObservationRow>

    /** For readings a source may serve again with a grown value (an app's current hour): newest wins. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ObservationRow>)

    @Query("SELECT id FROM observations WHERE id IN (:ids) AND retractedAtMs IS NOT NULL")
    suspend fun retractedAmong(ids: List<String>): List<String>

    @Query("SELECT src, COUNT(*) AS n FROM observations WHERE retractedAtMs IS NULL GROUP BY src")
    suspend fun countsBySource(): List<SourceCount>

    @Query("SELECT MAX(atMs) FROM observations WHERE src = :src")
    suspend fun latestAt(src: String): Long?

    @Query("SELECT COUNT(*) FROM observations")
    fun countFlow(): Flow<Long>

    @Query("SELECT COUNT(*) FROM observations WHERE src = :src")
    suspend fun countBySource(src: String): Long

    @Query("UPDATE observations SET retractedAtMs = :atMs WHERE src = :src AND retractedAtMs IS NULL")
    suspend fun retractSource(src: String, atMs: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBaseline(row: BaselineRow)

    @Query("SELECT * FROM baselines ORDER BY createdAtMs DESC")
    suspend fun baselines(): List<BaselineRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLabels(rows: List<LabelRow>)

    @Query("SELECT * FROM labels")
    suspend fun labels(): List<LabelRow>
}
