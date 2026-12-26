package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Nights
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SleepSession
import ai.ebbflow.rhythm.SleepStage
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.Span
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

/**
 * Reads Health Connect into the record. Read only: Ebbflow never writes to Health Connect.
 *
 * Every reading is kept with the device that took it and the app that passed it on. Nothing is added up
 * or left out here: which device is believed for which stretch is decided afterwards, by the core's
 * `Resolver`, where the person can see why. Heart rate is kept as quarter-hour means per device, because
 * some watches write a sample a second.
 */
@OptIn(ExperimentalMindfulnessSessionApi::class)
class HealthConnectSource(private val context: Context) {

    enum class Status { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

    /** A kind of record Ebbflow reads, the permission it needs and the readings it becomes. */
    enum class Kind(val permission: String, val type: KClass<out Record>, val owns: (String) -> Boolean) {
        STEPS(READ_STEPS, StepsRecord::class, { it == Signals.STEPS.key }),
        DISTANCE(READ_DISTANCE, DistanceRecord::class, { it == Signals.DISTANCE.key }),
        ENERGY(READ_ENERGY, ActiveCaloriesBurnedRecord::class, { it == Signals.ACTIVE_ENERGY.key }),
        EXERCISE(READ_EXERCISE, ExerciseSessionRecord::class, { it.startsWith("exercise.") }),
        HEART(READ_HEART_RATE, HeartRateRecord::class, { it == Signals.HEART_RATE.key }),
        RESTING(READ_RESTING_HEART_RATE, RestingHeartRateRecord::class, { it == Signals.RESTING_HEART_RATE.key }),
        HRV(READ_HRV, HeartRateVariabilityRmssdRecord::class, { it == Signals.HRV.key }),
        SLEEP(READ_SLEEP, SleepSessionRecord::class, { it.startsWith("sleep.") }),
        FLOORS(READ_FLOORS, FloorsClimbedRecord::class, { it == Signals.FLIGHTS.key }),
        BREATH(READ_BREATH, RespiratoryRateRecord::class, { it == Signals.BREATH_RATE.key }),
        OXYGEN(READ_OXYGEN, OxygenSaturationRecord::class, { it == Signals.SPO2.key }),
        SKIN(READ_SKIN, SkinTemperatureRecord::class, { it == Signals.SKIN_TEMP.key }),
        WATER(READ_WATER, HydrationRecord::class, { it == Signals.WATER.key }),
        CAFFEINE(READ_FOOD, NutritionRecord::class, { it == Signals.CAFFEINE.key }),
        MINDFUL(READ_MINDFUL, MindfulnessSessionRecord::class, { it == Signals.MINDFUL.key }),
        WEIGHT(READ_WEIGHT, WeightRecord::class, { it == Signals.WEIGHT.key }),
        CYCLE(READ_CYCLE, MenstruationFlowRecord::class, { it == Signals.CYCLE.key });

        /** Amounts that a look far back keeps in quarter hours. */
        val summed: Boolean get() = this == STEPS || this == DISTANCE || this == ENERGY
        /** The sensitive signal it becomes: read only while the person has switched that signal on. */
        val sensitive: String? get() = SENSITIVE.entries.firstOrNull { it.value == permission }?.key
    }

    /** What this phone's Health Connect can hand over: skin temperature and mindfulness came later. */
    fun offered(): Set<String> {
        if (status() != Status.AVAILABLE) return emptySet()
        fun has(feature: Int) = client.features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        return MORE.filterTo(HashSet()) { (it != READ_SKIN || has(HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE)) && (it != READ_MINDFUL || has(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION)) }
    }

    fun status(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_UPDATE
        else -> Status.UNAVAILABLE
    }

    private val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun granted(): Set<String> =
        if (status() == Status.AVAILABLE) client.permissionController.getGrantedPermissions() else emptySet()

