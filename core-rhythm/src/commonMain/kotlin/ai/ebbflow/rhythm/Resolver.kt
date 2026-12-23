package ai.ebbflow.rhythm

import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs

/** How sure a day's value is, given what its sources said. */
@Serializable
enum class Certainty {
    /** Two devices recorded the same stretch and agree. */
    @SerialName("agreed") AGREED,
    /** Only one device recorded it, so nothing could be checked. */
    @SerialName("one_source") ONE_SOURCE,
    /** Part of it had to be worked out from a total that spans more time than was needed. */
    @SerialName("estimated") ESTIMATED,
    /** Devices recorded the same stretch and differ by a lot. */
    @SerialName("disputed") DISPUTED,
}

/** The ways a value is settled. Each kind of signal has one. */
@Serializable
enum class Rule(val title: String, val says: String) {
    @SerialName("time_slices") TIME_SLICES("Time slices",
        "The day is cut where devices start and stop. Each stretch is counted by one device and stretches are never added on top of each other."),
    @SerialName("one_sensor") ONE_SENSOR("One sensor at a time",
        "Each stretch comes from one sensor. Another one steps in only when the first has been silent for half an hour."),
    @SerialName("whole_night") WHOLE_NIGHT("Whole night",
        "A night is told by one device. A second one adds only the hours after the first had stopped."),
    @SerialName("whole_workout") WHOLE_WORKOUT("Whole workout",
        "Recordings that overlap are one workout, told by one device."),
    @SerialName("whole_day") WHOLE_DAY("One device a day",
        "The day's value comes from one device."),
}

/**
 * One day of one signal, settled: the value, who it came from, who else had something to say, and the
 * rule that decided. It is worked out from the readings and can always be worked out again; the readings
 * themselves are never changed by it.
 */
@Serializable
data class Resolved(
    val key: String,
    @SerialName("day") val dayText: String,
    val value: Double,
    val unit: String,
    val certainty: Certainty,
    val rule: Rule,
    /** The devices the value was taken from. */
    val parts: List<Part>,
    /** The devices that recorded too and were not used, and how they compare. */
    val others: List<Other> = emptyList(),
    /** Set when two devices counted alike but at different times: one clock is probably wrong. */
    val clocks: Boolean = false,
    /** Who told which stretch, and the rule that decided it. This is the line the timeline draws. */
    val stretches: List<Stretch> = emptyList(),
    val overlap: Overlap = Overlap.LEAD,
    /** The settled value hour by hour, midnight first: amounts in each hour, or the mean level. Empty when the signal has no hours. */
    val hours: List<Double?> = emptyList(),
    val algo: String = Resolver.ALGO,
) {
    @Serializable
    data class Part(val device: String, val app: String, val kind: DeviceKind, val minutes: Double, val value: Double, val estimated: Boolean = false)

    @Serializable
    data class Other(
        val device: String, val app: String, val kind: DeviceKind,
        /** Minutes both recorded, and what each made of them. */
        @SerialName("shared_min") val sharedMin: Double, val theirs: Double, val ours: Double,
        /** The same readings again: the same device, or a copy, through another app. It proves nothing. */
        val copy: Boolean = false,
    )

    @Serializable
    data class Stretch(val at: Long, val until: Long, val device: String, val why: Why)

    val day: LocalDate get() = LocalDate.parse(dayText)
    val provisional: Boolean get() = stretches.any { it.why == Why.PROVISIONAL }

    /** The settled hours as readings, for the hours of the day in a normal and for "by this time" comparisons. */
    fun hourly(zone: TimeZone): List<Observation> = hours.withIndex().mapNotNull { (h, v) ->
        val at = day.atMs(h, 0, zone)
        v?.let { Observation("$key@$dayText@$h", key, at, value = it, unit = unit, res = Resolution.SAMPLE, src = Resolver.SRC, algo = algo, zone = zone.id) }
    }

    /** The device that told most of the day. */
    val leadDevice: String? get() = parts.groupBy { it.device }.maxByOrNull { (_, p) -> p.sumOf { it.minutes } + p.sumOf { it.value } * 1e-9 }?.key

    /** Why the day has this value, in plain sentences. [name] turns a device id into words. */
    fun explain(name: (String) -> String, format: (Double) -> String): List<String> = buildList {
        val byDevice = parts.groupBy { it.device }.mapValues { (_, p) -> p.sumOf { it.value } }.entries.sortedByDescending { it.value }
        val whole = Signals.kindOf(key).rollup == DailyRollup.SUM && byDevice.size > 1
        if (byDevice.size == 1) add("From ${name(byDevice.first().key)}.")
        else if (whole) add(byDevice.joinToString(", ", postfix = ".") { (d, v) -> "${format(v)} from ${name(d)}" }.replaceFirstChar(Char::uppercase))
        else add("From ${byDevice.joinToString(" and ") { name(it.key) }}, one at a time.")
        others.filter { it.copy }.forEach { add("${name(it.device).replaceFirstChar(Char::uppercase)} arrived a second time through another app and was left out.") }
        others.filter { !it.copy }.forEach {
            add("In the same time, ${name(it.device)} had ${format(it.theirs)} where ${format(it.ours)} was used." + if (overlap == Overlap.AVERAGE) "" else " It was not added.")
        }
        if (parts.any { it.estimated }) add("Part of this is worked out from a longer total.")
        stretches.groupBy { it.device }.forEach { (d, s) ->
            s.map { it.why }.distinct().filter { it != Why.ONLY_ONE }.forEach { add("${name(d).replaceFirstChar(Char::uppercase)} led because ${it.says}.") }
        }
        if (overlap == Overlap.AVERAGE && others.any { !it.copy }) add("Where they overlap, the value is their average, as you asked.")
        if (clocks) add("Two devices counted about the same at different times, so one clock may be wrong.")
    }
}

