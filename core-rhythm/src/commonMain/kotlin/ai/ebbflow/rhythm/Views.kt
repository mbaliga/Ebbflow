package ai.ebbflow.rhythm

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

/*
 * What each screen shows, as plain values. The apps only draw. Days are epoch days, so every value here
 * can cross to Swift or Qt as it is, or as JSON.
 */

/** Which days a day is compared with. */
@Serializable
data class Like(val by: By, /** For [By.KIND]: a [DayKind] id. */ val kind: String? = null) {
    @Serializable
    enum class By { @SerialName("weekday") WEEKDAY, /** Every weekday, or every weekend day. */ @SerialName("week_part") WEEK_PART, @SerialName("kind") KIND, /** Only while a record is too young for the others. */ @SerialName("all") ALL }
}

/** Finds the days like a day. A day of a kind that stands apart is compared only with its own kind. */
class Likeness(private val table: DayTable, private val mine: Mine) {
    private val workouts: Set<LocalDate> = table.days("exercise.minutes").filterValues { it >= WORKOUT_MIN }.keys.toHashSet()

    /** Days with any reading at all. */
    private val recorded: Set<LocalDate> by lazy { table.keys.flatMapTo(HashSet()) { table.days(it).keys } }

    /** The best comparison that has enough days behind it: in the first weeks one Wednesday says nothing about the next. */
    fun first(day: LocalDate, choices: List<Like> = choices(day)): Like { val n = choices.map { days(day, it).count(recorded::contains) }; return choices[n.indexOfFirst { it >= ENOUGH }.takeIf { it >= 0 } ?: n.indexOf(n.max())] }

    /** Kinds marked on [day], and training where a workout was recorded. */
    fun kinds(day: LocalDate): List<DayKind> {
        val marked = mine.kindsOn(day)
        return if (day in workouts && DayKind.TRAINING !in marked) marked + DayKind.TRAINING else marked
    }

    private fun apart(day: LocalDate): String? = mine.kindsOn(day).firstOrNull { it.apart && it.id != DayKind.TRAINING.id }?.id

    fun days(day: LocalDate, like: Like, weeks: Int = Perspective.WEEKS): List<LocalDate> {
        if (like.by == Like.By.KIND) {
            val first = table.keys.mapNotNull { k -> table.days(k).takeIf { it.isNotEmpty() }?.firstKey() }.minOrNull() ?: return emptyList()
            return days(maxOf(first, day.minusDays(365)), day).filter { d -> kinds(d).any { it.id == like.kind } }.takeLast(MOST)
        }
        val own = apart(day)
        val near = days(day.minusWeeks(if (like.by == Like.By.WEEKDAY) weeks else weeks * 2 / 3), day).filter { apart(it).let { k -> k == null || k == own } }
        return if (like.by == Like.By.WEEKDAY) near.filter { it.dayOfWeek == day.dayOfWeek } else if (like.by == Like.By.ALL) near else near.filter { Perspective.isWeekend(it) == Perspective.isWeekend(day) }
    }

    /** What the person can compare [day] with, the best first. A kind needs three earlier days to be offered. */
    fun choices(day: LocalDate): List<Like> {
        val byKind = kinds(day).map { Like(Like.By.KIND, it.id) }.filter { days(day, it).size >= 3 }
        val week = listOf(Like(Like.By.WEEKDAY), Like(Like.By.WEEK_PART)).let { w -> if (w.any { days(day, it).count(recorded::contains) >= ENOUGH }) w else w + Like(Like.By.ALL) }
        return if (apart(day) != null) byKind + week else week + byKind
    }

    fun label(day: LocalDate, like: Like): String = when (like.by) {
        Like.By.WEEKDAY -> DayNames.full(day) + "s"
        Like.By.WEEK_PART -> if (Perspective.isWeekend(day)) "Weekends" else "Weekdays"
        Like.By.KIND -> mine.kind(like.kind!!).label; Like.By.ALL -> "All days"
    }

