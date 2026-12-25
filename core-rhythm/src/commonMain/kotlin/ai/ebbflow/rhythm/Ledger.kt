package ai.ebbflow.rhythm

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json

/**
 * One person's record and everything that is worked out from it, the same on every platform.
 *
 * Readings come in through [follow], [add] and [addNewest]; [settleChanged] settles the days they touched; [analyse]
 * gives the screens what they draw. The record is never loaded whole, so years of it cost about as much
 * as a month. Calls block and must come one at a time.
 */
class Ledger(
    val store: RecordStore,
    val appVersion: String,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val clock: () -> Instant = { Clock.System.now() },
) {
    private val engine = RhythmEngine(appVersion)
    /** Days whose readings changed since they were settled. Written down before the readings are: an app that is closed halfway goes on from here. */
    private val dirty: HashSet<LocalDate> by lazy { store.text(DIRTY).orEmpty().split(' ').filter { it.isNotEmpty() }.mapTo(HashSet()) { dayOf(it.toLong()) } }
    private fun changing(rows: List<Observation>) { if (dirty.addAll(rows.filter { Resolver.isBody(it.key) }.map { Series.localDate(it) })) store.putText(DIRTY, dirty.joinToString(" ") { "${it.toEpochDay()}" }) }
    private fun settledAll() { dirty.clear(); store.putText(DIRTY, null) }

    /** What was read at once when the record was opened. Dropped after the first look, because readings change. */
    private var opening: RecordStore.Opening? = null
    private var opened = false

    /** Settled days by signal, in step with the store. */
    private val settled: HashMap<String, HashMap<LocalDate, Resolved>> by lazy {
        HashMap<String, HashMap<LocalDate, Resolved>>().also { all -> opened = true; (opening?.settled ?: store.settled()).forEach { all.getOrPut(it.key) { HashMap() }[it.day] = it } }
    }

    fun today(): LocalDate = localDay(clock().toEpochMilliseconds(), zone())
    private fun now() = clock().toEpochMilliseconds()

    /** After the store was emptied ([RecordStore.clear]): nothing is remembered here either. */
    fun forget() { settled.clear(); settledAll() }

    // Bringing readings in.

    /** What a source may bring: nothing of a sensitive signal that is off. What the person writes down is theirs. */
    private fun allowed(rows: List<Observation>): List<Observation> {
        if (rows.none { it.key in Signals.SENSITIVE && it.src != Mine.ME }) return rows
        val m = mine; return rows.filterNot { it.src != Mine.ME && m.off(it.key) }
    }

    /** Adds readings that never change once written. */
    fun add(all: List<Observation>, labels: Map<String, String> = emptyMap()) {
        val rows = allowed(all)
        if (rows.isNotEmpty()) { changing(rows); store.insert(rows) }
        if (labels.isNotEmpty()) store.putLabels(labels)
    }

    /** Adds readings a source may serve again with a grown value. What the person withdrew stays withdrawn. */
    fun addNewest(all: List<Observation>, labels: Map<String, String> = emptyMap()) {
        val rows = allowed(all)
        val gone = store.withdrawnAmong(rows.map { it.id }).toHashSet()
        val fresh = rows.filter { it.id !in gone }
        if (fresh.isNotEmpty()) { changing(fresh); store.replace(fresh) }
        if (labels.isNotEmpty()) store.putLabels(labels)
    }

    /**
     * Brings the record in line with a stretch of time that was read again from its source: added, edited and
     * deleted readings. [fresh] is all the source has between [from] and [until] of the keys it [owns].
     */
    fun follow(src: String, from: Long, until: Long, fresh: List<Observation>, owns: (String) -> Boolean = { true }) {
        val z = zone(); val m = mine
        val own = allowed(fresh).filter { it.atMs in from until until }
        // A signal that is off was not asked for, so its silence says nothing about what is already here.
        val stored = store.ofSource(src, localDay(from, z).toEpochDay() - 1, localDay(until, z).toEpochDay() + 1).filter { owns(it.key) && !m.off(it.key) && it.atMs in from until until }
        val plan = Reconcile.plan(stored, own)
        // What came out of a backup was never read from this phone's source, so its not being there says nothing.
        val held = store.text(HELD + src)?.toLongOrNull() ?: Long.MIN_VALUE; val at = stored.associate { it.id to it.atMs }
        val lost = plan.withdraw.filter { at.getValue(it) >= held }
        val gone = lost.toHashSet(); changing(plan.write + stored.filter { it.id in gone })
        store.replace(plan.write); store.withdraw(lost, now(), Reconcile.BY_SOURCE)
    }

    /** [src] was recording on these days, so a habit with nothing on one of them did not happen. */
    fun cover(src: String, from: LocalDate, until: LocalDate) { if (until >= from) store.cover(src, (from.toEpochDay()..until.toEpochDay()).toList()) }

    /**
     * A source's day totals stand in for days before its hour by hour log. A restored record can hold the
     * hours of such a day; the total then gives way, so the day is not counted twice.
     */
    fun preferHours(daily: String, hourly: String) {
        val span = store.span() ?: return
        val days = store.ofSource(hourly, span.first, span.last).filter { it.isActive }.mapTo(HashSet()) { Series.localDate(it) }
        store.withdraw(store.ofSource(daily, span.first, span.last).filter { it.isActive && Series.localDate(it) in days }.map { it.id }, now(), Reconcile.BY_SOURCE)
    }

    /** The other way round for a day whose log breaks off: its total says more than the hours up to there. Only where there is a total. */
    fun preferTotal(daily: String, hourly: String, day: LocalDate) {
        val d = day.toEpochDay()
        if (store.ofSource(daily, d, d).none { it.isActive && Series.localDate(it) == day }) return
        store.withdraw(store.ofSource(hourly, d, d).filter { it.isActive && Series.localDate(it) == day }.map { it.id }, now(), Reconcile.BY_SOURCE)
    }

    /** Takes back what [src] said about [key] from [fromMs] on, where another source now says it better. */
    fun giveWay(src: String, key: String, fromMs: Long) {
        val until = store.span()?.last ?: return
        store.withdraw(store.ofSource(src, localDay(fromMs, zone()).toEpochDay() - 1, until).filter { it.isActive && it.key == key && (it.untilMs ?: it.atMs) > fromMs }.map { it.id }, now(), Reconcile.BY_SOURCE)
    }

    // Settling: which device is believed for which stretch.

    var rules: SourceRules
        get() = read(RULES, SourceRules.serializer()) ?: SourceRules()
        set(value) { write(RULES, SourceRules.serializer(), value); settleAll() }

    /** Settles the days that changed and the night after each, or everything when the way of settling is new. */
    fun settleChanged() {
        if (store.text(ALGO) != Resolver.ALGO) return settleAll()
        val days = dirty.flatMapTo(HashSet()) { listOf(it, it.plusDays(1)) }
        keep(settle(days, rules)); if (dirty.isNotEmpty()) settledAll()
    }

    fun settleAll() {
        val days = store.bodyDays().map(::dayOf).flatMapTo(HashSet()) { listOf(it, it.plusDays(1)) } + settled.values.flatMap { it.keys }
        keep(settle(days, rules)); settledAll()
        store.putText(ALGO, Resolver.ALGO)
    }

    /** Works out [days] under [rules], two weeks of readings in memory at a time. Nothing is kept. */
    private fun settle(days: Set<LocalDate>, rules: SourceRules): Map<LocalDate, List<Resolved>> {
        if (days.isEmpty()) return emptyMap()
        val sorted = days.sorted()
        val recorded = store.bodySeen(sorted.first().toEpochDay() - SourceOrder.LOOK_BACK, sorted.last().toEpochDay() + 1)
            .groupBy { Resolver.groupKey(it.key) }.mapValues { (_, r) -> r.groupBy({ it.ref }, { dayOf(it.day) }).mapValues { it.value.toSet() } }
        val resolver = Resolver(SourceOrder(recorded, rules))
        val out = HashMap<LocalDate, List<Resolved>>()
        for (some in sorted.chunked(14)) {
            val rows = store.body(some.first().toEpochDay() - 2, some.last().toEpochDay() + 1).groupBy { Series.localDate(it) }
            for (d in some) out[d] = resolver.day(listOf(d.minusDays(2), d.minusDays(1), d, d.plusDays(1)).flatMap { rows[it].orEmpty() }, d).map { it.resolved }
        }
        return out
    }

    private fun keep(days: Map<LocalDate, List<Resolved>>) {
        if (days.isEmpty()) return
        settled.values.forEach { it.keys.removeAll(days.keys) }
        for ((day, told) in days) told.forEach { settled.getOrPut(it.key) { HashMap() }[day] = it }
        settled.entries.removeAll { it.value.isEmpty() }
        store.settle(days.keys.map { it.toEpochDay() }, days.values.flatten())
    }

    /** What [rules] would do to the last three months, without keeping anything. */
    fun preview(rules: SourceRules): List<RulesPreview> {
        val from = today().minusDays(89)
        val before = settled.values.flatMap { d -> d.values.filter { it.day >= from } }
        return RulesPreview.compare(before, settle(before.mapTo(HashSet()) { it.day }, rules).values.flatten())
    }

    fun settledOn(day: LocalDate): List<Resolved> = settled.values.mapNotNull { it[day] }

    /** One day as lines across time. [key] limits the device lines to one signal. */
    fun lines(day: LocalDate, key: String? = null): DayLines {
        val d = day.toEpochDay()
        return DayLines.of(day, zone(), store.body(d - 1, d + 1) + store.plainReadings(DayLines.PHONE_KEYS, d, d), settledOn(day), key)
    }

    // Choices and what the person makes.

    /** The signals in the person's normal. Null until they choose, when Ebbflow's own choice applies. */
    var chosen: Set<String>?
        get() = store.text(SELECTED)?.let { t -> t.split('\n').filter { it.isNotEmpty() }.toSet() }
        set(value) = store.putText(SELECTED, value?.sorted()?.joinToString("\n"))

    /** The signals the person switched off, one by one. Null in a record from before this was kept. */
    private var unchosen: Set<String>?
        get() = store.text(UNSELECTED)?.let { t -> t.split('\n').filter { it.isNotEmpty() }.toSet() }
        set(value) = store.putText(UNSELECTED, value?.sorted()?.joinToString("\n"))

    /** Only [key] changes. What isn't here now, because its source is stopped or it was joined to another, keeps its place. */
    fun select(key: String, on: Boolean) {
        val yes = chosen; val no = unchosen ?: if (yes == null) emptySet() else keys().filterTo(HashSet()) { byItself(it) && it !in yes }
        chosen = if (on) yes.orEmpty() + key else yes.orEmpty() - key; unchosen = if (on) no - key else no + key
    }

    /** Followed unless the person says otherwise: everything but each single app. */
    private fun byItself(key: String) = !key.startsWith(Signals.APP_MINUTES_PREFIX)
    private fun selected(available: Collection<String>): Set<String> { val yes = chosen; val no = unchosen; return available.filterTo(HashSet()) { if (yes != null && no == null) it in yes else it in yes.orEmpty() || (byItself(it) && it !in no.orEmpty()) } }

    var mine: Mine
        get() = read(MINE, Mine.serializer()) ?: Mine()
        set(value) = write(MINE, Mine.serializer(), value)

    /**
     * Since when what is hidden now has been hidden, by source or signal, and [EVER] for what can't be told any more. A normal kept before
     * that was worked out with it, and is in no file others can read.
     */
    private var hid: Map<String, Long>
        get() = store.text(HID).orEmpty().lines().filter { ' ' in it }.mapNotNull { l -> l.substringBefore(' ').toLongOrNull()?.let { l.substringAfter(' ') to it } }.toMap()
        set(value) = store.putText(HID, value.entries.sortedBy { it.key }.joinToString("\n") { "${it.value} ${it.key}" }.ifEmpty { null })

    /** Now, and not before the last normal that was kept: a clock can have been ahead. */
    private fun hidNow() = maxOf(now(), store.baselines().maxOfOrNull(::made) ?: 0L)

    /** Stops [srcs]: what they wrote is kept, hidden and out of every number, until [resume]. */
    fun withdraw(srcs: List<String>): Int { val n = store.together { owed(); srcs.sumOf { store.withdrawSource(it, now()).also { n -> if (n > 0) hid += it to hidNow() } } }; settleAll(); return n }

    /** Everything has to be settled again. Written down first, so that it is done also when the app is closed halfway. */
    private fun owed() = store.putText(ALGO, null)

    /** Reads [srcs] again: everything they wrote before they were stopped is back. */
    fun resume(srcs: List<String>): Int { val n = store.together { owed(); hid -= srcs.toSet(); srcs.filter { it != Mine.ME }.sumOf { store.resumeSource(it) } }; settleAll(); return n }

    /** Removes what is kept of a sensitive signal that is off, for good. */
    fun dropKept(key: String): Int { val m = mine; if (!m.off(key)) return 0; m.into(listOf(key)).takeIf { it.isNotEmpty() }?.let(store::thinBaselines); hid = hid - key + (EVER to hidNow()); return store.drop(listOf(key)) }

    /** Changes what the person made, in one step. Returns what was there, for an undo. */
    fun change(by: (Mine) -> Mine): Mine {
        apart(); val was = mine; val now = by(was)
        val shut = Signals.SENSITIVE.filter { now.off(it) && !was.off(it) }; if (shut.isNotEmpty()) store.daysOf(shut).keys.takeIf { it.isNotEmpty() }?.let { k -> hid += k.associateWith { hidNow() } }
        val open = Signals.SENSITIVE.filterTo(HashSet()) { !now.off(it) }; if (hid.keys.any { it in open }) hid -= open
        mine = rested(was, now); return was
    }

    /**
     * The days a sensitive signal is off are days nobody was asked about it: no zeros. A habit's stretch ends when its signal goes off, and
     * a new one starts the day it goes on. Off and on again the same day, or an undo, and nothing happened.
     */
    private fun rested(was: Mine, now: Mine): Mine {
        val t = today().toString()
        return if (Signals.SENSITIVE.all { was.off(it) == now.off(it) }) now else now.copy(habits = now.habits.map { h ->
            val before = was.habits.firstOrNull { it.id == h.id }
            when {
                !h.active || h.key !in Signals.SENSITIVE || was.off(h.key) == now.off(h.key) -> h
                now.off(h.key) -> if (h.rested != null) h else h.closed(t)
                before == null || !before.active || before.since != h.since || h.since >= t -> h
                else -> {
                    val until = before.rested ?: lastKnown(h.key) ?: h.since
                    val all = Habit.tidy(before.earlier + h.earlier + "${h.since}/$until")
                    val cut = before.cut + h.cut + if (before.rested == null) setOf(until) else emptySet()
                    if (until == t) h.copy(earlier = all - "${h.since}/$t", cut = cut) else h.copy(since = t, earlier = all, cut = cut)
                }
            }
        })
    }

    /** The last day anything of [key] was written down, or worked out. */
    private fun lastKnown(key: String): String? = (store.plainDays().filter { it.key == key }.map { dayOf(it.day).toString() } + store.baselines().filter { it.signal(key) != null }.map { it.window.until }).maxOrNull()

    /** Once: builds before this one kept normals of a sensitive signal and another together, under the other's name. */
    private fun apart() {
        if (store.text(APART) != null) return
        val files = store.baselines(); val held = mine.into(Signals.SENSITIVE)
        // When something was hidden was not written down either: now, then. What was deleted has left a normal with an id of more than it holds.
        if (files.isNotEmpty()) hid += (store.daysOf(Signals.SENSITIVE.filter(mine::off)).keys + store.withdrawnSources().filter { it != Mine.ME } + if (files.any { !it.whole }) listOf(EVER) else emptyList()).associateWith { hidNow() }
        // Nor when a signal went off: its habits were kept up to the last thing that is known.
        val m = mine; fun open(h: Habit) = h.active && m.off(h.key) && h.how != HabitHow.AUTOMATIC && h.rested == null
        if (m.habits.any(::open)) mine = m.copy(habits = m.habits.map { h -> if (open(h)) h.closed(lastKnown(h.key) ?: h.since, cut = true) else h })
        if (held.isNotEmpty()) store.thinBaselines(held)
        store.putText(APART, "1")
    }

    /** Writes a habit down for [day]. A tick or a scale is one a day, so writing it again changes it; amounts add up. */
    fun log(h: Habit, day: LocalDate, value: Double = if (h.how == HabitHow.AMOUNT) h.step else 1.0): Observation {
        Habits.declare(mine)
        val o = Habits.reading(h, day, value, now(), zone())
        // One a day, whatever hour the reminder has been moved to since.
        if (Habits.single(h)) store.withdraw(logged(h, day).map { it.id }.filter { it != o.id }, now(), Reconcile.BY_PERSON)
        store.replace(listOf(o)); return o
    }

    /** What the person wrote for [h] on [day]. Keep it before [log], for an undo with [unretract]. */
    fun logged(h: Habit, day: LocalDate): List<Observation> = store.ofSource(Mine.ME, day.toEpochDay(), day.toEpochDay()).filter { it.key == h.key && it.isActive }

    /** Takes back everything the person wrote for [h] on [day]. The ids, for an undo with [unretract]. */
    fun unlog(h: Habit, day: LocalDate): List<Observation> {
        val own = logged(h, day)
        store.withdraw(own.map { it.id }, now(), Reconcile.BY_PERSON); return own
    }
    fun unretract(rows: List<Observation>) = store.replace(rows)

    // Working it out.

    private fun keys(): List<String> = available(settled.keys + store.plainSources().map { it.key })

    /** What can be shown. Sensitive signals stay out until each is turned on, also when another app wrote them. */
    private fun available(keys: Set<String>): List<String> {
        val m = mine
        return keys.filterNot { Resolver.isRaw(it) || it == Signals.DAY_LENGTH.key || m.off(it) || it in m.joins }.sorted()
    }

    /** Behaviour that comes back and that the person has not named yet. */
    fun findHabits(a: Analysis): List<FoundHabit> = Habits.find(a, zone(), ::hours)
    fun habits(a: Analysis): HabitsView = HabitsView.of(a, findHabits(a), a.testViews)

    /** One value per signal per day. */
    fun table(): DayTable = table(store.plainDays(), store.plainSources())

    private fun table(totals: List<RecordStore.DayTotal>, sources: List<RecordStore.KeySource>): DayTable {
        val m = mine; Habits.declare(m)
        val covered = store.coverage().mapValues { (_, d) -> d.map(::dayOf) }
        val srcs = sources.groupBy({ it.key }, { it.src })
        // The person was there to write a habit down on the days between two they wrote anything at all, or changed a habit. Much longer
        // without a word than is usual for them, and nobody was there: someone who stops writing has not stopped drinking.
        val there = (totals.filter { !m.off(it.key) && srcs[it.key]?.all { s -> s == Mine.ME } == true }.map { it.day } + m.habits.filterNot { m.off(it.key) }.flatMap { h -> (listOfNotNull(h.since, h.ended) + h.earlier.flatMap { e -> e.split('/') }).filter { it !in h.cut } }.map { LocalDate.parse(it).toEpochDay() }).distinct().sorted()
        // For someone who writes on most days, a day without a word is a day they forgot. Someone who writes on Sundays was there all week.
        val silence = there.zipWithNext { a, b -> (b - a).toDouble() }.takeLast(60).let { g -> if (g.isEmpty()) MIN_SILENCE else if (Stats.median(g) <= 1) 1L else (Stats.quantile(g, 0.9) + 1).toLong().coerceIn(MIN_SILENCE, MAX_SILENCE) }
        fun was(day: LocalDate): Boolean { val d = day.toEpochDay(); val at = there.binarySearch(d); if (at >= 0) return true; val next = -at - 1; return next in 1 until there.size && there[next] - there[next - 1] <= silence }
        fun own(key: String) = m.habits.filter { it.key == key }.flatMap { h -> (LocalDate.parse(h.since).toEpochDay() until (h.ended?.let { LocalDate.parse(it).toEpochDay() } ?: today().toEpochDay())).map(::dayOf) + h.earlier.flatMap { e -> val (from, until) = e.split('/').map(LocalDate::parse); (from.toEpochDay() until until.toEpochDay()).map(::dayOf) } }.filter(::was)
        val plain = totals.filterNot { m.off(it.key) }.groupBy { it.key }.mapValues { (key, rows) ->
            val rollup = Signals.kindOf(key).rollup
            DayTable.withZeros(key, rows.associate { r -> dayOf(r.day) to when (rollup) { DailyRollup.SUM -> r.sum; DailyRollup.MEAN -> r.mean; DailyRollup.LAST -> r.last } },
                srcs[key].orEmpty().flatMapTo(HashSet()) { if (it == Mine.ME) own(key) else if (key in Signals.WRITTEN) emptyList() else covered[it].orEmpty() })
        }
        val body = settled.values.flatMap { it.values }
        val today = today()
        val since = listOfNotNull(plain.values.mapNotNull { it.keys.minOrNull() }.minOrNull(), body.minOfOrNull { it.day }).minOrNull()
        val light = m.latitude?.takeIf { since != null }?.let { mapOf(Signals.DAY_LENGTH.key to Daylight.table(it, since!!, today)) }.orEmpty()
        val table = DayTable.of(body, DayTable(merged(plain, m) + light, totals.associate { it.key to it.unit }), worked(body, today))
        return listOf("exercise.minutes").fold(table) { t, k -> store.text(BLIND + k)?.toLongOrNull()?.let { t.withoutZeros(k, dayOf(it)) } ?: t }
    }

    /**
     * The days on which a workout would have been told. A watch tells them by itself, so its days are the days it was worn: with
     * the watch in a drawer and only the phone counting steps, nobody knows. Started by hand on a phone, any day will do.
     */
    private fun worked(body: List<Resolved>, today: LocalDate): Set<LocalDate> {
        val tellers = body.filter { it.key == "exercise.minutes" && it.value > 0 }.mapNotNull { r -> r.parts.maxByOrNull { it.minutes } }
        val worn = tellers.filter { it.kind != DeviceKind.PHONE && it.kind != DeviceKind.UNKNOWN }.mapTo(HashSet()) { it.device }
        val any = tellers.isEmpty() || tellers.count { it.device !in worn } * 2 >= tellers.size
        return body.mapNotNullTo(HashSet()) { r -> r.day.takeIf { it != today && (any || r.parts.any { p -> p.device in worn } || r.others.any { o -> o.device in worn }) } }
    }

    /** Signals the person joined are one: the one that stays wins where both have a day, but its nothing is no answer to the other's something. */
    private fun merged(plain: Map<String, Map<LocalDate, Double>>, m: Mine): Map<String, Map<LocalDate, Double>> {
        val joins = m.joins; if (joins.isEmpty()) return plain
        val out = plain.toMutableMap()
        joins.forEach { (gone, stays) -> val g = out.remove(gone); if (g != null) { val s = out[stays].orEmpty(); out[stays] = g + s.filter { (d, v) -> v != 0.0 || (g[d] ?: 0.0) == 0.0 } } }
        return out
    }

    /** Readings hour by hour: settled hours for signals several devices record, plain readings for the rest. */
    fun hours(keys: Collection<String>, from: LocalDate, until: LocalDate): List<Observation> {
        val z = zone(); val m = mine
        val (body, plain) = keys.filterNot(m::off).partition(Resolver::settles)
        return body.flatMap { k -> settled[k]?.values.orEmpty().filter { it.day in from..until }.flatMap { it.hourly(z) } } +
            plain.chunked(200).flatMap { store.plainReadings(it, from.toEpochDay(), until.toEpochDay()) }
    }

    /** Readings of a signal that was joined to another count as that one, on days it has none of its own: as the days do. */
    private fun joined(rows: List<Observation>): List<Observation> {
        val m = mine.joins; if (m.isEmpty()) return rows
        val own = rows.filter { it.key in m.values }.mapTo(HashSet()) { it.key to Series.localDate(it) }
        return rows.mapNotNull { o -> val stays = m[o.key]; if (stays == null) o else if (stays to Series.localDate(o) in own) null else o.copy(key = stays) }
    }

    // How far each source has told today.

    /** [src] was read up to [ms]. A count is next to other days only as far as it was read: an app that was not opened since nine knows nothing of the afternoon.
     * [body] is true for the source of steps, sleep and heart: what several devices tell and is settled first. */
    fun readUntil(src: String, ms: Long, body: Boolean = false) { readTo(src, ms); if (body) readTo(Resolver.SRC, ms) }
    /** Never back, and never past now: a mark from a clock that was ahead says nothing. */
    private fun readTo(src: String, ms: Long) { val now = now(); store.putText(UNTIL + src, "${maxOf(minOf(ms, now), readTo(src) ?: Long.MIN_VALUE)}") }
    private fun readTo(src: String): Long? = store.text(UNTIL + src)?.toLongOrNull()?.takeIf { it <= now() }
    private fun hourOf(rows: List<Observation>, hour: Int, today: LocalDate, z: TimeZone): Int {
        val told = rows.mapTo(HashSet()) { it.src }.map { src -> readTo(src)?.let { ms -> if (localDay(ms, z) < today) 0 else localTime(ms, z).hour } ?: hour }
        return minOf(hour, told.maxOrNull() ?: hour)
    }

    /** Since when workouts are not asked for any more. A day without one is then not a day without a workout. */
    fun blind(key: String, on: Boolean) { val was = store.text(BLIND + key); if (on && was == null) store.putText(BLIND + key, "${today().toEpochDay()}") else if (!on && was != null) store.putText(BLIND + key, null) }

    /** [keep] is false halfway through a first import: a normal made of two days is not one to put on record. */
    fun analyse(keep: Boolean = true): Analysis {
        val z = zone(); val today = today(); val at = clock()
        // Closed while a source was being stopped: what was settled still holds it. A phone that is full must still open: done here, and written down next time.
        runCatching { apart() }; if (store.text(ALGO) == null) runCatching { settleAll() }
        if (!opened) opening = store.opening()
        val plainSources = opening?.sources ?: store.plainSources()
        val table = table(opening?.days ?: store.plainDays(), plainSources)
        opening = null
        val available = available(table.keys)
        val selected = selected(available)
        val history = store.baselines(); val previous = history.firstOrNull()
        val recent = joined(hours(selected + mine.joins.filterValues { it in selected }.keys, today.minusWeeks(Perspective.WEEKS), today))
        val snapshot = if (selected.isEmpty()) null else engine.analyse(table, recent, selected, today, z, at, previous)
        var baselines = history
        // What a sensitive signal that is on is joined into is not kept: it would outlive the switch.
        val own = snapshot?.baseline?.without(mine.mixed)
        if (keep && own != null && own.signals.isNotEmpty() && engine.needsNewBaseline(previous, own.signals.map { it.key }, today)) {
            // A phone that is full must still open: the normal is worked out again next time.
            runCatching { store.keepBaseline(own) }
            baselines = listOf(own) + history.filter { it.id != own.id }
        }
        val byKey = recent.groupBy { it.key }; val hour = localTime(at.toEpochMilliseconds(), z).hour
        val cut = HashMap<String, Int>()
        val far = byKey.mapValues { (k, r) ->
            val read = hourOf(r.filter { Series.localDate(it) > today.minusDays(7) }, hour, today, z)
            // A watch hands on what it has when it likes. After its last reading of today nobody knows, and that is not the same as nothing.
            val last = if (Resolver.settles(k)) r.filter { it.res != Resolution.DAY && Series.localDate(it) == today }.maxOfOrNull { Series.localHour(it) } else null
            if (last != null && last < read - 1 && settled[k]?.get(today)?.stretches.orEmpty().maxOfOrNull { it.until }?.let { localTime(it, z) }?.let { it.hour == last && it.minute < 50 } == true) cut[k] = last
            if (last == null) read else minOf(read, last + 1)
        }
        val counts = store.counts()
        val month = today.minusDays(89)
        return Analysis(
            today = today, hour = hour, snapshot = snapshot, days = table,
            resolved = settled.mapValues { it.value.toMap() },
            readings = counts.values.sum(), counts = counts,
            sources = SourceGraph.of(settled.values.flatMap { d -> d.values.filter { it.day >= month } },
                plainSources.filterNot { it.key.startsWith(Signals.APP_MINUTES_PREFIX) || mine.off(it.key) }.map { Triple(it.key, it.src, it.days) }),
            rules = rules, mine = mine, labels = store.labels(), available = available, selected = selected, baselines = baselines,
            hourOf = far, soFar = selected.filter { k -> Signals.kindOf(k).rollup != DailyRollup.LAST && byKey[k].orEmpty().any { it.res != Resolution.DAY } }.associateWith { k -> upTo(byKey.getValue(k), far[k] ?: hour, Signals.kindOf(k).rollup == DailyRollup.SUM) },
            soon = selected.filter { k -> Signals.kindOf(k).rollup == DailyRollup.SUM && byKey[k].orEmpty().any { it.res != Resolution.DAY } }.associateWith { k -> upTo(byKey.getValue(k), (far[k] ?: hour) + 1, true) },
            short = cut.filterKeys { it in selected && Signals.kindOf(it).rollup == DailyRollup.SUM }.mapValues { (k, h) -> upTo(byKey.getValue(k), h, true) },
            hours = byKey, nowMs = at.toEpochMilliseconds(), zone = z,
            hits = Habits.hits(mine) { k -> hours(k, today.minusWeeks(HabitsView.STEADY_WEEKS + 1), today) },
            kept = store.daysOf(Signals.SENSITIVE.filter(mine::off)),
        )
    }

    /** Each day as it stood at [hour]: the sum so far, or the mean level of the same hours. */
    private fun upTo(rows: List<Observation>, hour: Int, sum: Boolean): Map<LocalDate, Double> {
        val total = HashMap<LocalDate, Double>(); val n = HashMap<LocalDate, Int>()
        for (o in rows) if (o.res != Resolution.DAY && o.res != Resolution.PERIOD && Series.localHour(o) < hour) { val d = Series.localDate(o); total[d] = (total[d] ?: 0.0) + o.value; n[d] = (n[d] ?: 0) + 1 }
        return if (sum) total else total.mapValues { (d, v) -> v / n.getValue(d) }
    }

    // Taking it with you.

    /**
     * The record as a personal-data-repo zip or folder, a month of readings in memory at a time.
     *
     * A file anyone can open holds what is on: no readings of a stopped source, none that were taken back, and nothing about a
     * sensitive signal that is off. A [locked] backup also holds what only this phone has: what the person wrote down for a
     * signal that is off, stopped sources, and which readings were taken back. Neither ever holds what a source
     * said about a signal that is off.
     */
    fun export(sink: RepoSink, off: Set<String> = emptySet(), locked: Boolean = false) {
        if (!locked) apart()
        val repo = RepoExport(appVersion, zone(), clock); val m = mine; val a = analyse()
        // What only a stopped source told has readings here and none that count.
        val alive = a.days.keys + store.plainSources().map { it.key } + m.habits.filter { it.how != HabitHow.AUTOMATIC }.map { it.key }
        fun gone(key: String) = !locked && key !in alive
        fun goes(o: Observation) = if (m.off(o.key)) locked && o.src == Mine.ME else locked || o.isActive
        repo.writeManifest(sink)
        val on = store.counts().keys; val devices = if (locked) emptySet() else store.bodySeen(0, Long.MAX_VALUE).mapTo(HashSet()) { it.ref.deviceId }
        repo.writeState(sink, if (locked) EbbflowState(store.labels(), chosen, off, store.coverage().mapValues { EbbflowState.ranges(it.value) }, rules, m, unselected = unchosen, apart = true, hid = hid)
            else EbbflowState(store.labels().filterKeys { !m.off(it) && !gone(it) }, chosen?.filterNotTo(HashSet()) { m.off(it) || gone(it) }?.takeIf { it.isNotEmpty() || chosen!!.isEmpty() }, emptySet(), store.coverage().filterKeys { it in on }.mapValues { EbbflowState.ranges(it.value) }, rules.only(devices, ::gone), m.forOthers(devices, ::gone), unselected = unchosen?.filterNotTo(HashSet()) { m.off(it) || gone(it) }, apart = true))
        store.span()?.let { span ->
            var month = YearMonth.from(dayOf(span.first)); val last = YearMonth.from(dayOf(span.last))
            while (month <= last) {
                store.between(month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay()).filter(::goes).groupBy { it.src }.byKey().forEach { (src, rows) -> repo.writeStream(sink, src, month, rows) }
                month = month.plusMonths(1)
            }
        }
        // Today's own normal is worked out from what counts now. One from before something was hidden is not: it stays here.
        val fresh = a.snapshot?.baseline?.without(m.mixed)?.takeIf { !locked && it.signals.isNotEmpty() }; val since = if (locked) null else hid.values.maxOrNull()
        val normals = a.baselines.filter { f -> f.id != fresh?.id && (since == null || made(f) > since) }.map { f -> f.without(f.signals.map { it.key }.filter { m.off(it) || gone(it) }) } + listOfNotNull(fresh)
        val ids = normals.mapTo(HashSet()) { it.id }
        repo.writeMetrics(sink, a.days, a.today)
        repo.writeResolved(sink, settled.values.flatMap { it.values }, a.sources)
        repo.writeBaselines(sink, normals.filter { it.signals.isNotEmpty() }.distinctBy { it.id }.map { f -> if (f.supersedes in ids) f else f.copy(supersedes = null) })
        repo.writeDerived(sink, a.snapshot?.changes.orEmpty(), a.snapshot?.graph)
    }

    /**
     * Brings an export or an opened backup into the record. Readings already here are left as they are, so the
     * same file can be restored twice. Habits, tests, named days and rules of both are kept; where they speak about the same thing,
     * this phone wins. A backup never switches a sensitive signal on where the person has made choices of their own: what a
     * source said about one that is off is left out and counted, what the person wrote down is kept, hidden.
     * [stopped] are the sources stopped on this phone: what they wrote comes in hidden. A source that was stopped where the file was made
     * stays stopped, unless this phone is reading it: [RepoImport.Summary.stopped] names them, for the app to show as stopped. All of it
     * happens, or none.
     */
    fun restore(file: ByteSource, stopped: Set<String> = emptySet()): RepoImport.Summary {
        var state: EbbflowState? = null; val own = store.text(MINE) != null
        val had = keys().toHashSet(); val yes = chosen; val no = unchosen ?: yes?.let { y -> had.filterTo(HashSet()) { byItself(it) && it !in y } }
        val here = store.counts().keys; val halted = HashSet<String>(); val out = HashMap<String, Int>(); val wait = ArrayList<Observation>(); val normals = ArrayList<BaselineFile>(); val shy = HashSet<String>(); val last = HashMap<String, LocalDate>(); apart()
        // The days the person wrote something here, and there.
        val ownDays = store.ofSource(Mine.ME, Long.MIN_VALUE, Long.MAX_VALUE).mapTo(HashSet()) { Series.localDate(it) }; var there: LocalDate? = null
        val summary = store.together {
            owed()
            val latest = HashMap<String, Long>()
            fun keep(rows: List<Observation>, m: Mine) {
                // Taken back here because the source no longer had it, and still in the backup: the person asks for it again.
                rows.filter { it.retractedBy != Reconcile.BY_SOURCE && it.src != Mine.ME }.groupBy { it.src }.forEach { (src, own) -> latest[src] = maxOf(latest[src] ?: 0L, own.maxOf { it.atMs })
                    if (src in stopped) return@forEach
                    val back = store.withdrawnAmong(own.filter { it.isActive }.map { it.id }).toHashSet(); if (back.isNotEmpty()) { val d = own.map { Series.localDate(it).toEpochDay() }; store.replace(store.ofSource(src, d.min(), d.max()).filter { it.id in back && it.retractedBy == Reconcile.BY_SOURCE }.map { it.copy(retractedAtMs = null, retractedBy = null) }) } }
                val (yes, no) = rows.partition { it.src == Mine.ME || !m.off(it.key) }
                // The person's own words about something that is off here are kept, and not shown: that is told too.
                (no + rows.filter { it.src == Mine.ME && it.isActive && m.off(it.key) }).forEach { out[it.key] = (out[it.key] ?: 0) + 1 }
                store.insert(yes.map { o -> when {
                    o.src == Mine.ME || (o.retractedBy == Reconcile.BY_SOURCE) -> o
                    o.src in stopped -> if (o.isActive) o.copy(retractedAtMs = now(), retractedBy = Reconcile.BY_PERSON) else o
                    // Stopped where the file was made: it stays so, unless it is being read here.
                    o.retractedBy == Reconcile.BY_PERSON && o.src !in here -> o.also { halted += o.src }
                    else -> if (o.retractedBy == Reconcile.BY_PERSON) o.copy(retractedAtMs = null, retractedBy = null) else o
                } })
            }
            val s = RepoImport().read(file, object : RepoImport.Keeper {
                override fun readings(rows: List<Observation>) {
                    rows.forEach { if (it.src == Mine.ME && it.isActive) { val d = Series.localDate(it); there = maxOf(there ?: d, d) }; if (it.key in Signals.SENSITIVE) { shy += it.key; val d = Series.localDate(it); if (last[it.key].let { l -> l == null || l < d }) last[it.key] = d }; if (it.retractedBy == Reconcile.BY_PERSON && it.src != Mine.ME) shy += it.src }
                    val m = if (own) mine else state?.mine
                    // Whether a sensitive signal is on may only be told later in the file.
                    if (m != null) keep(rows, m) else { val (later, now) = rows.partition { it.key in Signals.SENSITIVE }; wait += later; keep(now, Mine()) }
                }
                override fun baseline(file: BaselineFile) { normals += file }
                override fun state(s: EbbflowState) { state = s }
            })
            keep(wait, if (own) mine else state?.mine ?: Mine())
            // Earlier builds kept normals of a sensitive signal and another together.
            val on = if (own) mine else state?.mine ?: Mine(); val both = state?.takeIf { !it.apart }?.mine?.into(Signals.SENSITIVE).orEmpty()
            val made = store.baselines().mapTo(HashSet()) { it.at }
            normals.filter { it.at !in made }.forEach { f -> f.without(Signals.SENSITIVE.filter(on::off) + both).takeIf { it.signals.isNotEmpty() }?.let(store::keepBaseline) }
            // What was hidden where the file was made, and what is hidden here, was in them.
            val then = state?.hid.orEmpty().filterKeys { '\n' !in it }.mapValues { minOf(it.value, hidNow()) }; val shut = normals.flatMapTo(HashSet()) { f -> f.signals.map { it.key }.filter(on::off) } + latest.keys.filter { it in stopped }
            hid = (hid.keys + then.keys).associateWith { maxOf(hid[it] ?: 0L, then[it] ?: 0L) } + shut.associateWith { hidNow() } + (if (normals.isNotEmpty() && state?.apart != true) (if (normals.any { !it.whole }) shy + EVER else shy).associateWith { hidNow() } else emptyMap())
            state?.let { took ->
                val here = store.labels().keys
                store.putLabels(took.labels.filterKeys { it !in here })
                took.coverage.forEach { (src, ranges) -> store.cover(src, EbbflowState.days(ranges)) }
                if (yes == null && no == null) { chosen = took.selected; unchosen = took.unselected } else {
                    // A switch that was touched on this phone wins. What is new to it comes as it was in the file.
                    val off = took.unselected ?: took.selected?.let { t -> keys().filterTo(HashSet()) { byItself(it) && it !in t && it !in had } }
                    chosen = yes.orEmpty() + took.selected.orEmpty().filter { it !in no.orEmpty() }; unchosen = no.orEmpty() + off.orEmpty().filter { it !in yes.orEmpty() }
                }
                took.rules?.let { r -> write(RULES, SourceRules.serializer(), if (store.text(RULES) == null) r else rules.with(r)) }
                // Which apps may read is asked on every phone anew.
                took.mine?.let { 
                    val today = today(); val made = (s.made?.let(LocalDate::parse) ?: s.lastMs?.let { ms -> localDay(ms, zone()) } ?: today).let { d ->
                        // Two phones side by side: what was written here after the last word there was not asked there.
                        val word = there; if (word != null && ownDays.any { it > word && it < d }) word.plusDays(1) else d }.let { minOf(it, today) }
                    val known = { key: String -> listOfNotNull(last[key], normals.filter { f -> f.signal(key) != null }.maxOfOrNull { f -> f.window.until }?.let(LocalDate::parse)).maxOrNull()?.let { d -> minOf(d, today) } }
                    // And the other way round, for a phone that comes back into use.
                    val word = there; val here = ownDays.maxOrNull()
                    if (own && word != null && here != null && word > here) { val m = mine; mine = m.copy(habits = m.habits.map { h -> val end = maxOf("${here.plusDays(1)}", h.since); if (!h.active || h.how == HabitHow.AUTOMATIC || m.off(h.key) || end >= "$today") h else h.closed(end, cut = true).let { it.copy(since = "$today", cut = it.cut + "$today") } }) }
                    mine = if (own) mine.with(it, today, made, known) else it.moved(today, made, known) }
            }
            // What is read here, or on here, hides nothing.
            val still = store.withdrawnSources().toHashSet() + Signals.SENSITIVE.filter(mine::off) + EVER; if (hid.keys.any { it !in still }) hid = hid.filterKeys { it in still }
            latest.forEach { (src, at) -> if (at >= (store.text(HELD + src)?.toLongOrNull() ?: Long.MIN_VALUE)) store.putText(HELD + src, "${at + 1}") }
            // A backup knows its day up to its last reading. The rest of it is for this phone to read.
            (latest + listOfNotNull(latest.values.maxOrNull()?.let { Resolver.SRC to it })).forEach { (src, at) -> readTo(src, at) }
            s
        }
        settleAll()
        return summary.copy(leftOut = out, stopped = halted, off = state?.off.orEmpty())
    }

    private fun made(f: BaselineFile): Long = runCatching { kotlinx.datetime.Instant.parse(f.at).toEpochMilliseconds() }.getOrDefault(0L)
    private fun <T> read(name: String, of: kotlinx.serialization.KSerializer<T>): T? = store.text(name)?.let { runCatching { JSON.decodeFromString(of, it) }.getOrNull() }
    private fun <T> write(name: String, of: kotlinx.serialization.KSerializer<T>, value: T) = store.putText(name, JSON.encodeToString(of, value))

    companion object {
        /** Before this moment, per source, the record may hold more than the source does: it was restored. */
        private const val HELD = "held:"
        /** Names of the ledger's texts in the store. */
        const val RULES = "rules"
        const val SELECTED = "selected"
        private const val UNTIL = "until:"
        private const val APART = "normals.apart"
        private const val HID = "normals.hid"
        private const val EVER = "ever"
        private const val BLIND = "blind:"
        private const val DIRTY = "unsettled"
        private const val UNSELECTED = "unselected"
        const val MINE = "mine"
        /** Days without a word after which the person was not there: by how they write, and never more than a week. */
        private const val MIN_SILENCE = 4L
        private const val MAX_SILENCE = 8L
        private const val ALGO = "settled.algo"
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** Looks through an export without keeping anything: what is in it, or why it cannot be used ([NotARecord]). */
        fun check(file: ByteSource): RepoImport.Summary = RepoImport().read(file)
    }
}