/**
 * Settles what several devices say about the same time, stretch by stretch and never for a whole day.
 *
 * Every reading is kept with its source. Where one device recorded, it is used: a watch worn until noon and
 * another after it simply follow each other. Where several did, the first rule that applies decides: the
 * person's own choice for that stretch, then the watch a workout was started on, then the person's rule for
 * the measure, then the order of kinds, then their main device ([Why]). The others are compared with it
 * and never added to it. Where none did, there is a gap and not a zero.
 */
class Resolver(private val order: SourceOrder) {
    /** A stretch of the day and the reading that settled it. */
    data class Piece(val span: Span, val value: Double, val ref: SourceRef, val zone: String, val estimated: Boolean = false, val why: Why? = null)

    /** A resolved day with the stretches behind it. */
    data class Told(val resolved: Resolved, val pieces: List<Piece>)

    /** The settled values of [day] for every signal in [rows]. [rows] should reach a day either side of it. */
    fun day(rows: List<Observation>, day: LocalDate): List<Told> {
        val groups = rows.activeOnly().filterNot { order.rules.leavesOut(it.key, SourceRef.of(it)) }.groupBy { groupKey(it.key) }
        val windows = windows(groups["exercise.minutes"].orEmpty(), day)
        return groups.flatMap { (key, own) ->
            val first = windows.filter { it.key == null || groupKey(it.key) == key }
            when (ruleOf(key)) {
                Rule.TIME_SLICES -> listOfNotNull(slices(key, own, day, first))
                Rule.ONE_SENSOR -> listOfNotNull(sensor(key, own, day, first))
                Rule.WHOLE_WORKOUT -> listOfNotNull(workouts(key, own, day))
                Rule.WHOLE_DAY -> listOfNotNull(wholeDay(key, own, day))
                Rule.WHOLE_NIGHT -> night(own, day)
            }
        }
    }

    /** A stretch in which one device goes first whatever the order says. */
    private data class Window(val span: Span, val device: String, val why: Why, val key: String? = null)