    /** `Tuesday`, `weekday`, `training day`. */
    fun one(day: LocalDate, like: Like): String = when (like.by) {
        Like.By.WEEKDAY -> DayNames.full(day)
        Like.By.WEEK_PART -> if (Perspective.isWeekend(day)) "weekend day" else "weekday"
        Like.By.KIND -> Say.inline(mine.kind(like.kind!!).label) + " day"; Like.By.ALL -> "day"
    }

    private fun days(from: LocalDate, before: LocalDate) = (from.toEpochDay() until before.toEpochDay()).map(::dayOf)

    companion object { const val WORKOUT_MIN = 10.0; const val MOST = 40; const val ENOUGH = 8 }
}

@Serializable
data class Box(val low: Double, val q1: Double, val mid: Double, val q3: Double, val high: Double) {
    companion object { fun of(s: Spread) = Box(s.whiskerLow, s.q1, s.median, s.q3, s.whiskerHigh) }
}

@Serializable
data class Dot(val day: Long, val v: Double)

/** One line of days: a dot each, a box from eight days on, and [at] lit. Draw from [lo] to [hi]. */
@Serializable
data class Strip(val lo: Double, val hi: Double, val dots: List<Dot>, val box: Box? = null, val at: Double? = null) {
    /** 0 to 1 along the strip. */
    fun x(v: Double): Float = if (hi <= lo) 0.5f else ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat()

    companion object {
        fun of(days: List<Pair<LocalDate, Double>>, at: Double?, amount: Boolean): Strip {
            val all = days.map { it.second } + listOfNotNull(at)
            var lo = all.minOrNull() ?: 0.0; var hi = all.maxOrNull() ?: 1.0
            if (amount && lo < 0.35 * hi) lo = 0.0
            val pad = (hi - lo) * 0.04; if (lo != 0.0) lo -= pad; hi += pad
            if (hi - lo < 1e-9) { lo -= 0.5; hi += 0.5 }
            return Strip(lo, hi, days.map { Dot(it.first.toEpochDay(), it.second) }, Spread.of(days.map { it.second })?.let(Box::of), at)
        }
    }
}

/** One measure of a day among days like it. */
@Serializable
data class MeasureRow(
    val key: String, val label: String,
    /** Null when there is no reading: draw "–". */
    val value: Double?, val text: String,
    val place: Place = Place.UNKNOWN,
    /** Only when the day is unusual. */
    val tag: String? = null,
    val strip: Strip,
    /** The whole row for a screen reader. */
    val aloud: String,
    /** How far from the middle day, in spreads. */
    val off: Double = 0.0,
)

@Serializable
data class LikeChoice(val like: Like, val label: String, val days: Int)

@Serializable
data class TodayView(
    val day: Long, val title: String,
    /** At most eight words. */
    val headline: String,
    val kinds: List<DayKind>,
    val choices: List<LikeChoice>, val chosen: Int,
    /** The first [first] show; the rest sit behind "More". */
    val rows: List<MeasureRow>, val first: Int,
    /** The day is still going: counts are compared up to this hour. */
    val upToHour: Int? = null,
    /** The headline for a home screen, where others can read along: nothing about what is sensitive. */
    val outside: String = "",
    val sample: Boolean = false,
)

/** A stretch in which a signal moved and stayed. */
@Serializable
data class ChangeMark(val key: String, val label: String, val from: Long, val until: Long, val up: Boolean, val before: Double, val after: Double, val text: String, val dates: String, /** A mark that covers it. */ val reason: String? = null, val mark: String? = null)

@Serializable
data class MarkSpan(val id: String, val kind: String, val label: String, val from: Long, val until: Long)

/** One signal over weeks: a value or a gap each day, the usual range as it was then, and its changes. */
@Serializable
data class Trace(val key: String, val label: String, val text: String, val lo: Double, val hi: Double, val days: List<Double?>, val low: List<Double?>, val high: List<Double?>, val changes: List<ChangeMark>, val aloud: String)

