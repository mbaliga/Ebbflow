package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Everything a person tells Ebbflow that is not a reading: kinds of day, trips and illness, habits, tests and
 * their word on what the engine found. It travels in `ebbflow-state/1`, so a backup carries it to any platform.
 * Readings they log or correct are [Observation]s from [ME].
 */
@Serializable
data class Mine(
    val marks: List<Mark> = emptyList(),
    val kinds: List<DayKind> = emptyList(),
    val habits: List<Habit> = emptyList(),
    /** Found habits the person said no to, by [FoundHabit.id]. */
    @SerialName("not_habits") val notHabits: Set<String> = emptySet(),
    val tests: List<SelfTest> = emptyList(),
    val words: List<LinkWord> = emptyList(),
    /** Names the person gave to signals and devices. */
    val names: Map<String, String> = emptyMap(),
    /** Signals shown as one: the key that goes to the key that stays. */
    val merged: Map<String, String> = emptyMap(),
    /** Things the person took off the screens and the graph. Still recorded. */
    val hidden: Set<String> = emptySet(),
    /** Sensitive signals the person turned on ([Signals.SENSITIVE]). */
    val open: Set<String> = emptySet(),
    /** Degrees north, whole, for the length of the day. Never an exact place. */
    val latitude: Int? = null,
    /** Apps that may read the normal and the links. */
    val readers: Set<String> = emptySet(),
    val checkin: Checkin = Checkin(),
) {
    /** A sensitive signal that is not switched on: not read, not shown, not counted, and in no export. */
    fun off(key: String): Boolean = key in Signals.SENSITIVE && key !in open

    /** What is shown as one now. A signal that is off takes part in nothing: it adds nothing to another, and hides none. */
    val joins: Map<String, String> get() = merged.keys.filterNot(::off).associateWith(::end).filter { it.key != it.value }
    /** Where [key] ends up when joined signals are joined again: the last one that is on. */
    private fun end(key: String): String {
        val way = mutableListOf(key)
        while (true) { val next = merged[way.last()] ?: return way.last(); if (off(next)) return way.last(); if (next in way) return way.min(); way += next }
    }
    /** Every signal that [keys] were joined into, however many joins on, whatever is on now. */
    fun into(keys: Collection<String>): Set<String> {
        val out = LinkedHashSet<String>(); var last = keys.toSet()
        while (last.isNotEmpty()) { last = last.mapNotNullTo(HashSet()) { merged[it] }.also { it.removeAll(out) }; out += last }
        return out
    }
    /** Signals that hold a sensitive one's readings as well. A normal of theirs is not kept, because it would outlive the switch. */
    val mixed: Set<String> get() = into(Signals.SENSITIVE.filterNot(::off))

    /** Tests about signals that are on. */
    fun shownTests(): List<SelfTest> = tests.filterNot { t -> listOfNotNull(t.from, t.result).any(::off) }

    /** With [h] kept. A habit that was ended and is picked again goes on as the one it was, counted from today. */
    fun adding(h: Habit): Mine = if (habits.none { it.id == h.id }) copy(habits = habits + h) else copy(habits = habits.map { if (it.id == h.id) (if (it.active) it else it.copy(ended = null, since = h.since, earlier = Habit.tidy(it.earlier + "${it.since}/${it.ended}"))) else it })

    /** What may stand in a file others can read: nothing about signals that are off, or that only a stopped source told ([gone]). */
    fun forOthers(devices: Set<String> = emptySet(), gone: (String) -> Boolean = { false }): Mine {
        fun no(key: String) = off(key) || gone(key)
        return copy(
            habits = habits.filterNot { off(it.key) || (it.how == HabitHow.AUTOMATIC && gone(it.key)) }, tests = tests.filterNot { t -> listOfNotNull(t.from, t.result).any(::no) }, words = words.filterNot { no(it.a) || no(it.b) || it.reason?.let(::no) == true },
            names = names.filterKeys { it in devices || !no(it) }, merged = merged.filterNot { no(it.key) || no(it.value) }, hidden = hidden.filterNotTo(HashSet(), ::no),
            notHabits = notHabits.filterNotTo(HashSet()) { id -> no(id.substringBefore('@')) }, readers = emptySet(),
        )
    }

    /**
     * This phone's choices with those of a backup beside them. Both sets are kept; where they speak about the same
     * thing, this phone wins. A backup never switches a sensitive signal on and never lets another app read.
     * [made] is the day the backup was made, and [last] the last day it has anything of a signal: after that it knows nothing.
     */
    fun with(old: Mine, today: LocalDate, made: LocalDate = today, last: (String) -> LocalDate? = { null }): Mine {
        val ids = habits.map { it.id }.toSet(); val keys = habits.filter { it.active }.map { it.key }.toSet()
        return copy(
            marks = marks + old.marks.filter { o -> marks.none { it.id == o.id || (it.kind == o.kind && it.from == o.from) } },
            kinds = kinds + old.kinds.filter { o -> kinds.none { it.id == o.id } },
            // The same thing kept twice would count twice: the habit made here stays.
            habits = habits.map { h ->
                // It stays with its past: a day it was not done before this phone is still a day it was not done.
                val same = old.habits.filter { o -> o.id == h.id || (o.active && h.active && o.key == h.key) }
                // What the backup says about the stretch that goes on here is known here already.
                val on = h.active && !off(h.key)
                val all = same.map { old.kept(it, today, made, last) }; val more = all.flatMap { it.earlier }.filterNot { on && it.substringBefore('/') >= h.since }
                h.copy(earlier = Habit.tidy(h.earlier + more)).marked(all.flatMapTo(HashSet()) { it.cut }.filter { d -> d !in h.dates && more.any { d in it.split('/') } })
            } + old.habits.filter { it.id !in ids && !(it.active && it.key in keys) }.map { old.moved(it, off(it.key), today, made, last) },
            notHabits = notHabits + old.notHabits,
            tests = tests + old.tests.filter { o -> tests.none { it.id == o.id } },
            words = words + old.words.filter { o -> words.none { it.about(o.a, o.b) } },
            names = old.names + names,
            merged = merged + old.merged.filter { (gone, stays) -> gone !in merged && gone !in merged.values && stays !in merged },
            hidden = hidden + old.hidden,
            latitude = latitude ?: old.latitude,
            checkin = if (checkin == Checkin()) old.checkin else checkin,
        )
    }

    /** The days the person changed a habit. */
    internal fun asked(): Set<LocalDate> = habits.flatMapTo(HashSet()) { it.dates }.mapTo(HashSet(), LocalDate::parse)

    /** Without the days up to [end] on which the person was not here, longer between two of [own] than is usual, and was elsewhere, on [other]. */
    internal fun unasked(own: Set<LocalDate>, other: Set<LocalDate>, end: LocalDate): Mine {
        if (own.isEmpty() || other.all { it in own }) return this
        val days = own.filter { it < end }.sorted() + end; val nums = days.map { it.toEpochDay() }
        val gaps = (1 until days.size).filter { i -> !there(nums, i) && other.any { it > days[i - 1] && it < days[i] } }.map { days[it - 1] to days[it] }.map { (a, b) -> a.plusDays(1).toString() to b.toString() }
        return if (gaps.isEmpty()) this else copy(habits = habits.map { if (it.how == HabitHow.AUTOMATIC) it else it.without(gaps, "$end", it.active && off(it.key)) })
    }

    /** As it is on a phone that had nothing: see [with]. */
    fun moved(today: LocalDate, made: LocalDate, last: (String) -> LocalDate?): Mine = copy(habits = habits.map { moved(it, off(it.key), today, made, last) }, readers = emptySet())

    /** The stretches in which [h] was kept, as far as a file of these choices knows. */
    private fun kept(h: Habit, today: LocalDate, made: LocalDate, last: (String) -> LocalDate?): Habit = when {
        h.how == HabitHow.AUTOMATIC -> h.closed("$today")
        h.active && off(h.key) -> if (h.rested != null) h else h.closed(last(h.key)?.toString() ?: h.since, cut = true)
        else -> h.closed("$made", cut = h.active)
    }

    /** The days between the backup and now are days nobody knows about, and so are those a signal was off. It is kept again from today. */
    private fun moved(h: Habit, off: Boolean, today: LocalDate, made: LocalDate, last: (String) -> LocalDate?): Habit = when {
        !h.active || h.how == HabitHow.AUTOMATIC || (!off && !off(h.key) && made >= today) -> h
        off && off(h.key) -> kept(h, today, made, last)
        else -> kept(h, today, made, last).let { it.copy(since = "$today", cut = it.cut + "$today") }
    }

    /** The kinds of day in force on [day], the person's order. */
    fun kindsOn(day: LocalDate): List<DayKind> = marks.filter { it.covers(day) }.map { kind(it.kind) }.distinct()
    fun kind(id: String): DayKind = (kinds + DayKind.BUILT_IN).firstOrNull { it.id == id } ?: DayKind(id, id, apart = false)
    fun allKinds(): List<DayKind> = DayKind.BUILT_IN + kinds.filter { k -> DayKind.BUILT_IN.none { it.id == k.id } }

    companion object {
        const val ME = "me"
        private const val MIN_SILENCE = 4L
        private const val MAX_SILENCE = 8L
        /** Whether the person was there between two of [days], in order: the one at [at] and the one before it. By what was usual up to then: a habit of writing that begins later says nothing about it. */
        internal fun there(days: List<Long>, at: Int): Boolean { val g = days[at] - days[at - 1]; return g <= 1 || g <= MAX_SILENCE && g <= silence(days.subList(maxOf(0, at - 60), at + 1)) }
        /** For someone who writes on most days, a day without a word is a day they forgot. Someone who writes on Sundays was there all week. [days] in order. */
        private fun silence(days: List<Long>): Long = days.zipWithNext { a, b -> (b - a).toDouble() }.let { g -> if (g.isEmpty()) MIN_SILENCE else if (Stats.median(g) <= 1) 1L else (Stats.quantile(g, 0.9) + 1).toLong().coerceIn(MIN_SILENCE, MAX_SILENCE) }
    }
}