    /** The person's own stretches first, the newest word before older ones, then workouts under way. */
    private fun windows(workouts: List<Observation>, day: LocalDate): List<Window> {
        val rules = order.rules
        val own = rules.stretches.reversed().filter { it.until > it.from }.map { Window(Span(it.from, it.until), it.device, Why.YOUR_CHOICE, it.key) }
        val during = grouped(workouts.filter { (it.untilMs ?: it.atMs) > it.atMs }) { Span(it.atMs, it.untilMs!!) }.mapNotNull { g ->
            val refs = g.map { SourceRef.of(it) }.distinct()
            // A phone that logged the run may have been in a bag; what is worn goes on leading.
            val started = order.rank("exercise.minutes", day, refs).firstOrNull { it.kind in WORN }?.deviceId
            val device = named(g) ?: started.takeIf { rules.workoutLeads } ?: return@mapNotNull null
            val told = g.filter { SourceRef.of(it).deviceId == device }.ifEmpty { g }
            Window(Span(told.minOf { it.atMs }, told.maxOf { it.untilMs!! }), device, Why.ACTIVITY)
        }
        return own + during
    }

    /** The device the person named for this kind of workout, if any. */
    private fun named(workout: List<Observation>): String? =
        workout.firstNotNullOfOrNull { order.rules.activities[activityOf(it.key)] } ?: order.rules.activities[ANY]

    /** Every day that has a reading. For tests and small records; the app goes day by day. */
    fun all(rows: List<Observation>): List<Told> {
        val byDay = rows.groupBy { Series.localDate(it) }
        val days = byDay.keys + byDay.keys.map { it.plusDays(1) } // a night's rows can start the day before
        return days.sorted().flatMap { d -> day(listOf(d.minusDays(2), d.minusDays(1), d, d.plusDays(1)).flatMap { byDay[it].orEmpty() }, d) }
    }

    // Amounts: steps, distance, energy.

    private fun slices(key: String, rows: List<Observation>, day: LocalDate, windows: List<Window>): Told? {
        val bySource = rows.groupBy { SourceRef.of(it) }
        val laid = bySource.mapValues { (ref, own) -> layOwn(ref, own) }
        val taken = Claims()
        val ranked = order.rank(key, day, bySource.keys)
        fun claim(own: List<Piece>) {
            for (p in own) lay(taken, p)
            // A watch that is silent for a few minutes is still on the wrist: its silence is a count of none.
            // It also keeps two devices from trading places every few minutes.
            for ((a, b) in own.zipWithNext()) if (b.span.start - a.span.end in 1..STILL_ON_MS) {
                free(taken, Span(a.span.end, b.span.start)).forEach { taken.put(Claim(Piece(it, 0.0, a.ref, a.zone, why = a.why), quiet = true)) }
            }
        }
        for (w in windows) for (ref in ranked) if (ref.deviceId == w.device) claim(laid.getValue(ref).mapNotNull { cut(it, w.span, w.why) })
        for (ref in ranked) claim(laid.getValue(ref))
        val on = laid.mapValues { (_, own) -> Spans.union(own.map { it.span }, STILL_ON_MS) }
        for (c in taken.values.toList()) if (c.piece.why == null) {
            val p = c.piece
            taken.put(c.copy(piece = p.copy(why = order.why(key, day, p.ref, on.filterValues { Spans.meet(it, listOf(p.span)).isNotEmpty() }.keys))))
        }
        val used = taken.values.filter { !it.quiet && dayOf(it.piece) == day }.map { it.piece }
        if (used.isEmpty()) {
            val zero = rows.firstOrNull { Series.localDate(it) == day } ?: return null
            return told(key, day, listOf(Piece(Span(zero.atMs, zero.untilMs ?: zero.atMs), 0.0, SourceRef.of(zero), zero.zone)), emptyList(), Rule.TIME_SLICES, zero.unit)
        }
        val copies = copies(ranked, bySource)
        val claims = taken.values.filter { dayOf(it.piece) == day }
        val others = laid.filterKeys { ref -> ref !in used.mapTo(HashSet()) { it.ref } || used.any { it.ref.deviceId != ref.deviceId } }.mapNotNull { (ref, own) ->
            val mine = own.filter { dayOf(it) == day }
            if (mine.isEmpty()) return@mapNotNull null
            val notMine = claims.filter { it.piece.ref != ref }
            val on = Spans.union(mine.map { it.span }, STILL_ON_MS)
            val shared = Spans.meet(on, Spans.union(notMine.map { it.piece.span }))
            if (shared.isEmpty()) return@mapNotNull null
            val same = ref in copies || notMine.filter { c -> shared.any { it.overlaps(c.piece.span) } }.all { it.piece.ref.deviceId == ref.deviceId }
            Resolved.Other(ref.deviceId, ref.app, ref.kind, minutes(shared), inside(mine, shared), inside(notMine.map { it.piece }, shared), same)
        }
        // Each counted about as much, yet hardly ever at the same time: the walks are the same and a clock is off.
        val totals = laid.filterKeys { it !in copies }.entries.groupBy({ it.key.deviceId }, { e -> e.value.filter { dayOf(it) == day } })
            .mapValues { (_, l) -> l.maxOf { ps -> ps.sumOf { it.value } } }.filterValues { it > 0 }
        val total = used.sumOf { it.value }
        val clocks = totals.size >= 2 && totals.values.sortedDescending().let { (a, b) -> b > 0.8 * a && total > 1.6 * a }
        return told(key, day, used, others, Rule.TIME_SLICES, rows.first().unit, clocks)
    }