@Serializable
data class WeeksView(val from: Long, val until: Long, val traces: List<Trace>, val marks: List<MarkSpan>, /** Newest first. */ val changes: List<ChangeMark>)

@Serializable
data class BoxCol(val label: String, val dots: List<Dot>, val box: Box?, val mid: Double?)

/** One signal by month and by weekday. */
@Serializable
data class YearView(val key: String, val label: String, val lo: Double, val hi: Double, val months: List<BoxCol>, val week: List<BoxCol>, val aloud: String, /** The weekdays, read out. */ val weekAloud: String)

/** One signal on its own. */
@Serializable
data class MeasureView(
    val row: MeasureRow, val like: String,
    /** The days like it, oldest first. */
    val days: List<Dot>,
    /** Midnight to midnight, 0 to 1 of the busiest hour: this day, and the usual. */
    val hours: List<Float?>, val usualHours: List<Float?>,
    val year: YearView,
    /** `6 h 40 to 7 h 50`. */
    val usual: String?,
    val changes: List<ChangeMark>,
)

/** Builds the views from an [Analysis]. */
class Views(private val a: Analysis) {
    val likeness = Likeness(a.days, a.mine)
    private val now = a.today
    private val recorded: Set<LocalDate> by lazy { a.available.flatMapTo(HashSet()) { a.days.days(it).keys } }
    private fun timing(key: String) = Signals.kindOf(key).unit == Say.CLOCK

    /** The signals a day is told by, the most telling first. */
    fun main(): List<String> {
        val own = a.mine.habits.filter { it.active && it.how != HabitHow.DONE }.map { it.key }
        val has = { k: String -> k !in a.twice && k in a.selected && k !in a.mine.hidden && k in a.days.keys }
        val seen = (MAIN + own).distinct().filter(has); val ticks = a.mine.habits.filter { it.how == HabitHow.DONE }.map { it.key }.toSet()
        val recent = now.minusDays(27)
        val (live, quiet) = seen.partition { k -> a.days.days(k).let { it.isNotEmpty() && it.lastKey() >= recent } }
        val rest = a.selected.filter { has(it) && it !in seen && it !in ticks && !Resolver.isRaw(it) && a.days.days(it).let { d -> d.isNotEmpty() && d.lastKey() >= recent } }.sortedBy { a.labelOf(it) }
        return live + rest + quiet
    }

