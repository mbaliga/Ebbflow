package ai.ebbflow.rhythm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.datetime.LocalDate
import kotlin.math.roundToLong

/** What kind of thing took a reading. The order here means nothing; [SourceOrder] holds the order. */
@Serializable
enum class DeviceKind {
    @SerialName("chest_strap") CHEST_STRAP,
    @SerialName("watch") WATCH,
    @SerialName("band") BAND,
    @SerialName("ring") RING,
    @SerialName("head") HEAD,
    @SerialName("scale") SCALE,
    @SerialName("phone") PHONE,
    @SerialName("other") OTHER,
    /** The app that wrote the reading did not say. */
    @SerialName("unknown") UNKNOWN,
}

/**
 * Where a reading came from: the [device] that took it and the [app] that passed it on. They are two
 * different things. One watch can arrive through two apps, and one app can pass on two watches.
 */
data class SourceRef(val app: String, val device: String?, val kind: DeviceKind) {
    /** The same for every app that names the same device, so a watch seen twice is still one watch. */
    val deviceId: String = when {
        device != null -> idOf(device)
        kind == DeviceKind.PHONE -> "device:phone"
        else -> "app:$app"
    }
    val id: String get() = "$app>$deviceId"

    companion object {
        /** Ids by device name, made once: a record names the same few devices many thousands of times. */
        @kotlin.concurrent.Volatile private var ids: Map<String, String> = emptyMap()
        private fun idOf(name: String): String = ids[name] ?: ("device:" + plain(name)).also { ids = ids + (name to it) }

        /** `Pixel Watch 3` as `pixel-watch-3`. */
        private fun plain(name: String): String = buildString {
            for (c in name.lowercase()) if (c in 'a'..'z' || c in '0'..'9') append(c) else if (isNotEmpty() && last() != '-') append('-')
        }.trimEnd('-').ifEmpty { "unnamed" }

        fun of(o: Observation) = SourceRef(o.app ?: o.device ?: o.src, o.device.takeIf { o.app != null }, o.deviceKind ?: DeviceKind.UNKNOWN)
    }
}

/** What to do for a measure when two devices recorded the same time. They are never added up. */
@Serializable
enum class Overlap {
    /** One device leads and the others are compared with it. */
    @SerialName("lead") LEAD,
    /** The mean of the devices. Only for levels such as heart rate: an average of two step counts means nothing. */
    @SerialName("average") AVERAGE,
    /** One device still gives the number, and every view shows the others beside it. */
    @SerialName("both") BOTH,
}

/** The person's rule for one measure. Everything is optional; what is not set follows the general order. */
@Serializable
data class MeasureRule(
    /** Who comes first here: device ids or kinds of device (`ring`), best first. */
    val first: List<String> = emptyList(),
    val overlap: Overlap = Overlap.LEAD,
    @SerialName("left_out") val leftOut: Set<String> = emptySet(),
)

/** "From two to three I trust the other one": the person's own word on one stretch of time. */
@Serializable
data class StretchChoice(val from: Long, val until: Long, val device: String, /** Null for every measure. */ val key: String? = null)

/**
 * How sources are weighed against each other. The defaults are meant to be right for most people, so that
 * nobody has to open the settings; everything here can be changed and put back.
 */