    private data class Claim(val piece: Piece, val quiet: Boolean = false)

    /** Claims in the order they start; one that starts where another does takes its place. */
    private class Claims {
        val values = ArrayList<Claim>()
        /** Where the first claim that starts at or after [ms] is. */
        fun at(ms: Long): Int { var a = 0; var b = values.size; while (a < b) { val m = (a + b) ushr 1; if (values[m].piece.span.start < ms) a = m + 1 else b = m }; return a }
        fun put(c: Claim) { val i = at(c.piece.span.start); if (i < values.size && values[i].piece.span.start == c.piece.span.start) values[i] = c else values.add(i, c) }
    }

    /** One source's own rows, disjoint: apps sometimes write a total on top of the minutes it is made of. */
    private fun layOwn(ref: SourceRef, rows: List<Observation>): List<Piece> {
        val own = Claims()
        rows.filter { it.value > 0 }.sortedWith(compareBy({ (it.untilMs ?: it.atMs) - it.atMs }, { it.atMs }, { it.id }))
            .forEach { o -> lay(own, Piece(Span(o.atMs, maxOf(o.untilMs ?: o.atMs, o.atMs + 1)), o.value, ref, o.zone)) }
        return own.values.map { it.piece }
    }

    /**
     * Gives [p] the time nobody has claimed yet. When part of it is claimed, what is left of its amount is
     * its total less what was already counted in that time. That is closer than splitting by the clock,
     * because walking comes in bursts. A small remainder is two devices counting differently, and is dropped.
     */
    private fun lay(taken: Claims, p: Piece) {
        val hit = overlapping(taken, p.span)
        if (hit.isEmpty()) { taken.put(Claim(p)); return }
        val open = free(taken, p.span)
        if (open.isEmpty()) return
        val counted = hit.filter { !it.quiet }.sumOf { c -> c.piece.value * share(c.piece.span, p.span) }
        val left = (p.value - counted).coerceIn(0.0, p.value)
        if (left <= SAME_COUNT * p.value) return
        val length = open.sumOf { it.length }.toDouble()
        open.forEach { s -> taken.put(Claim(p.copy(span = s, value = left * s.length / length, estimated = counted > 0 || length < p.span.length * 0.98))) }
    }

    /** The part of [p] inside [w], with its share of the amount. */
    private fun cut(p: Piece, w: Span, why: Why): Piece? {
        val s = maxOf(p.span.start, w.start); val e = minOf(p.span.end, w.end)
        if (e <= s) return null
        val share = (e - s).toDouble() / p.span.length
        return p.copy(span = Span(s, e), value = p.value * share, estimated = p.estimated || share < 0.98, why = why)
    }

    private fun overlapping(taken: Claims, s: Span): List<Claim> {
        val from = taken.at(s.start + 1); val first = taken.values.getOrNull(from - 1)?.takeIf { it.piece.span.end > s.start }
        return listOfNotNull(first) + taken.values.subList(from, maxOf(from, taken.at(s.end)))
    }

    private fun free(taken: Claims, s: Span): List<Span> {
        val out = mutableListOf<Span>(); var at = s.start
        for (c in overlapping(taken, s)) { if (c.piece.span.start > at) out += Span(at, c.piece.span.start); at = maxOf(at, c.piece.span.end) }
        if (at < s.end) out += Span(at, s.end)
        return out
    }