    fun row(key: String, day: LocalDate, like: Like, before: List<LocalDate> = likeness.days(day, like)): MeasureRow {
        val label = a.labelOf(key); val unit = Signals.kindOf(key, a.days.unit(key)).unit
        val whole = a.days.comparable(key, day)
        // What it says is what was told; what it is held against is what the usual device would have told.
        val shown = (if (key == Signals.HEART_RATE.key) a.resolved[key]?.get(day)?.value else null) ?: a.days.days(key)[day]
        // A morning always looks low next to whole days, a pulse as much as a count: the same hours are compared.
        val part = if (day == now) a.soFar[key] else null; val sum = Signals.kindOf(key).rollup == DailyRollup.SUM
        fun off(at: Double?, days: List<Pair<LocalDate, Double>>) = if (at == null || days.size < 5) 0.0 else (at - Stats.median(days.map { it.second })) / Stats.robustSpread(days.map { it.second }, maxOf(abs(at) * 0.02, 1e-6))
        // Hours are told by the device of their day. They are moved as that whole day is, or a new watch would pass for a new you.
        val raw = a.days.days(key); fun moved(d: LocalDate, v: Double) = raw[d]?.let { r -> val w = whole.getValue(d); if (!sum) v + w - r else if (r > 0) v * w / r else v } ?: v
        val dark by lazy { a.withoutHours(key) }
        fun beside(part: Map<LocalDate, Double>) = before.filter { it in whole }.mapNotNull { d -> (part[d] ?: if (sum && d >= a.hoursFrom && d !in dark) 0.0 else null)?.let { d to moved(d, it) } }
        var days = if (part != null) beside(part) else before.mapNotNull { d -> whole[d]?.let { d to it } }
        var at = if (day !in whole) null else if (part != null && shown != null) (part[day] ?: if (sum) 0.0 else null)?.let { moved(day, it) } else whole[day]
        // A walk in this very hour counts: next to days that had the whole hour, a count that isn't low now isn't low.
        if (part != null && sum && shown != null && off(at, days) < 0) { val then = beside(a.soon[key].orEmpty()); val by = whole[day]; if (off(by, then) > off(at, days)) { days = then; at = by } }
        // The last hour a watch handed over may be half an hour. What was low only for that is not low.
        if (part != null && sum && shown != null && off(at, days) < 0) a.short[key]?.let { s -> val then = beside(s); val by = moved(day, s[day] ?: 0.0); if (off(by, then) > off(at, days)) { days = then; at = by } }
        if (key == Signals.HEART_RATE.key && shown != null) a.sameHours(key, day, before.filter { it in whole })?.let { (own, theirs) -> at = if (own.isNaN() || day !in whole) null else moved(day, own); if (!own.isNaN()) days = theirs.map { (d, v) -> d to moved(d, v) } }
        // Two devices that never told the same day: a day of the second is held against its other days.
        if (day !in whole && shown != null && part == null) a.days.device(key, day)?.let { by -> val own = before.filter { a.days.device(key, it) == by }.mapNotNull { d -> raw[d]?.let { d to it } }; if (own.size >= 5) { days = own; at = shown } }
        // Where most days have none, any amount is much. An ordinary workout is held against workouts.
        val seldom = sum && at != null && at!! > 0 && days.count { it.second == 0.0 } >= 0.3 * days.size
        val some = if (!seldom) emptyList() else if (part == null || part[day] == whole[day]) whole.subMap(day.minusDays(120), day).values.filter { it > 0 } else days.filter { it.second > 0 }.map { it.second }
        val plain = seldom && (some.size < 5 || some.count { it >= at!! } * 8 > some.size)
        val strip = Strip.of(days, at, Signals.kindOf(key).rollup == DailyRollup.SUM)
        // A few steps before eight are more than none, and still nothing to speak of next to a whole day.
        val small = if (part != null && sum && days.isNotEmpty()) 0.05 * Stats.median(days.map { whole[it.first] ?: it.second }) else 0.0
        val place = if (at == null || (day == now && key.startsWith("sleep.") && a.nightOpen(before))) Place.UNKNOWN else if (plain) Place.USUAL else if (small > 0 && abs(at!! - Stats.median(days.map { it.second })) < small) Place.USUAL else place(at!!, days.map { it.second })
        val tag = Say.tag(place, days.size, timing(key), Say.isVital(key))
        val off = off(at, days)
        val aloud = listOfNotNull(label, shown?.let { Say.aloud(key, it, unit) } ?: "no reading", tag?.let(Say::inline) ?: "usual".takeIf { place == Place.USUAL },
            if (days.size >= 3) "next to ${days.size} ${Say.inline(likeness.label(day, like))}" else null).joinToString(", ")
        return MeasureRow(key, label, shown, shown?.let { Say.value(key, it, unit) } ?: "–", place, tag, strip, aloud, off)
    }

    /** What to compare with first. With a new watch four Wednesdays say too little of the body, and all weekdays enough. */
    private fun first(day: LocalDate, choices: List<Like>): Like {
        val best = likeness.first(day, choices); if (best.by != Like.By.WEEKDAY) return best
        val part = choices.firstOrNull { it.by == Like.By.WEEK_PART } ?: return best
        fun told(like: Like): Int { val days = likeness.days(day, like); return main().count { k -> val c = a.days.comparable(k); days.count { it in c } >= Likeness.ENOUGH } }
        return if (told(part) >= told(best) + 3) part else best
    }