@Serializable
data class SourceRules(
    val schema: String = "source-rules/1",
    /** Kinds of device, the one believed first at the start. */
    val order: List<DeviceKind> = DEFAULT_ORDER,
    /** The person's main device, which settles a tie between two of the same kind. */
    val main: String? = null,
    /** The main ones of other kinds: a main phone says nothing about which of two watches leads. */
    val mains: List<String> = emptyList(),
    /** Activity type (`running`, or `any`) to the device that leads while it is under way. */
    val activities: Map<String, String> = emptyMap(),
    /** During a workout, the watch it was started on leads, also when no device is named above. */
    @SerialName("workout_leads") val workoutLeads: Boolean = true,
    val measures: Map<String, MeasureRule> = emptyMap(),
    val stretches: List<StretchChoice> = emptyList(),
    @SerialName("left_out") val leftOut: Set<String> = emptySet(),
) {
    /** Only what is about [devices] and measures that are not [gone]. */
    fun only(devices: Set<String>, gone: (String) -> Boolean): SourceRules = copy(main = main?.takeIf { it in devices }, mains = mains.filter { it in devices }, activities = activities.filterValues { it in devices },
        measures = measures.filterKeys { !gone(it) }.mapValues { (_, m) -> m.copy(first = m.first.filter { it in devices }, leftOut = m.leftOut.filterTo(HashSet()) { it in devices }) },
        stretches = stretches.filter { it.device in devices && it.key?.let(gone) != true }, leftOut = leftOut.filterTo(HashSet()) { it in devices })

    /** These rules with those of a backup beside them. Where both decide the same thing, these win. */
    fun with(old: SourceRules): SourceRules = copy(main = main ?: old.main, mains = if (main == null && mains.isEmpty()) old.mains else mains, activities = old.activities + activities, measures = old.measures + measures, stretches = (stretches + old.stretches).distinct())

    fun isMain(device: String): Boolean = device == main || device in mains
    /** [device] leads among its own kind, the [peers]. What was chosen for another kind stays. */
    fun leading(device: String, peers: Collection<String>): SourceRules = copy(main = device, mains = (mains + listOfNotNull(main)).distinct().filter { it != device && it !in peers })

    fun measure(key: String): MeasureRule = measures[Resolver.groupKey(key)] ?: DEFAULT_MEASURE
    fun isDefaultFor(key: String): Boolean = measure(key) == DEFAULT_MEASURE
    fun leavesOut(key: String, ref: SourceRef): Boolean = ref.deviceId in leftOut || ref.deviceId in measure(key).leftOut

    companion object {
        /** Watch, then ring, then phone. A band is a watch without a face; the rest come between ring and phone. */
        val DEFAULT_ORDER = listOf(DeviceKind.WATCH, DeviceKind.BAND, DeviceKind.RING, DeviceKind.CHEST_STRAP, DeviceKind.HEAD,
            DeviceKind.SCALE, DeviceKind.OTHER, DeviceKind.UNKNOWN, DeviceKind.PHONE)
        private val DEFAULT_MEASURE = MeasureRule()
    }
}

/** Which rule decided a stretch, in the order they are tried. */
@Serializable
enum class Why {
    @SerialName("your_choice") YOUR_CHOICE,
    @SerialName("activity") ACTIVITY,
    @SerialName("measure") MEASURE,
    @SerialName("kind") KIND,
    @SerialName("main") MAIN,
    /** Nobody said which of two like devices leads. It goes to the one worn more lately, until the person says. */
    @SerialName("provisional") PROVISIONAL,
    @SerialName("only_one") ONLY_ONE,
}

/**
 * Puts sources in order for one signal: the measure's own rule, the kind of device, the main device, and
 * last the one that recorded on more of the last [LOOK_BACK] days. It never prefers the higher number, because always
 * taking the larger count would push every total up. The order is worked out from the record up to that
 * day only, so running it again gives the same answer.
 */
class SourceOrder(
    recorded: Map<String, Map<SourceRef, Set<LocalDate>>>,
    val rules: SourceRules = SourceRules(),
) {
    /** Epoch days in order, so counting a month of them is two look-ups. */
    private val recorded = recorded.mapValues { (_, by) -> by.mapValues { (_, days) -> days.map { it.toEpochDays() }.toIntArray().also { it.sort() } } }

    private class Place(val ref: SourceRef, val measure: Int, val kind: Int, val main: Int, val deviceDays: Int, val appDays: Int)

    private fun place(key: String, day: LocalDate, refs: Collection<SourceRef>): List<Place> {
        val from = day.minusDays(LOOK_BACK - 1L)
        val seen = recorded[key].orEmpty()
        val days = refs.associateWith { r -> seen[r]?.let { at(it, day.toEpochDays() + 1) - at(it, from.toEpochDays()) } ?: 0 }
        val deviceDays = refs.groupBy { it.deviceId }.mapValues { (_, rs) -> rs.maxOf { days.getValue(it) } }
        val first = rules.measure(key).first
        fun at(i: Int) = if (i < 0) Int.MAX_VALUE else i
        return refs.distinct().map { r ->
            Place(r, at(first.indexOfFirst { it == r.deviceId || it == r.kind.name.lowercase() }), at(rules.order.indexOf(r.kind)),
                if (rules.isMain(r.deviceId)) 0 else 1, deviceDays.getValue(r.deviceId), days.getValue(r))
        }.sortedWith(compareBy<Place>({ it.measure }, { it.kind }, { it.main }, { -it.deviceDays }, { it.ref.deviceId }, { -it.appDays }, { it.ref.app }))
    }

    /** How many of [days] come before [day]. */
    private fun at(days: IntArray, day: Int): Int { var a = 0; var b = days.size; while (a < b) { val m = (a + b) ushr 1; if (days[m] < day) a = m + 1 else b = m }; return a }

    fun rank(key: String, day: LocalDate, refs: Collection<SourceRef>): List<SourceRef> = place(key, day, refs).map { it.ref }

    /** Why [ref] comes before the [others] that recorded the same time. */
    fun why(key: String, day: LocalDate, ref: SourceRef, others: Collection<SourceRef>): Why {
        val rivals = others.filter { it.deviceId != ref.deviceId }
        if (rivals.isEmpty()) return Why.ONLY_ONE
        val placed = place(key, day, rivals + ref)
        val me = placed.first { it.ref == ref }; val next = placed.first { it.ref.deviceId != ref.deviceId }
        return when {
            me.measure != next.measure -> Why.MEASURE
            me.kind != next.kind -> Why.KIND
            me.main != next.main -> Why.MAIN
            else -> Why.PROVISIONAL
        }
    }

    companion object {
        const val LOOK_BACK = 28

        fun of(observations: List<Observation>, rules: SourceRules = SourceRules()): SourceOrder = SourceOrder(
            observations.activeOnly().groupBy { Resolver.groupKey(it.key) }.mapValues { (_, rows) ->
                rows.groupBy { SourceRef.of(it) }.mapValues { (_, r) -> r.mapTo(HashSet()) { Series.localDate(it) } }
            }, rules,
        )
    }
}