    // Levels: heart rate through the day.

    private fun sensor(key: String, rows: List<Observation>, day: LocalDate, windows: List<Window>): Told? {
        val today = rows.filter { Series.localDate(it) == day }
        if (today.isEmpty()) return null
        val bySource = today.groupBy { SourceRef.of(it) }
        fun span(o: Observation) = Span(o.atMs, maxOf(o.untilMs ?: o.atMs, o.atMs + 1))
        val ranked = order.rank(key, day, bySource.keys)
        val copies = copies(ranked, bySource)
        val average = order.rules.measure(key).overlap == Overlap.AVERAGE
        val on = bySource.mapValues { (_, own) -> Spans.union(own.map(::span), SENSOR_GAP_MS) }
        var held = emptyList<Span>()
        val led = mutableListOf<Piece>()
        fun claim(ref: SourceRef, own: List<Observation>, why: Why?) {
            val mine = own.filter { o -> held.none { it.overlaps(span(o)) } }
            for (o in mine) {
                val rivals = on.filter { (r, spans) -> r != ref && Spans.meet(spans, listOf(span(o))).isNotEmpty() }.keys
                led += Piece(span(o), o.value, ref, o.zone, why = why ?: order.why(key, day, ref, rivals))
            }
            held = Spans.union(held + Spans.union(mine.map(::span), SENSOR_GAP_MS))
        }
        for (w in windows) for (ref in ranked) if (ref.deviceId == w.device) claim(ref, bySource.getValue(ref).filter { span(it).overlaps(w.span) }, w.why)
        for (ref in ranked) claim(ref, bySource.getValue(ref), null)
        val others = bySource.mapNotNull { (ref, own) ->
            val theirs = led.filter { it.ref != ref }
            val shared = own.filter { o -> theirs.any { it.span.overlaps(span(o)) } }
            val ours = theirs.filter { p -> shared.any { span(it).overlaps(p.span) } }
            if (shared.isEmpty() || ours.isEmpty()) null
            else Resolved.Other(ref.deviceId, ref.app, ref.kind, minutes(Spans.meet(Spans.union(shared.map(::span), SENSOR_GAP_MS), Spans.union(ours.map { it.span }, SENSOR_GAP_MS))),
                shared.map { it.value }.average(), ours.map { it.value }.average(), ref in copies || ours.all { it.ref.deviceId == ref.deviceId })
        }
        val pieces = if (!average) led else led.map { p ->
            // Each device counts once, and a copy of the same readings does not count at all.
            val also = bySource.filterKeys { it !in copies && it.deviceId != p.ref.deviceId }.entries.groupBy { it.key.deviceId }.values.mapNotNull { same ->
                same.first().value.filter { span(it).overlaps(p.span) }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
            }
            p.copy(value = (also + p.value).average())
        }
        return told(key, day, pieces.sortedBy { it.span.start }, others, Rule.ONE_SENSOR, today.first().unit)
    }

    private fun wholeDay(key: String, rows: List<Observation>, day: LocalDate): Told? {
        val bySource = rows.filter { Series.localDate(it) == day }.groupBy { SourceRef.of(it) }
        if (bySource.isEmpty()) return null
        fun of(own: List<Observation>) = Series.daily(own, key).values.first()
        val ref = order.rank(key, day, bySource.keys).first()
        val own = bySource.getValue(ref); val lead = of(own)
        val copies = copies(order.rank(key, day, bySource.keys), bySource, atLeast = 1)
        val value = if (order.rules.measure(key).overlap != Overlap.AVERAGE || ruleOf(key) != Rule.WHOLE_DAY) lead
        else bySource.filterKeys { it !in copies }.entries.groupBy { it.key.deviceId }.values.map { of(it.first().value) }.average()
        val others = bySource.filterKeys { it != ref }.map { (r, o) -> Resolved.Other(r.deviceId, r.app, r.kind, DAY_MIN, of(o), lead, r.deviceId == ref.deviceId || r in copies) }
        val at = own.maxBy { it.atMs }
        return told(key, day, listOf(Piece(Span(at.atMs, at.untilMs ?: at.atMs), value, ref, at.zone, why = order.why(key, day, ref, bySource.keys))), others, Rule.WHOLE_DAY, at.unit, value = value)
    }

