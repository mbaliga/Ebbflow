package ai.ebbflow.rhythm

import kotlinx.datetime.offsetAt
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** What the phone said about itself, from Usage Access: exact, and kept by Android for a few days. */
data class ScreenEvent(val atMs: Long, val type: Type, /** Only on [Type.THEME]. */ val dark: Boolean? = null) {
    enum class Type { ON, OFF, UNLOCK, THEME, SHUTDOWN, STARTUP }
}

/**
 * The state of the phone at one moment, looked up by Ebbflow because Android keeps no history of it.
 * [seen] is true when a change woke Ebbflow up, so the moment is right to within seconds; otherwise it is
 * a look taken every quarter of an hour or so, and the change happened some time since the look before.
 */
data class StateLook(val atMs: Long, val sound: Sound, val doNotDisturb: Boolean, val dark: Boolean?, val seen: Boolean = false) {
    enum class Sound { SILENT, VIBRATE, RING }
}

/**
 * Ebbflow as a source of its own: turns what the phone says about itself into readings.
 *
 * Only whole clock hours are written, cut at the hour, so a state that is still going is never written
 * twice. Stretches whose edges come from looks and not from an event say how far off they may be
 * ([Observation.edgeMs]), so a view can draw them as looked up and not as known.
 */
object PhoneStates {
    /** From Android's own log of what the screen and the theme did. */
    const val SRC = "import:phone"
    /** From Ebbflow's looks at what Android keeps no log of. */
    const val SRC_LOOKS = "import:phone-looks"
    const val ALGO = "phone-state/1"
    private const val HOUR = 3_600_000L
    /** Longer without a look than this and nobody knows what the phone did. */
    private const val MAX_GAP_MS = 3 * HOUR

    fun screen(events: List<ScreenEvent>, from: Long, to: Long, zone: String): List<Observation> {
        val out = mutableListOf<Observation>()
        onSpans(events, to).forEach { s -> inWindow(s, from, to)?.let { out += pieces(Signals.PHONE_SCREEN, it, zone, null) } }
        events.filter { it.type == ScreenEvent.Type.UNLOCK && it.atMs in from until to }.distinctBy { it.atMs }.forEach { e ->
            out += Observation.of(Signals.PHONE_UNLOCKS.key, e.atMs, 1.0, "count", Resolution.SAMPLE, SRC, zone, algo = ALGO, app = OWN, deviceKind = DeviceKind.PHONE)
        }
        return out
    }

    /** A state whose start and end are known to the second, such as Focus on an iPhone. */
    fun spans(kind: SignalKind, on: List<Span>, from: Long, to: Long, zone: String): List<Observation> =
        Spans.union(on).mapNotNull { inWindow(it, from, to) }.flatMap { pieces(kind, it, zone, null) }

    /** Stretches with the screen on. A shutdown ends one; what was open when the phone lost power is dropped. */
    fun onSpans(events: List<ScreenEvent>, to: Long): List<Span> {
        val out = mutableListOf<Span>(); var since: Long? = null
        for (e in events.filter { it.atMs < to }.sortedBy { it.atMs }) when (e.type) {
            ScreenEvent.Type.ON -> if (since == null) since = e.atMs
            ScreenEvent.Type.OFF, ScreenEvent.Type.SHUTDOWN -> { since?.let { if (e.atMs > it) out += Span(it, e.atMs) }; since = null }
            ScreenEvent.Type.STARTUP -> since = null
            else -> {}
        }
        since?.let { if (to > it) out += Span(it, to) }
        return out
    }

    /** Dark theme from the phone's own log of theme changes. Before the first change the theme is unknown. */
    fun theme(events: List<ScreenEvent>, from: Long, to: Long, zone: String): List<Observation> {
        val changes = events.filter { it.type == ScreenEvent.Type.THEME && it.dark != null && it.atMs < to }.sortedBy { it.atMs }
        return changes.withIndex().filter { it.value.dark == true }.mapNotNull { (i, e) -> inWindow(Span(e.atMs, changes.getOrNull(i + 1)?.atMs ?: to), from, to) }
            .let { Spans.union(it) }.flatMap { pieces(Signals.PHONE_DARK, it, zone, null) }
    }

