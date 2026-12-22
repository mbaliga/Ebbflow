package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Signals
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Reads Health Connect into observations. Read only: Ebbflow never writes to Health Connect.
 *
 * Heart rate arrives as many samples per minute from some watches; it is kept as 5-minute means, which
 * is all a daily rhythm needs. Sleep counts on the day you wake. The app that wrote each record is kept
 * in `device`, so a reading can be traced to its source.
 */
class HealthConnectSource(private val context: Context) {

    enum class Status { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

    fun status(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_UPDATE
        else -> Status.UNAVAILABLE
    }

    private val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun granted(): Set<String> =
        if (status() == Status.AVAILABLE) client.permissionController.getGrantedPermissions() else emptySet()

    /** Reads everything from [since] to now that the person has allowed. Returns observations to store. */
    suspend fun read(since: Instant, now: Instant = Instant.now()): List<Observation> {
        if (status() != Status.AVAILABLE) return emptyList()
        val allowed = granted()
        val zone = ZoneId.systemDefault().id
        val range = TimeRangeFilter.between(since, now)
        val out = mutableListOf<Observation>()

        if (READ_STEPS in allowed) readAll(StepsRecord::class, range).forEach { r ->
            out += obs(Signals.STEPS.key, r.startTime, r.endTime, r.count.toDouble(), "count", Resolution.SAMPLE, zone, r)
        }
        if (READ_DISTANCE in allowed) readAll(DistanceRecord::class, range).forEach { r ->
            out += obs(Signals.DISTANCE.key, r.startTime, r.endTime, r.distance.inMeters, "m", Resolution.SAMPLE, zone, r)
        }
        if (READ_ENERGY in allowed) readAll(ActiveCaloriesBurnedRecord::class, range).forEach { r ->
            out += obs(Signals.ACTIVE_ENERGY.key, r.startTime, r.endTime, r.energy.inKilocalories, "kcal", Resolution.SAMPLE, zone, r)
        }
        if (READ_EXERCISE in allowed) readAll(ExerciseSessionRecord::class, range).forEach { r ->
            val minutes = Duration.between(r.startTime, r.endTime).toMillis() / 60_000.0
            out += obs(Signals.EXERCISE_MINUTES.key, r.startTime, r.endTime, minutes, "min", Resolution.SESSION, zone, r)
        }
        if (READ_HEART_RATE in allowed) {
            readAll(HeartRateRecord::class, range).forEach { r ->
                r.samples.groupBy { it.time.epochSecond / BUCKET_S }.forEach { (bucket, samples) ->
                    val at = Instant.ofEpochSecond(bucket * BUCKET_S)
                    out += obs(
                        Signals.HEART_RATE.key, at, at.plusSeconds(BUCKET_S),
                        samples.map { it.beatsPerMinute.toDouble() }.average(), "bpm", Resolution.SAMPLE, zone, r,
                        algo = "hc-5min-mean/1",
                    )
                }
            }
        }
        if (READ_RESTING_HEART_RATE in allowed) readAll(RestingHeartRateRecord::class, range).forEach { r ->
            out += obs(Signals.RESTING_HEART_RATE.key, r.time, null, r.beatsPerMinute.toDouble(), "bpm", Resolution.SESSION, zone, r)
        }
        if (READ_HRV in allowed) readAll(HeartRateVariabilityRmssdRecord::class, range).forEach { r ->
            out += obs(Signals.HRV.key, r.time, null, r.heartRateVariabilityMillis, "ms", Resolution.SAMPLE, zone, r)
        }
        if (READ_SLEEP in allowed) readAll(SleepSessionRecord::class, range).forEach { r ->
            val minutes = Duration.between(r.startTime, r.endTime).toMillis() / 60_000.0
            // Counted on the day you wake: the observation sits at the end of the session.
            out += obs(Signals.SLEEP_MINUTES.key, r.endTime, null, minutes, "min", Resolution.DAY, zone, r)
            val wakeDay = r.endTime.atZone(ZoneId.of(zone)).toLocalDate().atStartOfDay(ZoneId.of(zone)).toInstant()
            val mid = r.startTime.plusMillis(Duration.between(r.startTime, r.endTime).toMillis() / 2)
            val midpoint = Duration.between(wakeDay, mid).toMillis() / 60_000.0
            out += obs(Signals.SLEEP_MIDPOINT.key, r.endTime, null, midpoint, "min_after_midnight", Resolution.DAY, zone, r)
        }
        return out
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter): List<T> {
        val records = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(type, range, pageToken = token))
            records += response.records
            token = response.pageToken
        } while (token != null)
        return records
    }

    private fun obs(
        key: String, at: Instant, until: Instant?, value: Double, unit: String, res: Resolution, zone: String,
        record: Record, algo: String = "hc-import/1",
    ) = Observation.of(
        key = key, atMs = at.toEpochMilli(), untilMs = until?.toEpochMilli(), value = value, unit = unit,
        res = res, src = SRC, zone = zone, device = record.metadata.dataOrigin.packageName,
        privacy = PrivacyClass.MEDICAL.takeIf { key.startsWith("hr") } ?: PrivacyClass.PRIVATE, algo = algo,
    )

    companion object {
        const val SRC = "import:healthconnect"
        private const val BUCKET_S = 300L

        val READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val READ_DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
        val READ_ENERGY = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        val READ_EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val READ_HEART_RATE = HealthPermission.getReadPermission(HeartRateRecord::class)
        val READ_RESTING_HEART_RATE = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        val READ_HRV = HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
        val READ_SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)

        /** Exactly the permissions declared in the manifest, and asked for together once. */
        val PERMISSIONS: Set<String> = setOf(
            READ_STEPS, READ_DISTANCE, READ_ENERGY, READ_EXERCISE,
            READ_HEART_RATE, READ_RESTING_HEART_RATE, READ_HRV, READ_SLEEP,
        )
    }
}
