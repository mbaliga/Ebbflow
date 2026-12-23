package ai.ebbflow.rhythm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Resolution, coarse never promotes to fine (personal-data-repo spec §2.1, Baseline ARCHITECTURE_V2).
 * `sample` is the spec's finest level (its `shot`), used for readings with their own clock.
 */
@Serializable
enum class Resolution {
    @SerialName("sample") SAMPLE,
    @SerialName("session") SESSION,
    @SerialName("day") DAY,
    @SerialName("period") PERIOD;

    fun canAggregateTo(target: Resolution): Boolean = target.ordinal >= ordinal
}

/** Privacy class on every record (spec §5.1). An app that cannot classify writes [PRIVATE]. */
@Serializable
enum class PrivacyClass {
    @SerialName("open") OPEN,
    @SerialName("private") PRIVATE,
    @SerialName("medical") MEDICAL,
}

/**
 * One reading in the time series: the repo envelope (spec §2) plus a single measured value.
 *
 * Observations are append-only. A correction is a new observation that [supersedes] the old one; a
 * withdrawal sets [retractedAtMs]. Nothing is deleted, and readers filter with [isActive].
 */
@Serializable
data class Observation(
    val id: String,
    val key: String,
    @SerialName("at") val atMs: Long,
    @SerialName("until") val untilMs: Long? = null,
    val value: Double,
    val unit: String,
    val res: Resolution,
    /** Who wrote it: `ebbflow`, `import:healthconnect`, `import:usage`, or another app's id. */
    val src: String,
    val device: String? = null,
    @SerialName("class") val privacy: PrivacyClass = PrivacyClass.PRIVATE,
    /** The algorithm or importer version that produced the value, required on machine records. */
    val algo: String? = null,
    /** The time zone the reading was taken in, so days are the person's days. */
    val zone: String,
    @SerialName("retracted") val retractedAtMs: Long? = null,
    val supersedes: String? = null,
    /** Who withdrew it: [Reconcile.BY_PERSON], or [Reconcile.BY_SOURCE] when the source no longer has it. */
    @SerialName("retracted_by") val retractedBy: String? = null,
    /** The app that passed the reading on, when that is not [src] itself. [device] is then the device that took it. */
    val app: String? = null,
    @SerialName("device_kind") val deviceKind: DeviceKind? = null,
    /** Set when the edges were looked up from time to time and not logged: how far off they may be, in milliseconds. */
    @SerialName("edge_ms") val edgeMs: Long? = null,
) {
    init {
        require(id.isNotBlank()) { "id is required" }
        require(SignalKind.KEY_PATTERN.matches(key)) { "bad key '$key'" }
        require(untilMs == null || untilMs >= atMs) { "until before at for $id" }
        require(!value.isNaN() && !value.isInfinite()) { "value must be finite for $id" }
        require(src.isNotBlank() && zone.isNotBlank())
    }

    val isActive: Boolean get() = retractedAtMs == null

    companion object {
        /**
         * Builds an observation whose id is derived from what it is, so importing the same reading twice
         * gives the same id and the store keeps one copy.
         */
        fun of(
            key: String,
            atMs: Long,
            value: Double,
            unit: String,
            res: Resolution,
            src: String,
            zone: String,
            untilMs: Long? = null,
            device: String? = null,
            privacy: PrivacyClass = PrivacyClass.PRIVATE,
            algo: String? = null,
            app: String? = null,
            deviceKind: DeviceKind? = null,
        ): Observation = Observation(
            id = stableId(src, key, atMs, untilMs, if (app == null) device else "$app>${device.orEmpty()}"),
            key = key, atMs = atMs, untilMs = untilMs, value = value, unit = unit, res = res,
            src = src, device = device, privacy = privacy, algo = algo, zone = zone, app = app, deviceKind = deviceKind,
        )

        fun stableId(src: String, key: String, atMs: Long, untilMs: Long?, device: String?): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$src|$key|$atMs|${untilMs ?: ""}|${device ?: ""}".toByteArray())
            return digest.take(10).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Applies the spec's reading rules: drops retracted records and any record a newer one supersedes. */
fun List<Observation>.activeOnly(): List<Observation> {
    val superseded = mapNotNullTo(HashSet()) { it.supersedes }
    return filter { it.isActive && it.id !in superseded }
}
