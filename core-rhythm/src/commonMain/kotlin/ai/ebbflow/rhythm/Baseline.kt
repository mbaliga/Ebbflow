package ai.ebbflow.rhythm

import kotlin.math.roundToLong
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.TimeZone

/**
 * `baseline/1`: a file that says what "your normal" is, for each signal the person selected.
 *
 * Baseline defines normal; Ebbflow records change over time. A Baseline file is computed from the record
 * (never typed in), dated, and kept: a newer file `supersedes` an older one but the older one stays, so
 * "what was normal in March" is always answerable. Any app that reads the format can draw or compare
 * against it. The full field reference is `docs/BASELINE_FORMAT.md`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BaselineFile(
    @EncodeDefault val schema: String = SCHEMA,
    val id: String,
    /** When it was computed, ISO-8601 with offset. */
    val at: String,
    @EncodeDefault val subject: String = "me",
    @EncodeDefault val src: String = "ebbflow",
    @EncodeDefault val auth: String = "machine",
    @EncodeDefault @SerialName("class") val privacy: PrivacyClass = PrivacyClass.PRIVATE,
    val ver: Version,
    val window: Window,
    @SerialName("min_days") val minDays: Int,
    val supersedes: String? = null,
    val signals: List<SignalNormal>,
) {
    init {
        require(schema == SCHEMA) { "Not a $SCHEMA file: $schema" }
        require(signals.map { it.key }.toSet().size == signals.size) { "Duplicate signal keys" }
    }

    fun signal(key: String): SignalNormal? = signals.firstOrNull { it.key == key }

    /** The same normal without some of its signals. It has another id, because the first was made from all of them and could be worked back. */
    fun without(keys: Collection<String>): BaselineFile = if (signals.none { it.key in keys }) this else signals.filterNot { it.key in keys }.let { copy(signals = it, id = idFor(window.until, it), supersedes = null) }

    /** Whether the id was made from these signals, and not from more that have been taken out since. */
    internal val whole: Boolean get() = id == idFor(window.until, signals)

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    @Serializable
    data class Version(val app: String, val algo: String = ALGO)

    @Serializable
    data class Window(val from: String, val until: String, val days: Int)

    companion object {
        internal fun idFor(until: String, signals: List<SignalNormal>): String = "$until-baseline-" + hex(sha256(signals.joinToString("|") { "${it.key}:${it.n}:${it.center}:${it.spread}" }.encodeToByteArray()), 3)

        const val SCHEMA = "baseline/1"
        const val ALGO = "baseline-community/2"

        val JSON = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false; ignoreUnknownKeys = true }

        fun parse(json: String): BaselineFile = JSON.decodeFromString(serializer(), json)
    }
}

@Serializable
enum class NormalStatus {
    /** Enough days to describe a normal. */
    @SerialName("ok") OK,

    /** Fewer days than `min_days`; the numbers are shown as provisional and never drive a change. */
    @SerialName("too_few_days") TOO_FEW_DAYS,
}

@Serializable
enum class Band { @SerialName("below") BELOW, @SerialName("within") WITHIN, @SerialName("above") ABOVE }

/** One signal's normal: where it usually sits, how much it usually moves, and when in the day and week. */
@Serializable
data class SignalNormal(
    val key: String,
    val label: String,
    val unit: String,
    val category: Category,
    val rollup: DailyRollup,
    val status: NormalStatus,
    /** Days in the window that had a value. */
    val n: Int,
    /** n divided by the window's days. */
    val coverage: Double,
    /** The median day. */
    val center: Double,
    /** The 10th and 90th percentile days: the usual range. */
    val low: Double,
    val high: Double,
    /** Robust spread (1.4826 x MAD), the unit a deviation is counted in. */
    val spread: Double,
    /** Median by weekday, only for weekdays with at least 3 days in the window. */
    val weekday: Map<String, Double> = emptyMap(),
    /** 24 hourly values: share of the day's total for counters, mean level for levels; null = no readings. */
    val hourly: List<Double?> = emptyList(),
    /**
     * For habits, where a day without a reading is a zero: the days in the window it happened on, and the
     * median of those days. "On 9 of 28 days, about 32 min" says more than a median of zero.
     */
    @SerialName("active_days") val activeDays: Int? = null,
    @SerialName("center_active") val centerActive: Double? = null,
    /** Set once the signal has changed device: the device this normal is told in, and since when. */
    val source: String? = null,
    @SerialName("source_since") val sourceSince: String? = null,
) {
    /** A habit that skips many days: how often it happens says more than its usual range. */
    val comesAndGoes: Boolean get() = activeDays != null && n > 0 && activeDays.toDouble() / n < 0.7


    /** How far a day's value sits from the center, in spreads. */
    fun deviation(value: Double): Double = (value - center) / spread

    fun band(value: Double): Band = when {
        value < low -> Band.BELOW
        value > high -> Band.ABOVE
        else -> Band.WITHIN
    }
}