    /** Reading while Ebbflow is closed, and reading further back than a month, where this phone offers them. */
    fun extras(): Set<String> {
        if (status() != Status.AVAILABLE) return emptySet()
        fun has(feature: Int) = client.features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        return buildSet {
            if (has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(IN_BACKGROUND)
            if (has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HISTORY)
        }
    }

    /** Take the mark before reading: what changes while reading is then seen next time. */
    suspend fun mark(kind: Kind): String = client.getChangesToken(ChangesTokenRequest(setOf(kind.type)))

    /** What happened to a kind of record since a mark. */
    data class Since(val next: String, /** Null when nothing changed. */ val from: Instant?, val all: Boolean = false)

    /**
     * Where to read again from: the earliest record that was added or edited. A deletion says only which
     * record is gone and not when it was, so then, and when the mark is too old, everything recent is read again.
     */
    suspend fun since(kind: Kind, mark: String): Since {
        var token = mark; var from: Instant? = null; var all = false
        while (true) {
            val r = client.getChanges(token)
            if (r.changesTokenExpired) return Since(mark(kind), null, all = true)
            for (c in r.changes) when (c) {
                is UpsertionChange -> start(c.record).let { s -> if (from == null || s < from) from = s }
                is DeletionChange -> all = true
                else -> {}
            }
            token = r.nextChangesToken
            if (!r.hasMore) return Since(token, from, all)
        }
    }

    /** When the oldest record of a kind begins that Health Connect still holds. */
    suspend fun earliest(kind: Kind): Instant? {
        here(); val r = client.readRecords(ReadRecordsRequest(kind.type, TimeRangeFilter.before(Instant.now()), ascendingOrder = true, pageSize = 1)); here()
        return r.records.firstOrNull()?.let(::start)
    }

    /** Ebbflow isn't on screen and has no leave to read then. */
    class Away : Exception("not on screen")

    /**
     * To an app that is not on screen and has no leave to read then, Health Connect answers with that app's own records only: here an
     * empty list, and no error. That is no word on the day, so nothing is read then, and what was read meanwhile doesn't count.
     */
    private suspend fun here() {
        fun front() = android.app.ActivityManager.RunningAppProcessInfo().also(android.app.ActivityManager::getMyMemoryState).importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        if (front() || IN_BACKGROUND in granted()) return
        // Just opened, or just back from Android's own page.
        kotlinx.coroutines.delay(500); if (!front()) throw Away()
    }

    private fun start(r: Record): Instant = when (r) {
        is StepsRecord -> r.startTime
        is DistanceRecord -> r.startTime
        is ActiveCaloriesBurnedRecord -> r.startTime
        is RestingHeartRateRecord -> r.time
        is HeartRateVariabilityRmssdRecord -> r.time
        is HeartRateRecord -> r.startTime
        is SleepSessionRecord -> r.startTime
        is ExerciseSessionRecord -> r.startTime
        is FloorsClimbedRecord -> r.startTime
        is RespiratoryRateRecord -> r.time
        is OxygenSaturationRecord -> r.time
        is SkinTemperatureRecord -> r.startTime
        is HydrationRecord -> r.startTime
        is NutritionRecord -> r.startTime
        is MindfulnessSessionRecord -> r.startTime
        is WeightRecord -> r.time
        is MenstruationFlowRecord -> r.time
        else -> Instant.EPOCH
    }

    /** Every reading of [kind] in the stretch. [coarse] keeps amounts in quarter hours, for years of history. */
    suspend fun read(kind: Kind, from: Instant, to: Instant, coarse: Boolean = false): List<Observation> {
        val range = TimeRangeFilter.between(from, to)
        val rows = when (kind) {
            Kind.STEPS -> pages(StepsRecord::class, range).map { amount(Signals.STEPS.key, it.startTime, it.endTime, it.startZoneOffset, it.count.toDouble(), "count", it) }
            Kind.DISTANCE -> pages(DistanceRecord::class, range).map { amount(Signals.DISTANCE.key, it.startTime, it.endTime, it.startZoneOffset, it.distance.inMeters, "m", it) }
            Kind.ENERGY -> pages(ActiveCaloriesBurnedRecord::class, range).map { amount(Signals.ACTIVE_ENERGY.key, it.startTime, it.endTime, it.startZoneOffset, it.energy.inKilocalories, "kcal", it) }
            Kind.EXERCISE -> pages(ExerciseSessionRecord::class, range).map {
                obs(Resolver.WORKOUT + activity(it.exerciseType), it.startTime, it.endTime, it.startZoneOffset, minutes(it.startTime, it.endTime), "min", Resolution.SESSION, it)
            }
            Kind.HEART -> heart(pages(HeartRateRecord::class, range))
            Kind.RESTING -> pages(RestingHeartRateRecord::class, range).map { obs(Signals.RESTING_HEART_RATE.key, it.time, null, it.zoneOffset, it.beatsPerMinute.toDouble(), "bpm", Resolution.SESSION, it) }
            Kind.HRV -> pages(HeartRateVariabilityRmssdRecord::class, range).map { obs(Signals.HRV.key, it.time, null, it.zoneOffset, it.heartRateVariabilityMillis, "ms", Resolution.SAMPLE, it) }
            Kind.SLEEP -> pages(SleepSessionRecord::class, range).flatMap(::sleep)
            Kind.FLOORS -> pages(FloorsClimbedRecord::class, range).map { amount(Signals.FLIGHTS.key, it.startTime, it.endTime, it.startZoneOffset, it.floors, "count", it) }
            Kind.BREATH -> pages(RespiratoryRateRecord::class, range).map { obs(Signals.BREATH_RATE.key, it.time, null, it.zoneOffset, it.rate, "per min", Resolution.SAMPLE, it) }
            Kind.OXYGEN -> pages(OxygenSaturationRecord::class, range).map { obs(Signals.SPO2.key, it.time, null, it.zoneOffset, it.percentage.value, "%", Resolution.SAMPLE, it) }
            // The mean of the night's differences from that watch's own baseline.
            Kind.SKIN -> pages(SkinTemperatureRecord::class, range).filter { it.deltas.isNotEmpty() }.map { obs(Signals.SKIN_TEMP.key, it.endTime, null, it.endZoneOffset, it.deltas.map { d -> d.delta.inCelsius }.average(), Signals.SKIN_TEMP.unit, Resolution.SESSION, it) }
            Kind.WATER -> pages(HydrationRecord::class, range).map { amount(Signals.WATER.key, it.startTime, it.endTime, it.startZoneOffset, it.volume.inMilliliters, "ml", it) }
            // Only the caffeine: what was eaten is not kept.
            Kind.CAFFEINE -> pages(NutritionRecord::class, range).mapNotNull { r -> r.caffeine?.inMilligrams?.takeIf { it > 0 }?.let { amount(Signals.CAFFEINE.key, r.startTime, r.endTime, r.startZoneOffset, it, "mg", r) } }
            Kind.MINDFUL -> pages(MindfulnessSessionRecord::class, range).map { obs(Signals.MINDFUL.key, it.startTime, it.endTime, it.startZoneOffset, minutes(it.startTime, it.endTime), "min", Resolution.SESSION, it) }
            Kind.WEIGHT -> pages(WeightRecord::class, range).map { obs(Signals.WEIGHT.key, it.time, null, it.zoneOffset, it.weight.inKilograms, "kg", Resolution.SESSION, it) }
            // Without a strength it says only that there was one: no level is made up for it.
            Kind.CYCLE -> pages(MenstruationFlowRecord::class, range).filter { it.flow in listOf(MenstruationFlowRecord.FLOW_LIGHT, MenstruationFlowRecord.FLOW_MEDIUM, MenstruationFlowRecord.FLOW_HEAVY) }.map { obs(Signals.CYCLE.key, it.time, null, it.zoneOffset, when (it.flow) { MenstruationFlowRecord.FLOW_LIGHT -> 2.0; MenstruationFlowRecord.FLOW_MEDIUM -> 3.0; else -> 4.0 }, "of 4", Resolution.SESSION, it) }
        }
        return if (coarse && kind.summed) quarters(rows) else rows
    }

    /** Health Connect's own total for a stretch, which follows the app order set there. Shown beside Ebbflow's number, never used as it. */
    suspend fun ownStepTotal(from: Instant, to: Instant): Long? =
        if (runCatching { here() }.isFailure) null else client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to)))[StepsRecord.COUNT_TOTAL]

    private suspend fun <T : Record> pages(type: KClass<T>, range: TimeRangeFilter): List<T> {
        val records = mutableListOf<T>()
        var token: String? = null
        do {
            here()
            val response = client.readRecords(ReadRecordsRequest(type, range, pageSize = PAGE, pageToken = token))
            records += response.records
            token = response.pageToken
        } while (token != null)
        here()
        return records
    }

    private fun heart(records: List<HeartRateRecord>): List<Observation> =
        records.groupBy { sourceOf(it) }.flatMap { (ref, own) ->
            own.flatMap { r -> r.samples.map { Triple(it.time.epochSecond / BUCKET_S, it.beatsPerMinute, r.startZoneOffset) } }.groupBy { it.first }.map { (bucket, samples) ->
                val at = Instant.ofEpochSecond(bucket * BUCKET_S)
                row(Signals.HEART_RATE.key, at, at.plusSeconds(BUCKET_S), samples.first().third, samples.map { it.second }.average().let { Math.round(it * 10) / 10.0 }, "bpm", Resolution.SAMPLE, ref, "hc-15min-mean/1")
            }
        }

    private fun sleep(r: SleepSessionRecord): List<Observation> = Nights.rows(
        SleepSession(Span(r.startTime.toEpochMilli(), r.endTime.toEpochMilli()), sourceOf(r), zone(r.startZoneOffset ?: r.endZoneOffset, r.startTime),
            r.stages.mapNotNull { s -> stage(s.stage)?.let { Span(s.startTime.toEpochMilli(), s.endTime.toEpochMilli()) to it } }), SRC, ALGO)

    private fun stage(type: Int): SleepStage? = when (type) {
        SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepStage.AWAKE
        SleepSessionRecord.STAGE_TYPE_LIGHT -> SleepStage.LIGHT
        SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStage.DEEP
        SleepSessionRecord.STAGE_TYPE_REM -> SleepStage.REM
        SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepStage.ASLEEP
        else -> null
    }

    private fun amount(key: String, at: Instant, until: Instant, offset: ZoneOffset?, value: Double, unit: String, r: Record) =
        obs(key, at, until, offset, value, unit, Resolution.SAMPLE, r)

    private fun obs(key: String, at: Instant, until: Instant?, offset: ZoneOffset?, value: Double, unit: String, res: Resolution, r: Record) =
        row(key, at, until, offset, value, unit, res, sourceOf(r), ALGO)

    private fun row(key: String, at: Instant, until: Instant?, offset: ZoneOffset?, value: Double, unit: String, res: Resolution, ref: SourceRef, algo: String) = Observation.of(
        key = key, atMs = at.toEpochMilli(), untilMs = until?.toEpochMilli(), value = value, unit = unit, res = res, src = SRC, zone = zone(offset, at),
        device = ref.device, privacy = if (key.startsWith("hr") || key in setOf("breath.rate", "spo2", "skin.temp", "weight.kg", "cycle.flow")) PrivacyClass.MEDICAL else PrivacyClass.PRIVATE, algo = algo, app = ref.app, deviceKind = ref.kind,
    )

    /** The zone the reading was taken in. When its source did not say, the phone's zone at that moment. */
    private fun zone(offset: ZoneOffset?, at: Instant): String = ZoneId.systemDefault().let { here ->
        if (offset == null || here.rules.getOffset(at) == offset) here.id else offset.id
    }

    private fun quarters(rows: List<Observation>): List<Observation> = rows.groupBy { Triple(it.app, it.device, it.atMs / QUARTER_MS) }.values.flatMap { same ->
        val (short, long) = same.partition { (it.untilMs ?: it.atMs) - it.atMs <= QUARTER_MS }
        val o = short.firstOrNull() ?: return@flatMap long
        val at = o.atMs / QUARTER_MS * QUARTER_MS
        long + Observation.of(o.key, at, short.sumOf { it.value }, o.unit, o.res, SRC, o.zone, untilMs = at + QUARTER_MS, device = o.device, privacy = o.privacy,
            algo = QUARTERS, app = o.app, deviceKind = o.deviceKind)
    }

    companion object {
        const val SRC = "import:healthconnect"
        /** Kept for years back: a sum over a quarter of an hour, or an amount that was longer to begin with. */
        fun quarter(o: Observation): Boolean = o.algo == QUARTERS || (o.untilMs ?: o.atMs) - o.atMs > QUARTER_MS
        private const val QUARTERS = "hc-15min-sum/1"
        private const val ALGO = "hc-raw/1"
        private const val BUCKET_S = 900L
        private const val QUARTER_MS = 900_000L
        private const val PAGE = 5000

        /** The device that took a record and the app that passed it on, as the record itself says. */
        fun sourceOf(r: Record): SourceRef {
            val app = r.metadata.dataOrigin.packageName
            val d = r.metadata.device
            val maker = d?.manufacturer?.trim().orEmpty(); val model = d?.model?.trim().orEmpty()
            val name = (if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model").trim().ifEmpty { null }
            val kind = when (d?.type) {
                Device.TYPE_WATCH -> DeviceKind.WATCH
                Device.TYPE_PHONE -> DeviceKind.PHONE
                Device.TYPE_SCALE -> DeviceKind.SCALE
                Device.TYPE_RING -> DeviceKind.RING
                Device.TYPE_HEAD_MOUNTED -> DeviceKind.HEAD
                Device.TYPE_FITNESS_BAND -> DeviceKind.BAND
                Device.TYPE_CHEST_STRAP -> DeviceKind.CHEST_STRAP
                Device.TYPE_SMART_DISPLAY -> DeviceKind.OTHER
                // Steps Android counts itself come from the system, or from a name made up for this phone.
                else -> if (app == "android" || app.startsWith("com.android.healthconnect.phone")) DeviceKind.PHONE else DeviceKind.UNKNOWN
            }
            return SourceRef(app, name?.take(80), kind)
        }

        /** The kinds of workout a rule can name. Anything else is `other`. */
        fun activity(type: Int): String = when (type) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "running"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "cycling"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "swimming"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "strength"
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
            else -> "other"
        }

        private fun minutes(a: Instant, b: Instant) = Duration.between(a, b).toMillis() / 60_000.0

        val READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val READ_DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
        val READ_ENERGY = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        val READ_EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val READ_HEART_RATE = HealthPermission.getReadPermission(HeartRateRecord::class)
        val READ_RESTING_HEART_RATE = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        val READ_HRV = HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
        val READ_SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)

        val READ_FLOORS = HealthPermission.getReadPermission(FloorsClimbedRecord::class)
        val READ_BREATH = HealthPermission.getReadPermission(RespiratoryRateRecord::class)
        val READ_OXYGEN = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
        val READ_SKIN = HealthPermission.getReadPermission(SkinTemperatureRecord::class)
        val READ_WATER = HealthPermission.getReadPermission(HydrationRecord::class)
        val READ_FOOD = HealthPermission.getReadPermission(NutritionRecord::class)
        val READ_MINDFUL = HealthPermission.getReadPermission(MindfulnessSessionRecord::class)
        val READ_WEIGHT = HealthPermission.getReadPermission(WeightRecord::class)
        val READ_CYCLE = HealthPermission.getReadPermission(MenstruationFlowRecord::class)

        /** Asked for after the first set, when the person wants more. */
        val MORE: Set<String> = setOf(READ_FLOORS, READ_BREATH, READ_OXYGEN, READ_SKIN, READ_WATER, READ_FOOD, READ_MINDFUL)
        /** Each asked for alone, only once the person has turned that signal on. */
        val SENSITIVE: Map<String, String> = mapOf(Signals.WEIGHT.key to READ_WEIGHT, Signals.CYCLE.key to READ_CYCLE)

        /** What the first question asks for, in the person's words. */
        val NAMES: List<Pair<String, String>> = listOf(READ_SLEEP to "Sleep", READ_STEPS to "Steps", READ_HEART_RATE to "Heart rate", READ_RESTING_HEART_RATE to "Resting heart rate", READ_HRV to "Heart rate variability", READ_EXERCISE to "Workouts", READ_DISTANCE to "Distance", READ_ENERGY to "Energy")

        /** Asked for on their own, after the person has seen what the first permissions give. */
        const val IN_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        const val HISTORY = "android.permission.health.READ_HEALTH_DATA_HISTORY"

        /** Asked for together, once. */
        val PERMISSIONS: Set<String> = setOf(
            READ_STEPS, READ_DISTANCE, READ_ENERGY, READ_EXERCISE,
            READ_HEART_RATE, READ_RESTING_HEART_RATE, READ_HRV, READ_SLEEP,
        )
    }
}
