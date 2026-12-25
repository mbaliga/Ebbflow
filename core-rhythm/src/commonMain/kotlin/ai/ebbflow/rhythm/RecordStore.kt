package ai.ebbflow.rhythm

/**
 * What the engine needs from a platform's database. Calls block, come one at a time and never on the
 * platform's main thread. Days are epoch days in the zone each reading was taken in ([Series.localDate]).
 *
 * [MemoryStore] shows what each call means, and `StoreContract` in the tests checks a new one against it.
 */
interface RecordStore {
    /** All of [work] is kept, or none of it. */
    fun <T> together(work: () -> T): T

    /** Adds readings. One whose id is already there is left as it is. */
    fun insert(rows: List<Observation>)
    /** Adds readings, in the place of any with the same id. */
    fun replace(rows: List<Observation>)
    /** Marks readings as withdrawn. Nothing is deleted. */
    fun withdraw(ids: List<String>, atMs: Long, by: String)
    /** Every active reading of one source, withdrawn by the person. How many there were. */
    fun withdrawSource(src: String, atMs: Long): Int

    /** Undoes [withdrawSource]: every reading of one source that the person withdrew stands again. How many there were. */
    fun resumeSource(src: String): Int
    /** The sources with readings that the person withdrew. */
    fun withdrawnSources(): List<String>
    /** Removes every reading of [keys] for good, and those signals from every kept Baseline. How many readings there were. */
    fun drop(keys: Collection<String>): Int

    /** On how many days there is anything of each of [keys], withdrawn or not: what [drop] would remove. */
    fun daysOf(keys: Collection<String>): Map<String, Int>

    /** Every reading of whole days, withdrawn ones too, oldest first. */
    fun between(from: Long, until: Long): List<Observation>
    fun ofSource(src: String, from: Long, until: Long): List<Observation>
    /** Which of [ids] are withdrawn. */
    fun withdrawnAmong(ids: List<String>): List<String>
    /** Active readings of the signals several devices record ([Resolver.settles] and the raw rows behind them), oldest first. */
    fun body(from: Long, until: Long): List<Observation>
    /** Which source recorded which of those signals on which day. */
    fun bodySeen(from: Long, until: Long): List<Seen>
    fun bodyDays(): List<Long>
    /**
     * Every other signal: sum, mean and last reading of each day. Readings a newer one supersedes, and periods, do not count. The last
     * reading has to be right only for signals told by it ([DailyRollup.LAST]). */
    fun plainDays(): List<DayTotal>
    fun plainSources(): List<KeySource>
    fun plainReadings(keys: Collection<String>, from: Long, until: Long): List<Observation>
    /** The first and the last day with a reading. */
    fun span(): LongRange?
    /** Active readings per source. */
    fun counts(): Map<String, Long>
    fun latestAt(src: String): Long?

    fun settled(): List<Resolved>

    /** What opening the record takes, all of it at once. A store that can read side by side does that here. */
    fun opening(): Opening = Opening(settled(), plainDays(), plainSources())
    /** Puts [rows] in the place of everything settled on [days]. */
    fun settle(days: Collection<Long>, rows: List<Resolved>)

    fun cover(src: String, days: Collection<Long>)
    fun coverage(): Map<String, Collection<Long>>

    /** Keeps a Baseline file; one with the same id is left as it is. */
    fun keepBaseline(file: BaselineFile)
    fun dropBaselines(ids: Collection<String>)
    /** Takes [keys] out of every kept Baseline, and leaves their readings. */
    fun thinBaselines(keys: Collection<String>) {
        val all = baselines(); val less = all.filter { f -> f.signals.any { it.key in keys } }.associate { it.id to it.without(keys) }; if (less.isEmpty()) return
        // Nor may the next one still name the old id.
        val rest = all.filter { it.id in less || it.supersedes in less }
        dropBaselines(rest.map { it.id })
        rest.map { f -> (less[f.id] ?: f).copy(supersedes = f.supersedes?.let { s -> if (s in less) less.getValue(s).takeIf { it.signals.isNotEmpty() }?.id else s }) }.filter { it.signals.isNotEmpty() }.asReversed().forEach(::keepBaseline)
    }
    /** Newest first. */
    fun baselines(): List<BaselineFile>

    fun putLabels(labels: Map<String, String>)
    fun labels(): Map<String, String>

    /** Small texts by name: rules, choices, and what the person makes. Null removes one. */
    fun text(name: String): String?
    fun putText(name: String, text: String?)

    /** Everything gone, for "delete everything". */
    fun clear()

    data class Seen(val key: String, val ref: SourceRef, val day: Long)
    class Opening(val settled: List<Resolved>, val days: List<DayTotal>, val sources: List<KeySource>)
    data class DayTotal(val key: String, val day: Long, val sum: Double, val mean: Double, val last: Double, val unit: String)
    data class KeySource(val key: String, val src: String, val days: Int)
}

