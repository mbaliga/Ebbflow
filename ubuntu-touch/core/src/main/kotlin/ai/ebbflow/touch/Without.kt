package ai.ebbflow.touch

import ai.ebbflow.rhythm.BaselineFile
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.RecordStore

/**
 * The record without the signals that are [off]: none of them is written into it, and none is read out of it.
 * A backup is brought in and a file is written through this, so "off" holds for both.
 */
internal class Without(private val store: RecordStore, private val off: Set<String>) : RecordStore by store {
    /** What was offered and not kept, by signal. */
    val left = sortedMapOf<String, Int>()

    private fun keep(rows: List<Observation>) = rows.filter { o -> (o.key !in off).also { if (!it) left.merge(o.key, 1, Int::plus) } }
    override fun insert(rows: List<Observation>) = store.insert(keep(rows))
    override fun replace(rows: List<Observation>) = store.replace(keep(rows))
    override fun keepBaseline(file: BaselineFile) = store.keepBaseline(bare(file))

    override fun between(from: Long, until: Long) = store.between(from, until).filter { it.key !in off }
    override fun ofSource(src: String, from: Long, until: Long) = store.ofSource(src, from, until).filter { it.key !in off }
    override fun plainDays() = store.plainDays().filter { it.key !in off }
    override fun plainSources() = store.plainSources().filter { it.key !in off }
    override fun plainReadings(keys: Collection<String>, from: Long, until: Long) = store.plainReadings(keys.filter { it !in off }, from, until)
    override fun opening() = RecordStore.Opening(settled(), plainDays(), plainSources())
    override fun baselines() = store.baselines().map(::bare)

    private fun bare(file: BaselineFile) = if (file.signals.none { it.key in off }) file else file.copy(signals = file.signals.filter { it.key !in off })
}