/** A stretch of days the person named: a trip, a cold, exams, a new job. */
@Serializable
data class Mark(val id: String, val kind: String, val from: String, /** Null while it goes on. */ val until: String? = null, val note: String? = null) {
    val first: LocalDate get() = LocalDate.parse(from)
    val last: LocalDate? get() = until?.let(LocalDate::parse)
    fun covers(day: LocalDate): Boolean = day >= first && last.let { it == null || day <= it }
    /** Whether it can be the reason for something that began on [day]: it was there by then, or came within the week after. A later one explains nothing. */
    fun mayExplain(day: LocalDate): Boolean = first <= day.plusDays(7) && last.let { it == null || it >= day.minusDays(2) }
}

/** [apart] kinds are compared only with each other: a day in bed is not a slow Tuesday. */
@Serializable
data class DayKind(val id: String, val label: String, val apart: Boolean = true) {
    companion object {
        val TRAINING = DayKind("training", "Training")
        val TRAVEL = DayKind("travel", "Travel")
        val ILL = DayKind("ill", "Illness")
        val OFF = DayKind("off", "Day off")
        val BUILT_IN = listOf(TRAINING, TRAVEL, ILL, OFF, DayKind("exam", "Exam", apart = false), DayKind("job", "New job", apart = false), DayKind("other", "Other", apart = false))
    }
}