    fun today(day: LocalDate = now, like: Like? = null): TodayView {
        val choices = likeness.choices(day)
        val chosen = choices.indexOf(like).takeIf { it >= 0 } ?: choices.indexOf(first(day, choices)); val pick = choices[chosen]
        val before = likeness.days(day, pick)
        val rows = main().map { row(it, day, pick, before) }.let { l -> val (yes, no) = l.withIndex().partition { it.value.value != null || it.index < FIRST }; (yes + no).map { it.value } }
            // What the headline names comes first, so it can be seen without looking for it.
            .let { l -> val o = odd(l); o + (l - o.toSet()) }
        return TodayView(day.toEpochDay(), Say.day(day, now), headline(rows, day, pick), likeness.kinds(day),
            choices.map { LikeChoice(it, likeness.label(day, it), likeness.days(day, it).count { d -> d in recorded }) }, chosen, rows, minOf(FIRST, rows.size),
            upToHour = a.hour.takeIf { day == now && a.soFar.isNotEmpty() }, outside = headline(rows.filter { it.key !in Signals.SENSITIVE && it.key !in a.mine.mixed }, day, pick))
    }

    private fun odd(rows: List<MeasureRow>) = rows.filter { it.value != null && it.strip.dots.size >= Likeness.ENOUGH && it.place != Place.USUAL && it.place != Place.UNKNOWN && abs(it.off) >= rows.count { r -> r.value != null }.let { n -> if (n >= 20) ODD_OF_TWENTY else if (n >= 12) ODD_OF_MANY else ODD }.let { o -> if (it.key == "sleep.minutes") minOf(o, ODD_OF_MANY - 0.5) else o } }.sortedByDescending { abs(it.off) }
        // Practice and its sessions are one thing: the second word is for something else.
        .let { l -> l.take(1) + l.drop(1).filterNot { l.isEmpty() || GraphBuilder().mechanicallyLinked(l[0].key, it.key) }.take(1) }

    private fun headline(rows: List<MeasureRow>, day: LocalDate, like: Like): String {
        val told = rows.filter { it.value != null && it.strip.dots.size >= 5 }
        if (told.isEmpty()) {
            val n = recorded.size
            return if (n == 0) "Nothing recorded yet" else if (rows.all { it.value == null }) "No readings" else Say.count(n, "day") + " recorded"
        }
        val odd = odd(rows)
        // Usual is a word for something that was looked at: under eight days nothing can stand out, and a new watch has nothing to be held against.
        if (odd.isEmpty() && rows.filter { it.value != null }.let { l -> l.count { it.strip.dots.size >= Likeness.ENOUGH && it.place != Place.UNKNOWN } * 2 < l.size }) return if (recorded.size < 14) Say.count(recorded.size, "day") + " recorded" else "Too few days like it"
        if (odd.isEmpty()) return if (day == now) "Usual so far" else "A usual ${likeness.one(day, like)}"
        val words = odd.map { if (it.key == "exercise.minutes" && it.value == 0.0) "No workout" else Say.unusual(it.key, it.label, high = it.off > 0) }
        return words.first() + words.drop(1).joinToString("") { ", " + Say.inline(it) }
    }

    fun measure(key: String, day: LocalDate = now, like: Like? = null): MeasureView {
        val choices = likeness.choices(day); val pick = like?.takeIf { it in choices } ?: first(day, choices)
        val row = row(key, day, pick)
        val normal = a.snapshot?.baseline?.signal(key)
        val usual = normal?.hourly.orEmpty(); val here = a.hoursOf(key, day)
        fun scaled(h: List<Double?>, sum: Boolean): List<Double?> = if (!sum) h else h.sumOf { it ?: 0.0 }.let { t -> if (t <= 0) h.map { null } else h.map { v -> v?.div(t) } }
        val sum = Signals.kindOf(key).rollup == DailyRollup.SUM
        // Counts share one scale of amounts: the usual shares are of a usual day.
        val u = if (sum && normal != null) usual.map { it?.times(normal.centerActive ?: normal.center) } else usual
        val top = (here + u).filterNotNull().maxOrNull() ?: 0.0; val floor = if (sum) 0.0 else (here + u).filterNotNull().minOrNull()?.let { it - (top - it) * 0.2 } ?: 0.0
        fun flat(l: List<Double?>) = l.map { v -> v?.let { if (top > floor) ((it - floor) / (top - floor)).toFloat() else 0f } }
        return MeasureView(row, likeness.label(day, pick), row.strip.dots, flat(here), flat(u), year(key),
            normal?.takeIf { it.status == NormalStatus.OK && !it.comesAndGoes }?.let { "${Say.value(key, it.low, it.unit)} to ${Say.value(key, it.high, it.unit)}" }
                ?: normal?.takeIf { it.comesAndGoes }?.let { "${it.activeDays} of ${it.n} days" + (it.centerActive?.let { v -> ", ${Say.value(key, v, it.unit)}" } ?: "") },
            changes(listOf(key)))
    }