    /** Sound mode, Do Not Disturb and, where the log has nothing, dark theme, from looks. */
    fun looks(looks: List<StateLook>, from: Long, to: Long, zone: String): List<Observation> {
        val states: List<Pair<SignalKind, (StateLook) -> Boolean>> = listOf(
            Signals.PHONE_SILENT to { l -> l.sound == StateLook.Sound.SILENT },
            Signals.PHONE_VIBRATE to { l -> l.sound == StateLook.Sound.VIBRATE },
            Signals.PHONE_DND to { l -> l.doNotDisturb },
            Signals.PHONE_DARK to { l -> l.dark == true },
        )
        val list = looks.sortedBy { it.atMs }
        return states.flatMap { (kind, on) ->
            val spans = mutableListOf<Pair<Span, Long>>()
            for ((a, b) in list.zipWithNext()) {
                if (b.atMs - a.atMs > MAX_GAP_MS || (!on(a) && !on(b))) continue
                // A change between two looks happened somewhere in between: the middle is off by half at most.
                val edge = if (on(a) == on(b)) 0L else if (b.seen) 0L else (b.atMs - a.atMs) / 2
                val span = when { on(a) && on(b) -> Span(a.atMs, b.atMs); on(a) -> Span(a.atMs, b.atMs - edge); b.seen -> continue; else -> Span(b.atMs - edge, b.atMs) }
                val last = spans.lastOrNull()
                if (last != null && last.first.end == span.start) spans[spans.lastIndex] = Span(last.first.start, span.end) to maxOf(last.second, edge) else spans += span to edge
            }
            spans.mapNotNull { (s, edge) -> inWindow(s, from, to)?.let { it to edge } }.flatMap { (s, edge) -> pieces(kind, s, zone, edge, SRC_LOOKS) }
        }
    }

    /**
     * The longest stretch without the screen that ended on [day], from six the evening before. A glance at
     * the clock under a minute does not end it. Known only once the day's morning is over.
     */
    fun rest(on: List<Span>, day: LocalDate, zone: TimeZone): Observation? {
        val from = day.minusDays(1).atMs(18, 0, zone)
        val to = day.atMs(14, 0, zone)
        val used = Spans.union(on.filter { it.end > from && it.start < to && it.length >= 60_000 })
        if (used.size < 2) return null
        val longest = used.zipWithNext { a, b -> Span(a.end, b.start) }.filter { localDay(it.end, zone) == day }.maxByOrNull { it.length } ?: return null
        if (longest.length < HOUR) return null
        return Observation.of(Signals.PHONE_REST.key, longest.end, longest.length / 60_000.0, "min", Resolution.DAY, SRC, zone.id, algo = ALGO, app = OWN, deviceKind = DeviceKind.PHONE)
    }

    private fun inWindow(s: Span, from: Long, to: Long): Span? {
        val a = maxOf(s.start, from); val b = minOf(s.end, to)
        return if (b > a) Span(a, b) else null
    }

    private fun pieces(kind: SignalKind, s: Span, zone: String, edgeMs: Long?, src: String = SRC): List<Observation> = buildList {
        var t = s.start; val z = TimeZone.of(zone)
        while (t < s.end) {
            // By the clock on the wall: in India, or Nepal, an hour doesn't start when it does in London.
            val shift = z.offsetAt(kotlinx.datetime.Instant.fromEpochMilliseconds(t)).totalSeconds * 1000L
            val end = minOf(s.end, ((t + shift).floorDiv(HOUR) + 1) * HOUR - shift)
            add(Observation.of(kind.key, t, (end - t) / 60_000.0, "min", Resolution.SAMPLE, src, zone, untilMs = end, algo = ALGO, app = OWN, deviceKind = DeviceKind.PHONE).copy(edgeMs = edgeMs))
            t = end
        }
    }

    const val OWN = "ebbflow"
}