    // Workouts and nights: whole, from one device.

    private fun workouts(key: String, rows: List<Observation>, day: LocalDate): Told? {
        val groups = grouped(rows.filter { (it.untilMs ?: it.atMs) > it.atMs }) { Span(it.atMs, it.untilMs!!) }.filter { g -> Series.localDate(g.minBy { it.atMs }) == day }
        if (groups.isEmpty()) {
            val zero = rows.firstOrNull { Series.localDate(it) == day } ?: return null
            return wholeDay(key, rows, day).takeIf { zero.untilMs == null }
        }
        val pieces = mutableListOf<Piece>(); val others = mutableListOf<Resolved.Other>()
        for (g in groups) {
            val bySource = g.groupBy { SourceRef.of(it) }
            val spans = bySource.mapValues { (_, own) -> Spans.union(own.map { Span(it.atMs, it.untilMs!!) }) }
            val ranked = order.rank(key, day, bySource.keys)
            val chosen = named(g)?.let { d -> ranked.firstOrNull { it.deviceId == d } }
            val ref = chosen ?: pick(ranked) { minutes(spans.getValue(it)) }
            val why = if (chosen != null) Why.ACTIVITY else order.why(key, day, ref, bySource.keys)
            spans.getValue(ref).forEach { pieces += Piece(it, it.length / MINUTE, ref, g.first { o -> SourceRef.of(o) == ref }.zone, why = why) }
            spans.filterKeys { it != ref }.forEach { (r, s) ->
                others += Resolved.Other(r.deviceId, r.app, r.kind, minutes(Spans.meet(s, spans.getValue(ref))), minutes(s), minutes(spans.getValue(ref)), r.deviceId == ref.deviceId)
            }
        }
        return told(key, day, pieces, others, Rule.WHOLE_WORKOUT, "min")
    }

    private fun night(rows: List<Observation>, day: LocalDate): List<Told> {
        val sessions = Nights.sessions(rows)
        if (sessions.isEmpty()) {
            // Records from the first beta hold a night's length and nothing else.
            return listOf("sleep.minutes", "sleep.midpoint").mapNotNull { k -> rows.filter { it.key == k }.takeIf { it.isNotEmpty() }?.let { wholeDay(k, it, day) } }
                .map { it.copy(resolved = it.resolved.copy(rule = Rule.WHOLE_NIGHT)) }
        }
        val sleeps = Nights.sleeps(sessions) { group ->
            val byRef = group.groupBy { it.ref }
            pick(order.rank("sleep.minutes", day, byRef.keys)) { r -> minutes(Spans.union(byRef.getValue(r).map { it.span })) }
        }.filter { it.wakeDay == day }
        if (sleeps.isEmpty()) return emptyList()
        return Nights.values(sleeps).map { (kind, value, s) ->
            val others = if (kind.key == "sleep.nap.minutes") emptyList() else s.others.mapNotNull { o ->
                val theirs = Nights.valueOf(kind.key, o) ?: return@mapNotNull null
                Resolved.Other(o.ref.deviceId, o.ref.app, o.ref.kind, minutes(Spans.meet(listOf(o.span), listOf(s.span))), theirs, value, o.ref.deviceId == s.ref.deviceId)
            }
            told(kind.key, day, nightPieces(day, s, value), others, Rule.WHOLE_NIGHT, kind.unit, value = value)
        }
    }

    private fun nightPieces(day: LocalDate, s: Nights.Sleep, value: Double): List<Piece> {
        val whole = s.told.sumOf { it.span.length }.toDouble()
        return s.told.map { t ->
            Piece(t.span, value * t.span.length / whole, t.ref, s.zone, why = order.why("sleep.minutes", day, t.ref, s.others.filter { it.span.overlaps(t.span) }.map { it.ref }))
        }
    }