    // Across time.

    fun changes(keys: Collection<String> = main(), from: LocalDate = now.minusDays(365)): List<ChangeMark> =
        a.snapshot?.changes.orEmpty().filter { it.key in keys && it.until >= from.toString() }.map(::mark).sortedByDescending { it.from }

    private fun mark(e: ChangeEvent): ChangeMark {
        val from = LocalDate.parse(e.from); val until = LocalDate.parse(e.until)
        val reason = a.mine.marks.filter { it.first <= until && it.mayExplain(from) }.minByOrNull { abs(it.first.toEpochDay() - from.toEpochDay()) }
        fun v(x: Double) = Say.value(e.key, x, e.unit)
        return ChangeMark(e.key, a.labelOf(e.key), from.toEpochDay(), until.toEpochDay(), e.direction == Direction.UP, e.before, e.after,
            if (e.unit == ChangeDetector.DAYS_A_WEEK) "${Say.oneDecimal(e.before)} > ${v(e.after)}" else if (v(e.before) == v(e.after) && e.unit != "min" && e.unit != Say.CLOCK) "${Say.oneDecimal(e.before)} > ${Say.oneDecimal(e.after)} ${e.unit}" else "${v(e.before)} > ${v(e.after)}",
            if (until >= now.minusDays(1)) "Since ${DayNames.date(from, now)}" else Say.days(from, until, now), reason?.let { a.mine.kind(it.kind).label }, reason?.id)
    }

    fun marks(from: LocalDate, until: LocalDate): List<MarkSpan> = a.mine.marks.filter { it.first <= until && (it.last ?: now) >= from }
        .map { MarkSpan(it.id, it.kind, it.note?.takeIf(String::isNotBlank) ?: a.mine.kind(it.kind).label, it.first.toEpochDay(), (it.last ?: now).toEpochDay()) }

    fun trace(key: String, weeks: Int = Perspective.WEEKS): Trace {
        val until = now.toEpochDay(); val from = until - weeks * 7 + 1
        val all = a.days.comparable(key); val label = a.labelOf(key); val unit = Signals.kindOf(key, a.days.unit(key)).unit
        // Today is not over, so a count for it would always look like a fall.
        val days = (from..until).map { d -> all[dayOf(d)].takeIf { d != until || Signals.kindOf(key).rollup != DailyRollup.SUM } }
        val low = ArrayList<Double?>(days.size); val high = ArrayList<Double?>(days.size)
        for (d in from..until) {
            val before = all.subMap(dayOf(d - 28), dayOf(d)).values
            low += if (before.size < 14) null else Stats.quantile(before, 0.1); high += if (before.size < 14) null else Stats.quantile(before, 0.9)
        }
        val seen = (days + low + high).filterNotNull()
        val hi = seen.maxOrNull() ?: 1.0; var lo = seen.minOrNull() ?: 0.0
        if (Signals.kindOf(key).rollup == DailyRollup.SUM && lo < 0.35 * hi) lo = 0.0
        val changes = changes(listOf(key), dayOf(from))
        val mid = days.takeLast(8).filterNotNull().takeIf { it.isNotEmpty() }?.let(Stats::median)
        val text = mid?.let { Say.value(key, it, unit) } ?: "–"
        return Trace(key, label, text, lo, if (hi > lo) hi else lo + 1, days, low, high, changes,
            "$label, $weeks weeks, lately ${mid?.let { Say.aloud(key, it, unit) } ?: "no reading"}" + if (changes.isEmpty()) "" else ", " + Say.count(changes.size, "change"))
    }