/**
 * The open (Community) calculation of normal. Medians and percentiles over a trailing window, so one odd
 * day cannot move it. No weighting across signals and no causal model here; that is Baseline Advanced,
 * which may add files of its own but never changes these numbers.
 */
class BaselineCalculator(
    private val windowDays: Int = 28,
    private val minDays: Int = 14,
    private val appVersion: String = "ebbflow",
) {
    init {
        require(windowDays >= 7 && minDays in 3..windowDays)
    }

    fun compute(
        observations: List<Observation>,
        selected: Collection<String>,
        until: LocalDate,
        computedAt: Instant,
        zone: TimeZone,
        supersedes: String? = null,
    ): BaselineFile = compute(DayTable.of(observations), observations, selected, until, computedAt, zone, supersedes)

    /** [recent] holds at least the window's readings of the selected signals; only their hours are used. */
    fun compute(
        table: DayTable,
        recent: List<Observation>,
        selected: Collection<String>,
        until: LocalDate,
        computedAt: Instant,
        zone: TimeZone,
        supersedes: String? = null,
    ): BaselineFile {
        val from = until.minusDays(windowDays - 1L)
        val windowed = recent.filter { Series.localDate(it) in from..until }.groupBy { it.key }
        val signals = selected.distinct().sorted().mapNotNull { key ->
            val days = table.comparable(key, until).filterKeys { it in from..until }
            if (days.isEmpty()) return@mapNotNull null
            // The hours of the days that count, moved as those days are when another device told them.
            val raw = table.days(key); val sum = Signals.kindOf(key).rollup == DailyRollup.SUM
            val rows = windowed[key].orEmpty().let { own -> if (table.shifts[key].isNullOrEmpty()) own else own.mapNotNull { o -> val d = Series.localDate(o); val w = days[d]; val r = raw[d]; if (w == null || r == null) null else if (w == r) o else o.copy(value = if (!sum) o.value + w - r else if (r > 0) o.value * w / r else o.value) } }
            normalFor(key, days, Series.hourly(rows, key), table.unit(key))
                .copy(source = table.shifts[key].orEmpty().lastOrNull { it.date <= until }?.to, sourceSince = table.shifts[key].orEmpty().lastOrNull { it.date <= until }?.day)
        }
        val window = BaselineFile.Window(from.toString(), until.toString(), windowDays)
        val at = isoOffset(computedAt, zone)
        return BaselineFile(
            id = BaselineFile.idFor(until.toString(), signals),
            at = at,
            ver = BaselineFile.Version(appVersion),
            window = window,
            minDays = minDays,
            supersedes = supersedes,
            signals = signals,
        )
    }

    private fun normalFor(
        key: String,
        days: Map<LocalDate, Double>,
        hourly: List<Double?>,
        unit: String,
    ): SignalNormal {
        val kind = Signals.kindOf(key, unit)
        val values = days.values.toList()
        val center = Stats.median(values)
        val floor = maxOf(abs(center) * 0.01, 1e-6)
        val active = if (kind.absent == Absent.ZERO) values.filter { it > 0 } else null
        val weekday = days.entries
            .groupBy({ it.key.dayOfWeek }, { it.value })
            .filterValues { it.size >= 3 }
            .entries.sortedBy { it.key.isoDayNumber }
            .map { (dow: DayOfWeek, v) -> dow.name.take(3).lowercase() to round(Stats.median(v)) }
            .toMap()
        return SignalNormal(
            key = key,
            label = kind.label,
            unit = kind.unit.takeIf { it != "value" } ?: unit,
            category = kind.category,
            rollup = kind.rollup,
            status = if (values.size >= minDays) NormalStatus.OK else NormalStatus.TOO_FEW_DAYS,
            n = values.size,
            coverage = round(values.size.toDouble() / windowDays),
            center = round(center),
            low = round(Stats.quantile(values, 0.1)),
            high = round(Stats.quantile(values, 0.9)),
            spread = round(Stats.robustSpread(values, floor)),
            weekday = weekday,
            hourly = if (hourly.all { it == null }) emptyList() else hourly.map { it?.let(::round) },
            activeDays = active?.size,
            centerActive = active?.takeIf { it.isNotEmpty() }?.let { round(Stats.median(it)) },
        )
    }


    private fun abs(x: Double) = kotlin.math.abs(x)

    /** Four significant decimals keeps files readable and diffs stable. */
    private fun round(x: Double): Double = (x * 10_000.0).roundToLong() / 10_000.0
}