    /** The first in order, unless it recorded much less of it than another did: a battery that died at three. */
    private fun pick(ranked: List<SourceRef>, minutes: (SourceRef) -> Double): SourceRef {
        val most = ranked.maxOf(minutes)
        return ranked.first { minutes(it) >= WHOLE_ENOUGH * most }
    }

    private fun told(key: String, day: LocalDate, pieces: List<Piece>, others: List<Resolved.Other>, rule: Rule, unit: String, clocks: Boolean = false, value: Double? = null): Told {
        val kind = Signals.kindOf(key, unit)
        val settled = value ?: if (kind.rollup == DailyRollup.SUM) pieces.sumOf { it.value } else pieces.map { it.value }.average()
        val parts = pieces.groupBy { it.ref }.map { (r, p) ->
            Resolved.Part(r.deviceId, r.app, r.kind, round(minutes(p.map { it.span })), round(if (kind.rollup == DailyRollup.SUM) p.sumOf { it.value } else p.map { it.value }.average()), p.any { it.estimated })
        }.sortedByDescending { it.minutes }
        val checked = others.filter { !it.copy && it.sharedMin >= if (rule == Rule.TIME_SLICES || rule == Rule.ONE_SENSOR) 30.0 else 1.0 }
        val guessed = pieces.filter { it.estimated }.sumOf { it.value }
        val certainty = when {
            clocks || checked.any { differs(key, it.theirs, it.ours, settled) } -> Certainty.DISPUTED
            kind.rollup == DailyRollup.SUM && guessed > 0.1 * settled -> Certainty.ESTIMATED
            checked.isNotEmpty() -> Certainty.AGREED
            else -> Certainty.ONE_SOURCE
        }
        val stretches = mutableListOf<Resolved.Stretch>()
        for (p in pieces.sortedBy { it.span.start }) {
            val why = p.why ?: Why.ONLY_ONE; val last = stretches.lastOrNull()
            if (last != null && last.device == p.ref.deviceId && last.why == why && p.span.start - last.until <= if (rule == Rule.ONE_SENSOR) SENSOR_GAP_MS else STILL_ON_MS)
                stretches[stretches.lastIndex] = last.copy(until = maxOf(last.until, p.span.end))
            else stretches += Resolved.Stretch(p.span.start, p.span.end, p.ref.deviceId, why)
        }
        return Told(Resolved(key, day.toString(), round(settled), unit, certainty, rule, parts,
            others.map { it.copy(sharedMin = round(it.sharedMin), theirs = round(it.theirs), ours = round(it.ours)) }.sortedByDescending { it.sharedMin },
            clocks, stretches, order.rules.measure(key).overlap, hours(pieces, rule, kind.rollup)), pieces)
    }

    private fun hours(pieces: List<Piece>, rule: Rule, rollup: DailyRollup): List<Double?> {
        if (rule == Rule.WHOLE_NIGHT || rule == Rule.WHOLE_DAY) return emptyList()
        val sum = DoubleArray(24); val n = IntArray(24)
        for (p in pieces) {
            var t = p.span.start
            while (t < p.span.end) {
                val at = localTime(t, Zones.of(p.zone))
                val end = minOf(p.span.end, t - (at.minute * 60_000L + at.second * 1000L + at.nanosecond / 1_000_000) + 3_600_000L)
                sum[at.hour] += if (rollup == DailyRollup.SUM) p.value * (end - t) / p.span.length else p.value
                n[at.hour]++; t = end
            }
        }
        return List(24) { h -> if (n[h] == 0) null else round(if (rollup == DailyRollup.SUM) sum[h] else sum[h] / n[h]) }
    }

    private fun differs(key: String, a: Double, b: Double, whole: Double): Boolean = when {
        key == "sleep.midpoint" -> abs(a - b) > 45
        key.startsWith("sleep.") || key == "exercise.minutes" -> abs(a - b) > 30 && abs(a - b) > 0.15 * maxOf(a, b)
        key.startsWith("hr.") || key == "hr" -> abs(a - b) > 8
        else -> abs(a - b) > 0.25 * maxOf(a, b) && abs(a - b) > 0.05 * whole
    }