    fun weeks(keys: List<String> = main().take(FIRST), weeks: Int = Perspective.WEEKS): WeeksView {
        val from = now.minusDays(weeks * 7 - 1)
        val traces = keys.map { trace(it, weeks) }
        return WeeksView(from.toEpochDay(), now.toEpochDay(), traces, marks(from, now), traces.flatMap { it.changes }.sortedByDescending { it.from })
    }

    /** [only] keeps one weekday, so a person sees whether their Mondays drift. */
    fun year(key: String, only: DayOfWeek? = null): YearView {
        fun col(g: DayGroup) = BoxCol(g.label, g.days.map { Dot(it.first.toEpochDay(), it.second) }, g.spread?.let(Box::of), g.days.takeIf { it.isNotEmpty() }?.let { d -> Stats.median(d.map { it.second }) })
        val until = if (Signals.kindOf(key).rollup == DailyRollup.SUM) now.minusDays(1) else now
        val months = Perspective.byMonth(a.days, key, until, 12, only).map(::col); val week = Perspective.byWeekday(a.days, key, until).map(::col)
        val all = months.flatMap { it.dots } + week.flatMap { it.dots }
        val hi = all.maxOfOrNull { it.v } ?: 1.0; val low = all.minOfOrNull { it.v } ?: 0.0
        val lo = if (Signals.kindOf(key).rollup == DailyRollup.SUM && low < 0.35 * hi) 0.0 else low
        val unit = Signals.kindOf(key, a.days.unit(key)).unit
        return YearView(key, a.labelOf(key), lo, if (hi > lo) hi else lo + 1, months, week,
            a.labelOf(key) + ", " + months.joinToString(", ") { m -> "${m.label} ${m.mid?.let { Say.aloud(key, it, unit) } ?: "none"}" },
            week.joinToString(", ") { g -> "${g.label} ${g.mid?.let { Say.aloud(key, it, unit) } ?: "none"}" })
    }

    companion object {
        const val FIRST = 7
        /** Spreads from the middle before a headline names it. */
        const val ODD = 1.6
        /** Of a dozen things two are always a little off. */
        const val ODD_OF_MANY = 2.5
        const val ODD_OF_TWENTY = 3.0

        val MAIN = listOf("sleep.minutes", "sleep.midpoint", "hr.resting", "hrv.rmssd", "hrv.sdnn", "steps", "exercise.minutes", "phone.screen.minutes", "screen.minutes",
            "screen.late.minutes", "phone.unlocks", "phone.rest.minutes", "mindful.minutes", "bocal.practice.minutes", "runout.listening.minutes", "reading.minutes", "mood", "energy.felt", "stress.felt",
            "water.ml", "caffeine.mg", "alcohol.drinks", "breath.rate", "spo2", "skin.temp", "weight.kg", "daylight.minutes", "distance", "energy.active", "flights")

        /**
         * Extreme only from eight days on: with fewer, one day in three is the lowest or the highest by chance.
         * Low and high are the outer eighth.
         */
        fun place(v: Double, days: List<Double>): Place {
            val n = days.size; if (n < 5) return Place.UNKNOWN
            val below = days.count { it < v }; val above = days.count { it > v }
            return when {
                below == n && n >= 8 -> Place.HIGHEST
                above == n && n >= 8 -> Place.LOWEST
                below * 8 >= n * 7 -> Place.HIGH
                above * 8 >= n * 7 -> Place.LOW
                else -> Place.USUAL
            }
        }
    }
}
