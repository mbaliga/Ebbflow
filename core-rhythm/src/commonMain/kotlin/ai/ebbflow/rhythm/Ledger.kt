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
    private val dirty = HashSet<LocalDate>()

    /** Settled days by signal, in step with the store. */
    private val settled: HashMap<String, HashMap<LocalDate, Resolved>> by lazy {
        HashMap<String, HashMap<LocalDate, Resolved>>().also { all -> store.settled().forEach { all.getOrPut(it.key) { HashMap() }[it.day] = it } }
    }

    fun today(): LocalDate = localDay(clock().toEpochMilliseconds(), zone())
    private fun now() = clock().toEpochMilliseconds()

    // Bringing readings in.

    /** Adds readings that never change once written. */
    fun add(rows: List<Observation>, labels: Map<String, String> = emptyMap()) {
        if (rows.isNotEmpty()) { store.insert(rows); rows.forEach { if (Resolver.isBody(it.key)) dirty += Series.localDate(it) } }
        if (labels.isNotEmpty()) store.putLabels(labels)
    }

    /** Adds readings a source may serve again with a grown value. What the person withdrew stays withdrawn. */
    fun addNewest(rows: List<Observation>, labels: Map<String, String> = emptyMap()) {
        val gone = store.withdrawnAmong(rows.map { it.id }).toHashSet()
        val fresh = rows.filter { it.id !in gone }
        if (fresh.isNotEmpty()) { store.replace(fresh); fresh.forEach { if (Resolver.isBody(it.key)) dirty += Series.localDate(it) } }
        if (labels.isNotEmpty()) store.putLabels(labels)
    }

    /**
     * Brings the record in line with a stretch of time that was read again from its source: added, edited and
     * deleted readings. [fresh] is all the source has between [from] and [until] of the keys it [owns].
     */
    fun follow(src: String, from: Long, until: Long, fresh: List<Observation>, owns: (String) -> Boolean = { true }) {
        val z = zone()
        val own = fresh.filter { it.atMs in from until until }
        val stored = store.ofSource(src, localDay(from, z).toEpochDay() - 1, localDay(until, z).toEpochDay() + 1).filter { owns(it.key) && it.atMs in from until until }
        val plan = Reconcile.plan(stored, own)
        store.replace(plan.write)
        store.withdraw(plan.withdraw, now(), Reconcile.BY_SOURCE)
        val gone = plan.withdraw.toHashSet()
        (plan.write + stored.filter { it.id in gone }).forEach { dirty += Series.localDate(it) }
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

    // Settling: which device is believed for which stretch.

    var rules: SourceRules
        get() = read(RULES, SourceRules.serializer()) ?: SourceRules()
        set(value) { write(RULES, SourceRules.serializer(), value); settleAll() }

    /** Settles the days that changed and the night after each, or everything when the way of settling is new. */
    fun settleChanged() {
        if (store.text(ALGO) != Resolver.ALGO) return settleAll()
        val days = dirty.flatMapTo(HashSet()) { listOf(it, it.plusDays(1)) }
        keep(settle(days, rules)); dirty.clear()
    }

    fun settleAll() {
        val days = store.bodyDays().map(::dayOf).flatMapTo(HashSet()) { listOf(it, it.plusDays(1)) } + settled.values.flatMap { it.keys }
        keep(settle(days, rules)); dirty.clear()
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

    fun select(key: String, on: Boolean) { val now = selected(keys()); chosen = if (on) now + key else now - key }

    private fun selected(available: Collection<String>): Set<String> = (chosen ?: available.filterNotTo(HashSet()) { it.startsWith(Signals.APP_MINUTES_PREFIX) }).filterTo(HashSet()) { it in available }

    var mine: Mine
        get() = read(MINE, Mine.serializer()) ?: Mine()
        set(value) = write(MINE, Mine.serializer(), value)

    /** Withdraws everything [srcs] wrote. The rows stay in the export with the moment they were withdrawn. */
    fun withdraw(srcs: List<String>): Int { val n = srcs.sumOf { store.withdrawSource(it, now()) }; settleAll(); return n }

    // Working it out.

    private fun keys(): List<String> = (settled.keys + store.plainSources().map { it.key }).distinct().filterNot(Resolver::isRaw).sorted()

    /** One value per signal per day. */
    fun table(): DayTable {
        val covered = store.coverage().mapValues { (_, d) -> d.map(::dayOf) }
        val srcs = store.plainSources().groupBy({ it.key }, { it.src })
        val totals = store.plainDays()
        val plain = totals.groupBy { it.key }.mapValues { (key, rows) ->
            val rollup = Signals.kindOf(key).rollup
            DayTable.withZeros(key, rows.associate { r -> dayOf(r.day) to when (rollup) { DailyRollup.SUM -> r.sum; DailyRollup.MEAN -> r.mean; DailyRollup.LAST -> r.last } },
                srcs[key].orEmpty().flatMapTo(HashSet()) { covered[it].orEmpty() })
        }
        val body = settled.values.flatMap { it.values }
        val today = today()
        return DayTable.of(body, DayTable(plain, totals.associate { it.key to it.unit }), body.mapNotNullTo(HashSet()) { r -> r.day.takeIf { it != today } })
    }

    /** Readings hour by hour: settled hours for signals several devices record, plain readings for the rest. */
    fun hours(keys: Collection<String>, from: LocalDate, until: LocalDate): List<Observation> {
        val z = zone()
        val (body, plain) = keys.partition(Resolver::settles)
        return body.flatMap { k -> settled[k]?.values.orEmpty().filter { it.day in from..until }.flatMap { it.hourly(z) } } +
            plain.chunked(200).flatMap { store.plainReadings(it, from.toEpochDay(), until.toEpochDay()) }
    }

    fun analyse(): Analysis {
        val z = zone(); val today = today(); val at = clock()
        val table = table()
        val available = table.keys.filterNot(Resolver::isRaw).sorted()
        val selected = selected(available)
        val history = store.baselines(); val previous = history.firstOrNull()
        val recent = hours(selected, today.minusWeeks(Perspective.WEEKS), today)
        val snapshot = if (selected.isEmpty()) null else engine.analyse(table, recent, selected, today, z, at, previous)
        var baselines = history
        if (snapshot != null && snapshot.baseline.signals.isNotEmpty() && engine.needsNewBaseline(previous, snapshot.baseline.signals.map { it.key }, today)) {
            store.keepBaseline(snapshot.baseline)
            baselines = listOf(snapshot.baseline) + history.filter { it.id != snapshot.baseline.id }
        }
        val byKey = recent.groupBy { it.key }; val hour = localTime(at.toEpochMilliseconds(), z).hour
        val counts = store.counts()
        val month = today.minusDays(89)
        return Analysis(
            today = today, hour = hour, snapshot = snapshot, days = table,
            resolved = settled.mapValues { it.value.toMap() },
            perspectives = selected.mapNotNull { k -> Perspective.of(table, k, today, byKey[k].orEmpty(), hour)?.let { k to it } }.toMap(),
            readings = counts.values.sum(), counts = counts,
            sources = SourceGraph.of(settled.values.flatMap { d -> d.values.filter { it.day >= month } },
                store.plainSources().filterNot { it.key.startsWith(Signals.APP_MINUTES_PREFIX) }.map { Triple(it.key, it.src, it.days) }),
            rules = rules, mine = mine, labels = store.labels(), available = available, selected = selected, baselines = baselines,
        )
    }

    // Taking it with you.

    /** Everything as a personal-data-repo zip or folder, a month of readings in memory at a time. Withdrawn readings are written too. */
    fun export(sink: RepoSink, off: Set<String> = emptySet()) {
        val repo = RepoExport(appVersion, zone(), clock)
        repo.writeManifest(sink)
        repo.writeState(sink, EbbflowState(store.labels(), chosen, off, store.coverage().mapValues { EbbflowState.ranges(it.value) }, rules, mine))
        store.span()?.let { span ->
            var month = YearMonth.from(dayOf(span.first)); val last = YearMonth.from(dayOf(span.last))
            while (month <= last) {
                store.between(month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay()).groupBy { it.src }.byKey().forEach { (src, rows) -> repo.writeStream(sink, src, month, rows) }
                month = month.plusMonths(1)
            }
        }
        val a = analyse()
        repo.writeMetrics(sink, a.days)
        repo.writeResolved(sink, settled.values.flatMap { it.values }, a.sources)
        repo.writeBaselines(sink, a.baselines)
        repo.writeDerived(sink, a.snapshot?.changes.orEmpty(), a.snapshot?.graph)
    }

    /**
     * Brings an export or an opened backup into the record. Readings already here are left as they are, so the
     * same file can be restored twice, and what the person withdrew stays withdrawn. Choices made here win.
     * All of it happens, or none.
     */
    fun restore(file: ByteSource): RepoImport.Summary {
        var state: EbbflowState? = null
        val summary = store.together {
            RepoImport().read(file, object : RepoImport.Keeper {
                override fun readings(rows: List<Observation>) = store.insert(rows)
                override fun baseline(file: BaselineFile) = store.keepBaseline(file)
                override fun state(s: EbbflowState) { state = s }
            })
        }
        state?.let { s ->
            val here = store.labels().keys
            store.putLabels(s.labels.filterKeys { it !in here })
            s.coverage.forEach { (src, ranges) -> store.cover(src, EbbflowState.days(ranges)) }
            if (chosen == null) chosen = s.selected
            if (store.text(RULES) == null) s.rules?.let { write(RULES, SourceRules.serializer(), it) }
            if (store.text(MINE) == null) s.mine?.let { mine = it }
        }
        settleAll()
        return summary
    }

    private fun <T> read(name: String, of: kotlinx.serialization.KSerializer<T>): T? = store.text(name)?.let { runCatching { JSON.decodeFromString(of, it) }.getOrNull() }
    private fun <T> write(name: String, of: kotlinx.serialization.KSerializer<T>, value: T) = store.putText(name, JSON.encodeToString(of, value))

    companion object {
        /** Names of the ledger's texts in the store. */
        const val RULES = "rules"
        const val SELECTED = "selected"
        const val MINE = "mine"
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
    val perspectives: Map<String, DayInPerspective>,
    val readings: Long, val counts: Map<String, Long>,
    val sources: SourceGraph,
    val rules: SourceRules, val mine: Mine, val labels: Map<String, String>,
    val available: List<String>, val selected: Set<String>,
    val baselines: List<BaselineFile>,
) {
    fun labelOf(key: String): String = mine.names[key] ?: labels[key] ?: Signals.kindOf(key).label
}