/** The record in memory. For tests, samples and very small records. */
class MemoryStore : RecordStore {
    private val rows = LinkedHashMap<String, Observation>()
    private val told = HashMap<Pair<String, Long>, Resolved>()
    private val covered = HashMap<String, MutableSet<Long>>()
    private val files = LinkedHashMap<String, BaselineFile>()
    private val names = HashMap<String, String>()
    private val texts = HashMap<String, String>()

    private fun day(o: Observation) = Series.localDate(o).toEpochDay()
    private fun active() = rows.values.toList().activeOnly()
    private fun plain() = active().filter { !Resolver.isBody(it.key) && it.res != Resolution.PERIOD }

    override fun <T> together(work: () -> T): T {
        val a = LinkedHashMap(rows); val f = LinkedHashMap(files)
        try { return work() } catch (e: Throwable) { rows.clear(); rows.putAll(a); files.clear(); files.putAll(f); throw e }
    }
    override fun insert(rows: List<Observation>) = rows.forEach { if (it.id !in this.rows) this.rows[it.id] = it }
    override fun replace(rows: List<Observation>) = rows.forEach { this.rows[it.id] = it }
    override fun withdraw(ids: List<String>, atMs: Long, by: String) = ids.forEach { id -> rows[id]?.let { rows[id] = it.copy(retractedAtMs = atMs, retractedBy = by) } }
    override fun withdrawSource(src: String, atMs: Long): Int = rows.values.filter { it.src == src && it.isActive }.also { l -> withdraw(l.map { it.id }, atMs, Reconcile.BY_PERSON) }.size
    override fun resumeSource(src: String): Int = rows.values.filter { it.src == src && it.retractedBy == Reconcile.BY_PERSON }.onEach { rows[it.id] = it.copy(retractedAtMs = null, retractedBy = null) }.size
    override fun withdrawnSources() = rows.values.filter { it.retractedBy == Reconcile.BY_PERSON }.map { it.src }.distinct()
    override fun daysOf(keys: Collection<String>) = rows.values.filter { it.key in keys }.groupBy { it.key }.mapValues { (_, l) -> l.map(::day).distinct().size }
    override fun drop(keys: Collection<String>): Int {
        thinBaselines(keys)
        val gone = rows.values.filter { it.key in keys }; gone.forEach { rows.remove(it.id) }; return gone.size
    }
    override fun between(from: Long, until: Long) = rows.values.filter { day(it) in from..until }.sortedBy { it.atMs }
    override fun ofSource(src: String, from: Long, until: Long) = rows.values.filter { it.src == src && day(it) in from..until }
    override fun withdrawnAmong(ids: List<String>) = ids.filter { rows[it]?.isActive == false }
    override fun body(from: Long, until: Long) = active().filter { Resolver.isBody(it.key) && day(it) in from..until }.sortedBy { it.atMs }
    override fun bodySeen(from: Long, until: Long) = body(from, until).map { RecordStore.Seen(it.key, SourceRef.of(it), day(it)) }.distinct()
    override fun bodyDays() = active().filter { Resolver.isBody(it.key) }.map(::day).distinct().sorted()
    override fun plainDays() = plain().groupBy { it.key to day(it) }.map { (k, l) -> RecordStore.DayTotal(k.first, k.second, l.sumOf { it.value }, l.map { it.value }.average(), l.maxBy { it.atMs }.value, l.first().unit) }
    override fun plainSources() = plain().groupBy { it.key to it.src }.map { (k, l) -> RecordStore.KeySource(k.first, k.second, l.map(::day).distinct().size) }
    override fun plainReadings(keys: Collection<String>, from: Long, until: Long): List<Observation> { val want = keys.toHashSet(); return plain().filter { it.key in want && day(it) in from..until } }
    override fun span(): LongRange? = if (rows.isEmpty()) null else rows.values.minOf(::day)..rows.values.maxOf(::day)
    override fun counts() = rows.values.filter { it.isActive }.groupBy { it.src }.mapValues { it.value.size.toLong() }
    override fun latestAt(src: String) = rows.values.filter { it.src == src }.maxOfOrNull { it.atMs }
    override fun settled() = told.values.toList()
    override fun settle(days: Collection<Long>, rows: List<Resolved>) { val gone = days.toHashSet(); told.keys.removeAll { it.second in gone }; rows.forEach { told[it.key to it.day.toEpochDay()] = it } }
    override fun cover(src: String, days: Collection<Long>) { covered.getOrPut(src) { HashSet() }.addAll(days) }
    override fun coverage(): Map<String, Collection<Long>> = covered
    override fun keepBaseline(file: BaselineFile) { if (file.id !in files) files[file.id] = file }
    override fun dropBaselines(ids: Collection<String>) { ids.forEach(files::remove) }
    override fun baselines() = files.values.reversed().sortedByDescending { it.window.until }
    override fun putLabels(labels: Map<String, String>) { names.putAll(labels) }
    override fun labels(): Map<String, String> = names.toMap()
    override fun text(name: String) = texts[name]
    override fun putText(name: String, text: String?) { if (text == null) texts.remove(name) else texts[name] = text }
    override fun clear() { rows.clear(); told.clear(); covered.clear(); files.clear(); names.clear(); texts.clear() }
}