/**
 * The day a signal began to be told by another device, and how the two compare.
 *
 * Two watches never count alike. Without this, putting on a new one would look like a change in the
 * person, and would bend their normal.
 */
@Serializable
data class SourceShift(
    val key: String,
    /** The first day the new device tells the signal. */
    val day: String,
    val from: String,
    val to: String,
    /** Days on which both recorded at the same time. */
    val compared: Int,
    /** New device divided by old (amounts), or new minus old (levels). Null when they never overlapped enough. */
    val offset: Double? = null,
) {
    val date: LocalDate get() = LocalDate.parse(day)
}

object SourceShifts {
    /** Fewer days than this and the difference between two devices is a guess. */
    const val MIN_COMPARED = 5
    private const val MIN_SHARED_MIN = 60.0

    /** Signals where a device's own bias is big enough to pass for a change. */
    fun watched(key: String): Boolean = key in setOf("steps", "distance", "energy.active", "hr", "hr.resting", "hrv.rmssd", "hrv.sdnn", "spo2", "breath.rate", "skin.temp",
        "sleep.minutes", "sleep.midpoint", "sleep.deep.minutes", "sleep.rem.minutes", "sleep.awake.minutes")

    fun find(key: String, days: List<Resolved>): List<SourceShift> {
        if (!watched(key)) return emptyList()
        val list = days.filter { it.leadDevice != null }.sortedBy { it.day }
        var current = list.firstOrNull()?.leadDevice ?: return emptyList()
        val out = mutableListOf<SourceShift>()
        for ((i, d) in list.withIndex()) {
            val next = d.leadDevice!!
            if (next == current) continue
            // A phone filling in for one forgotten day is not a new era. Five of the next seven days are.
            val week = list.subList(i, minOf(i + 7, list.size))
            if (week.count { it.leadDevice == next } < 5) continue
            val (n, offset) = compare(key, current, next, list)
            out += SourceShift(key, d.day.toString(), current, next, n, offset)
            current = next
        }
        return out
    }

    fun compare(key: String, old: String, new: String, days: List<Resolved>): Pair<Int, Double?> {
        val ratio = Signals.kindOf(key).rollup == DailyRollup.SUM
        val each = days.mapNotNull { d ->
            val (sign, o) = when (d.leadDevice) {
                old -> 1 to d.others.firstOrNull { it.device == new }
                new -> -1 to d.others.firstOrNull { it.device == old }
                else -> 0 to null
            }
            if (o == null || o.sharedMin < MIN_SHARED_MIN) return@mapNotNull null
            if (ratio) {
                // Whole days, not the shared minutes: what a phone misses is what it lay on the desk for.
                val theirs = o.whole ?: o.theirs; val ours = if (o.whole != null) d.value else o.ours
                if (ours <= 0 || theirs <= 0) null else sign * kotlin.math.ln(theirs / ours)
            } else sign * (o.theirs - o.ours)
        }
        if (each.size < MIN_COMPARED) return each.size to null
        val mid = Stats.median(each)
        return each.size to ((if (ratio) kotlin.math.exp(mid) else mid) * 1000).roundToLong() / 1000.0
    }
}