/** How a habit is written down. */
@Serializable
enum class HabitHow {
    /** It happened. */
    @SerialName("done") DONE,
    /** So much of it. */
    @SerialName("amount") AMOUNT,
    /** One to five. */
    @SerialName("scale") SCALE,
    /** Another source records it. */
    @SerialName("automatic") AUTOMATIC,
}

@Serializable
data class Habit(
    val id: String,
    /** The signal it is kept in: a known key, or `habit.<id>`. */
    val key: String,
    val label: String,
    val how: HabitHow,
    /** What one tap adds, for amounts. */
    val step: Double = 1.0,
    /** Days a week the person means to. Null: just keeping an eye on it. */
    @SerialName("days_a_week") val daysAWeek: Int? = null,
    /** When it usually happens, in minutes after midnight, and how far from it still counts. */
    val at: Int? = null,
    val within: Int = 60,
    /** The stretches it was kept before it was ended and taken up again, each as `from/until`. A day in one of them without it is still a day without it. */
    val earlier: List<String> = emptyList(),
    /** Days among its stretches' ends that say nothing about whether anyone was there: of a backup, of its restore, or the last day something was known. */
    val cut: Set<String> = emptySet(),
    /** Remind at [at] on days it has not happened. */
    val remind: Boolean = false,
    /** Set for a habit Ebbflow found and the person kept. */
    val found: Boolean = false,
    val since: String,
    val ended: String? = null,
) {
    val active: Boolean get() = ended == null
    /** The day its signal was switched off, while it is: its stretch ended there. */
    internal val rested: String? get() = earlier.filter { it.startsWith("$since/") }.map { it.substringAfter('/') }.filter { it > since }.maxOrNull()
    /** The first day it was ever kept. */
    internal val first: String get() = (earlier.map { it.substringBefore('/') } + since).min()
    /** With all its stretches in [earlier], one that goes on up to [until]. */
    internal fun closed(until: String, cut: Boolean = false): Habit = copy(earlier = tidy(earlier + "$since/${ended ?: until}"), cut = if (cut) this.cut + until else this.cut)
    /** The days among its stretches' ends that the person chose. */
    internal val dates: Set<String> get() = (listOfNotNull(since, ended) + earlier.flatMap { it.split('/') }).filterTo(HashSet()) { it !in cut }
    internal fun marked(days: Collection<String>): Habit = if (days.all { it in cut }) this else copy(cut = cut + days)
    /** Without [gaps], each a first day and the day after its last. [end] is as far as it goes when it goes on; [off]: its signal is off, and it ended before. */
    internal fun without(gaps: List<Pair<String, String>>, end: String, off: Boolean): Habit {
        fun less(all: List<Pair<String, String>>) = gaps.fold(all) { l, (from, until) -> l.flatMap { (a, b) -> if (from >= b || until <= a) listOf(a to b) else listOf(a to from, until to b).filter { it.first < it.second } } }
        val was = earlier.map { it.substringBefore('/') to it.substringAfter('/') }; val past = less(was); val now = if (off) emptyList() else less(listOf(since to (ended ?: end)))
        if (past == was && (off || now == listOf(since to (ended ?: end)) || since >= (ended ?: end))) return this
        // What goes on goes on from after the last gap; what is off starts again when it is on.
        val on = now.lastOrNull()?.takeIf { it.second == (ended ?: end) }; val from = on?.first ?: if (off && rested == null) since else ended ?: end
        val all = past + now.filter { it != on }
        return copy(since = if (off && all.any { it.first == since }) since else from, earlier = tidy(all.map { (a, b) -> "$a/$b" })).marked((all.flatMap { listOf(it.first, it.second) } + from).filter { it !in dates })
    }
    /** It was kept that day, now or in an earlier stretch. */
    fun keptOn(day: LocalDate): Boolean = day.toString().let { d -> (d >= since && (ended == null || d < ended)) || earlier.any { e -> d >= e.substringBefore('/') && d < e.substringAfter('/') } }

    companion object {
        /** Without empty stretches, and without one that lies in another. */
        internal fun tidy(all: List<String>): List<String> {
            val some = all.distinct().map { it.substringBefore('/') to it.substringAfter('/') }.filter { (from, until) -> from < until }
            return some.filter { a -> some.none { b -> b != a && b.first <= a.first && a.second <= b.second } }.map { (from, until) -> "$from/$until" }
        }
    }
}

@Serializable
data class Checkin(val on: Boolean = false, val at: Int = 21 * 60)

/** The person's word on a link. It outranks the engine. */
@Serializable
data class LinkWord(val a: String, val b: String, val say: Say, /** For [Say.REASON]: a signal key or `kind:<id>`. */ val reason: String? = null) {
    @Serializable
    enum class Say {
        /** "It can't be." Kept, and not shown as a finding. */
        @SerialName("no") NO,
        /** "There is another reason": it is accounted for from then on. */
        @SerialName("reason") REASON,
        /** Never look at this pair again. */
        @SerialName("forget") FORGET,
    }
    fun about(x: String, y: String) = (a == x && b == y) || (a == y && b == x)
}