/** Everything the screens draw, worked out in one pass. */
class Analysis(
    val today: LocalDate, val hour: Int,
    /** Null when no signal is chosen. */
    val snapshot: RhythmSnapshot?,
    val days: DayTable,
    /** The settled days with who told them and why, for signals several devices record. */
    val resolved: Map<String, Map<LocalDate, Resolved>>,
    val readings: Long, val counts: Map<String, Long>,
    val sources: SourceGraph,
    val rules: SourceRules, val mine: Mine, val labels: Map<String, String>,
    val available: List<String>, val selected: Set<String>,
    val baselines: List<BaselineFile>,
    /** Each recent day up to the hour it is now: counts so far, levels over the same hours. A day without a reading by then is missing. */
    val soFar: Map<String, Map<LocalDate, Double>> = emptyMap(),
    /** The hour up to which each signal was read today. */
    val hourOf: Map<String, Int> = emptyMap(),
    /** Counts up to the end of the hour it is now: what is only low because this hour is still going is not low. */
    val soon: Map<String, Map<LocalDate, Double>> = emptyMap(),
    /** The same before the last hour a watch handed over, where it stopped partway through it. */
    val short: Map<String, Map<LocalDate, Double>> = emptyMap(),
    private val hours: Map<String, List<Observation>> = emptyMap(),
    val nowMs: Long = 0L, val zone: TimeZone = TimeZone.UTC,
    /** Sensitive signals that are off and still have readings on this phone: on how many days. */
    val kept: Map<String, Int> = emptyMap(),
    /** Habits that were found at a time of day: whether each day had one then. */
    val hits: Map<String, Map<LocalDate, Boolean>> = emptyMap(),
) {
    /** The day hour by hour: amounts, or the mean level. Null where there is no reading. */
    fun hoursOf(key: String, day: LocalDate): List<Double?> {
        val own = hours[key].orEmpty().filter { it.res != Resolution.DAY && Series.localDate(it) == day }.groupBy { Series.localHour(it) }
        val sum = Signals.kindOf(key).rollup == DailyRollup.SUM
        return List(24) { h -> own[h]?.let { r -> if (sum) r.sumOf { it.value } else r.map { it.value }.average() } }
    }
    /**
     * The night that ended today may not be over: it ended a while before this person gets up, less than three hours ago. Up with
     * a child, or awake: nothing can be said of it yet.
     */
    internal fun nightOpen(others: List<LocalDate>): Boolean {
        val told = resolved["sleep.minutes"] ?: return false; val end = told[today]?.stretches?.maxOfOrNull { it.until } ?: return false
        if (nowMs - end >= 3 * 3_600_000L) return false
        val at = localTime(nowMs, zone).let { it.hour * 60 + it.minute }
        val up = others.mapNotNull { d -> told[d]?.stretches?.maxOfOrNull { it.until }?.let { localTime(it, zone) }?.let { it.hour * 60 + it.minute } }
        return at < (if (up.size < 3) 6.0 * 60 else Stats.median(up.map { it.toDouble() }) - 30)
    }
    /** From this day on the hours are at hand; of days before it only what the whole day came to. */
    internal val hoursFrom: LocalDate get() = today.minusWeeks(Perspective.WEEKS)
    /** Days that were told as one sum. What of it fell before noon nobody knows. */
    internal fun withoutHours(key: String): Set<LocalDate> = hours[key].orEmpty().groupBy { Series.localDate(it) }.filterValues { r -> r.all { it.res == Resolution.DAY } }.keys
    /** The mean of [key] on [day], and on [others], over the hours [day] has. A watch that was off all afternoon tells of a calm morning, not of a calm day. */
    fun sameHours(key: String, day: LocalDate, others: List<LocalDate>): Pair<Double, List<Pair<LocalDate, Double>>>? {
        val own = hours[key].orEmpty().filter { it.res != Resolution.DAY }.groupBy { Series.localDate(it) }
        fun of(d: LocalDate) = own[d]?.groupBy { Series.localHour(it) }?.mapValues { (_, r) -> r.map { it.value }.average() }
        val here = of(day) ?: return null
        // A run and nothing else is not the day.
        if (here.size < 6) return Double.NaN to emptyList()
        return here.values.average() to others.mapNotNull { d -> of(d)?.filterKeys { it in here }?.takeIf { it.size >= 0.7 * here.size }?.let { d to it.values.average() } }
    }
    val views: Views by lazy { Views(this) }

    /** A second count of the same thing: the phone's own screen log is exact, so app use steps back. Kept in the record and the normal, shown once. */
    val twice: Set<String> = buildSet {
        fun there(k: String) = k in selected && k !in mine.hidden && k in days.keys
        if (there("phone.screen.minutes")) add("screen.minutes"); if (there("hrv.rmssd")) add("hrv.sdnn")
    }

    /** The links and how far each one climbed, the surest first. Worked out when it is first asked for: not on the main thread. */
    val links: List<LinkFinding> by lazy {
        LinkStudy(days, mine, today.minusDays(1)).study(snapshot?.graph?.edges.orEmpty().filter { it.a !in twice && it.b !in twice }).sortedWith(compareByDescending<LinkFinding> { it.explainedBy == null }.thenByDescending { it.step }.thenByDescending { kotlin.math.abs(it.effect) })
    }
    val tests: List<TestResult> by lazy { mine.shownTests().map { SelfTests.result(it, days, today) } }
    val linkViews: List<LinkView> by lazy { links.map { LinkView.of(it, this, tests) } }
    val testViews: List<TestView> by lazy { tests.map { TestView.of(it, this) }.reversed() }

    /** A link's step, with a test of it counted. */
    fun stepOf(f: LinkFinding): Step = if (tests.any { it.verdict == Verdict.LIKELY && it.test.from == f.a && it.test.result == f.b && it.test.lag == f.lag }) Step.E5 else f.step

    fun labelOf(key: String): String = if (key.startsWith("kind:")) key.removePrefix("kind:").let { id -> mine.allKinds().firstOrNull { it.id == id }?.label ?: id } else mine.names[key] ?: labels[key] ?: Signals.kindOf(key).label
}