    /** Sources whose readings are, one for one, those of a source before them in [ranked]: the same data passed on twice. */
    private fun copies(ranked: List<SourceRef>, bySource: Map<SourceRef, List<Observation>>, atLeast: Int = 5): Set<SourceRef> {
        val prints = bySource.mapValues { (_, rows) -> rows.mapTo(HashSet()) { Triple(it.atMs, it.untilMs, it.value) } }
        return ranked.filterIndexedTo(HashSet()) { i, r ->
            val a = prints.getValue(r)
            a.size >= atLeast && ranked.take(i).any { o -> val b = prints.getValue(o); a.count { it in b } >= 0.8 * a.size }
        }
    }

    private fun <T> grouped(rows: List<T>, span: (T) -> Span): List<List<T>> {
        val out = mutableListOf<MutableList<T>>(); var end = Long.MIN_VALUE
        for (r in rows.sortedBy { span(it).start }) { if (out.isEmpty() || span(r).start >= end) out += mutableListOf(r) else out.last() += r; end = maxOf(end, span(r).end) }
        return out
    }

    private fun share(of: Span, within: Span): Double =
        if (of.length == 0L) 0.0 else (minOf(of.end, within.end) - maxOf(of.start, within.start)).coerceAtLeast(0).toDouble() / of.length
    private fun inside(pieces: List<Piece>, shared: List<Span>) = pieces.sumOf { p -> p.value * shared.sumOf { share(p.span, it) } }
    private fun minutes(spans: List<Span>) = Spans.union(spans).sumOf { it.length } / MINUTE
    private fun dayOf(p: Piece): LocalDate = localDay(p.span.start, Zones.of(p.zone))
    private fun round(x: Double) = (x * 100).roundToLong() / 100.0

    companion object {
        /** Written into every settled value. A new rule gets a new number, and the days are worked out again. */
        const val ALGO = "resolve/1"
        const val SRC = "ebbflow:resolve"
        private const val MINUTE = 60_000.0
        private const val DAY_MIN = 1440.0
        private const val STILL_ON_MS = 10L * 60_000
        private const val SENSOR_GAP_MS = 30L * 60_000
        private const val SAME_COUNT = 0.15
        private const val WHOLE_ENOUGH = 0.6

        /** The rows that are settled together: everything about sleep is one night. */
        fun groupKey(key: String): String = when {
            key.startsWith("sleep.") -> "sleep.minutes"
            key.startsWith("exercise.") -> "exercise.minutes"
            else -> key
        }

        /** A workout as its source wrote it: `exercise.session:running`. */
        const val WORKOUT = "exercise.session:"
        const val ANY = "any"
        fun activityOf(key: String): String = if (key.startsWith(WORKOUT)) key.removePrefix(WORKOUT) else "other"

        /** Signals that several devices can record at once. Everything else has one source and needs no settling. */
        fun settles(key: String): Boolean = key in BODY_KEYS || groupKey(key) == "sleep.minutes" || groupKey(key) == "exercise.minutes"

        /** The keys of those signals that are not part of a night or a workout. A store's SQL names the same ones. */
        val BODY_KEYS = setOf("steps", "distance", "energy.active", "flights", "hr", "hr.resting", "hrv.rmssd", "hrv.sdnn", "breath.rate", "spo2", "skin.temp")

        /** Everything settling reads: those signals and the raw rows behind them. In SQL: [BODY_KEYS], `sleep.%` and `exercise.%`. */
        fun isBody(key: String): Boolean = settles(key) || isRaw(key)

        /** Raw rows are kept, exported and shown on the timeline, but are not signals of their own. */
        fun isRaw(key: String): Boolean = Nights.isRaw(key) || key.startsWith(WORKOUT)

        private val WORN = setOf(DeviceKind.WATCH, DeviceKind.BAND, DeviceKind.RING, DeviceKind.CHEST_STRAP)

        fun ruleOf(key: String): Rule = when {
            key.startsWith("sleep.") -> Rule.WHOLE_NIGHT
            key.startsWith("exercise.") -> Rule.WHOLE_WORKOUT
            key == "hr" -> Rule.ONE_SENSOR
            Signals.kindOf(key).rollup == DailyRollup.SUM -> Rule.TIME_SLICES
            else -> Rule.WHOLE_DAY
        }
    }
}
