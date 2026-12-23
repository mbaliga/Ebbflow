package ai.ebbflow.rhythm

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

/**
 * One day seen as lines across time: a line for each device showing when it was recording, the settled
 * line under them, and what the phone itself was doing.
 */
data class DayLines(
    val day: LocalDate,
    val span: Span,
    val devices: List<DeviceLine>,
    /** Per signal: who told which stretch, and by which rule. */
    val settled: Map<String, Resolved>,
    val phone: List<PhoneLine>,
) {
    data class DeviceLine(val device: String, val kind: DeviceKind, val apps: Set<String>, val spans: List<Span>)

    /** [looked] is true when any edge comes from a look every quarter of an hour and not from an event. */
    data class PhoneLine(val key: String, val spans: List<Span>, val looked: Boolean)

    /** Stretches in which at least two devices recorded, and stretches of the settled line that nobody told. */
    fun overlaps(): List<Span> {
        val out = mutableListOf<Span>()
        for (i in devices.indices) for (j in i + 1 until devices.size) out += Spans.meet(devices[i].spans, devices[j].spans)
        return Spans.union(out)
    }

    companion object {
        private const val STILL_RECORDING_MS = 30L * 60_000

        /** [rows] are the raw readings around the day. [key] limits the device lines to one signal. */
        fun of(day: LocalDate, zone: ZoneId, rows: List<Observation>, told: List<Resolved>, key: String? = null): DayLines {
            val span = Span(day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            fun inDay(o: Observation): Span? {
                val a = maxOf(o.atMs, span.start); val b = minOf(maxOf(o.untilMs ?: o.atMs, o.atMs + 60_000), span.end)
                return if (b > a) Span(a, b) else null
            }
            val active = rows.activeOnly()
            val devices = active.filter { Resolver.settles(it.key) && SourceRef.of(it).app != PhoneStates.OWN && it.res != Resolution.PERIOD && it.value > 0 && (key == null || Resolver.groupKey(it.key) == Resolver.groupKey(key)) }
                // A reading that only knows its day says nothing about when the device was recording.
                .filter { it.res != Resolution.DAY }
                .groupBy { SourceRef.of(it).deviceId }
                .map { (id, own) ->
                    val refs = own.map { SourceRef.of(it) }.distinct()
                    DeviceLine(id, refs.first().kind, refs.mapTo(sortedSetOf()) { it.app }, Spans.union(own.mapNotNull(::inDay), STILL_RECORDING_MS))
                }.filter { it.spans.isNotEmpty() }
                .sortedWith(compareBy({ SourceRules.DEFAULT_ORDER.indexOf(it.kind) }, { -it.spans.sumOf { s -> s.length } }))
            val phone = PHONE_KEYS.mapNotNull { k ->
                val own = active.filter { it.key == k && it.app == PhoneStates.OWN }
                PhoneLine(k, Spans.union(own.mapNotNull(::inDay)), own.any { it.edgeMs != null }).takeIf { it.spans.isNotEmpty() }
            }
            return DayLines(day, span, devices, told.filter { it.day == day }.associateBy { it.key }, phone)
        }

        val PHONE_KEYS = listOf("phone.screen.minutes", "phone.dark.minutes", "phone.dnd.minutes", "phone.silent.minutes", "phone.vibrate.minutes")
    }
}

/**
 * Where the numbers come from, as part of the graph and the ontology: apps pass on what devices measure,
 * and for each signal a decider settles which device is believed. Following the edges back from a signal
 * leads to the readings behind it.
 */
@Serializable
data class SourceGraph(val nodes: List<Node>, val edges: List<Edge>) {
    @Serializable
    enum class Kind { @SerialName("app") APP, @SerialName("device") DEVICE, @SerialName("decider") DECIDER, @SerialName("signal") SIGNAL }

    @Serializable
    enum class Relation {
        /** An app passed on what a device recorded. */
        @SerialName("delivers") DELIVERS,
        /** A device recorded a signal, or an app counted it itself. */
        @SerialName("measures") MEASURES,
        /** A decider gave a signal its value. */
        @SerialName("settles") SETTLES,
    }

    @Serializable
    data class Node(val id: String, val kind: Kind, @SerialName("device_kind") val deviceKind: DeviceKind? = null, val rule: Rule? = null, val overlap: Overlap? = null)

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Edge(
        val from: String, val to: String, val relation: Relation,
        /** Days this edge was seen on. */
        val days: Int,
        /** For `measures`: the share of the settled days this device led. */
        val led: Double? = null,
        /** For `measures`: the days on which any stretch of this device was used, however short. */
        val used: Int? = null,
        /** For `measures`: why it led, and on how many days for each reason. */
        val why: Map<Why, Int> = emptyMap(),
        @EncodeDefault val algo: String = Resolver.ALGO,
    )

    /** What feeds [signal]: its decider and the devices that measure it, those that led most first. */
    fun behind(signal: String): List<Edge> = edges.filter { it.to == deciderOf(signal) }.sortedByDescending { it.led ?: 0.0 }

    companion object {
        fun deciderOf(signal: String) = "decider:$signal"
        fun appNode(app: String) = "via:$app"

        /** [plain] are signals only one source can tell, as signal to the app that counts it, with its days. */
        fun of(resolved: List<Resolved>, plain: List<Triple<String, String, Int>> = emptyList()): SourceGraph {
            val nodes = LinkedHashMap<String, Node>(); val edges = mutableListOf<Edge>()
            val delivers = HashMap<Pair<String, String>, MutableSet<String>>()
            for ((key, days) in resolved.groupBy { it.key }.toSortedMap()) {
                val decider = deciderOf(key)
                nodes[key] = Node(key, Kind.SIGNAL)
                nodes[decider] = Node(decider, Kind.DECIDER, rule = days.last().rule, overlap = days.last().overlap.takeIf { it != Overlap.LEAD })
                edges += Edge(decider, key, Relation.SETTLES, days.size)
                val seen = HashMap<String, MutableSet<String>>(); val used = HashMap<String, Int>(); val led = HashMap<String, MutableList<Set<Why>>>()
                for (d in days) {
                    (d.parts.map { Triple(it.device, it.app, it.kind) } + d.others.map { Triple(it.device, it.app, it.kind) }).forEach { (device, app, kind) ->
                        nodes.putIfAbsent(device, Node(device, Kind.DEVICE, deviceKind = kind)); nodes.putIfAbsent(appNode(app), Node(appNode(app), Kind.APP))
                        seen.getOrPut(device) { HashSet() } += d.dayText
                        delivers.getOrPut(appNode(app) to device) { HashSet() } += d.dayText
                    }
                    d.parts.map { it.device }.distinct().forEach { used.merge(it, 1, Int::plus) }
                    d.leadDevice?.let { lead -> led.getOrPut(lead) { mutableListOf() } += d.stretches.filter { it.device == lead }.mapTo(HashSet()) { it.why } }
                }
                seen.toSortedMap().forEach { (device, on) ->
                    val whys = led[device].orEmpty()
                    edges += Edge(device, decider, Relation.MEASURES, on.size, led = Math.round(100.0 * whys.size / days.size) / 100.0,
                        used = used[device] ?: 0, why = whys.flatten().groupingBy { it }.eachCount().toSortedMap())
                }
            }
            delivers.toSortedMap(compareBy({ it.first }, { it.second })).forEach { (k, on) -> edges += Edge(k.first, k.second, Relation.DELIVERS, on.size) }
            for ((signal, app, days) in plain) {
                nodes.putIfAbsent(signal, Node(signal, Kind.SIGNAL)); nodes.putIfAbsent(appNode(app), Node(appNode(app), Kind.APP))
                edges += Edge(appNode(app), signal, Relation.MEASURES, days)
            }
            return SourceGraph(nodes.values.toList(), edges)
        }
    }
}

/** What a change to the rules would do to days already recorded, before the person keeps it. */
data class RulesPreview(val key: String, val days: Int, val changed: Int, val before: Double, val after: Double) {
    companion object {
        /** [before] and [after] are the same days settled under the old rules and the new ones. */
        fun compare(before: List<Resolved>, after: List<Resolved>): List<RulesPreview> {
            val then = after.associateBy { it.key to it.dayText }
            return before.groupBy { it.key }.mapNotNull { (key, days) ->
                val pairs = days.map { it.value to (then[key to it.dayText]?.value ?: Double.NaN) }
                val kept = pairs.map { it.second }.filter { !it.isNaN() }
                if (kept.isEmpty()) return@mapNotNull null
                RulesPreview(key, days.size, pairs.count { (a, b) -> b.isNaN() || kotlin.math.abs(a - b) > 0.005 * maxOf(kotlin.math.abs(a), 1.0) },
                    Stats.median(pairs.map { it.first }), Stats.median(kept))
            }.sortedBy { it.key }
        }
    }
}
