package ai.ebbflow.rhythm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What Ebbflow keeps besides the readings, so that a restored record behaves as it did: names, which
 * signals were chosen, which sources were withdrawn, and the days each source was recording.
 * Written to `local/ebbflow/state.json`; readers of the repo that do not know it leave it alone.
 */
@Serializable
data class EbbflowState(
    val labels: Map<String, String> = emptyMap(),
    /** Null when the person never chose and Ebbflow's own choice applies. */
    val selected: Set<String>? = null,
    val off: Set<String> = emptySet(),
    /** Source name to the epoch days it covered, as from-to pairs. */
    val coverage: Map<String, List<List<Long>>> = emptyMap(),
    /** How sources are weighed, when the person changed it. */
    val rules: SourceRules? = null,
    /** What the person made. */
    val mine: Mine? = null,
    val schema: String = "ebbflow-state/1",
    /** Signals switched off one by one. Null in files from before 25 December 2026: then [selected] is the whole choice. */
    val unselected: Set<String>? = null,
    /** No kept normal in this file holds a sensitive signal under another's name. False in files from before 26 December 2026. */
    val apart: Boolean = false,
    /** In a locked backup: since when what is hidden has been hidden. */
    val hid: Map<String, Long> = emptyMap(),
) {
    companion object {
        const val PATH = "local/ebbflow/state.json"

        fun ranges(days: Collection<Long>): List<List<Long>> {
            val out = mutableListOf<MutableList<Long>>()
            for (d in days.toSet().sorted()) {
                val last = out.lastOrNull()
                if (last != null && d == last[1] + 1) last[1] = d else out += mutableListOf(d, d)
            }
            return out
        }

        fun days(ranges: List<List<Long>>): List<Long> =
            ranges.filter { it.size == 2 && it[1] >= it[0] && it[1] - it[0] < 200_000 }.flatMap { it[0]..it[1] }
    }
}

/** The file is not an Ebbflow export, or is damaged. The message is written for the person. */
class NotARecord(message: String) : Exception(message)

/**
 * Reads an export back. An export is data from outside, whoever says they wrote it, so everything in it is
 * checked: the layout, the size, each file's own checksum and each reading. [read] can be run once with
 * nothing kept to check a whole file, and only then again to store it.
 */
class RepoImport(private val limits: Limits = Limits()) {
    data class Limits(val files: Int = 100_000, val totalBytes: Long = 2L shl 30, val lineChars: Int = 64 * 1024, val smallFile: Int = 64 shl 20)

    data class Summary(
        val readings: Int, val baselines: Int, val firstMs: Long?, val lastMs: Long?,
        /** Readings that were not brought in, because their sensitive signal is off here: how many of each. */
        val leftOut: Map<String, Int> = emptyMap(),
        /** Sources that were stopped where the file was made and stay stopped here: their `src`. */
        val stopped: Set<String> = emptySet(),
        /** Every source that was stopped there, by the name the app gave it, also one that had told nothing yet. */
        val off: Set<String> = emptySet(),
        /** The day the file was made, where it was made. */
        val made: String? = null,
    )

    interface Keeper {
        fun readings(rows: List<Observation>) {}
        fun baseline(file: BaselineFile) {}
        fun state(state: EbbflowState) {}
    }

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun read(input: ByteSource, keep: Keeper = object : Keeper {}): Summary {
        var files = 0; var readings = 0; var baselines = 0
        var first: Long? = null; var last: Long? = null
        var manifest = false; var made: String? = null
        var expected: Pair<String, String>? = null // folder and sha256 promised by the sidecar before the data
        val counted = Counted(input, limits.totalBytes)
        try {
            zipReader(counted).use { zip ->
                val budget = Budget(limits.totalBytes)
                while (true) {
                    val name = zip.next() ?: break
                    if (++files > limits.files) throw NotARecord("This file holds far more than an Ebbflow export does.")
                    if (name.startsWith("/") || name.contains("..") || name.contains('\\')) throw NotARecord("This file has a path in it that an export never has.")
                    if (name.endsWith("/")) continue
                    when {
                        name == "manifest.json" -> {
                            val told = runCatching { json.parseToJsonElement(small(zip, budget)).jsonObject }.getOrNull(); val format = runCatching { told?.get("format")?.jsonPrimitive?.int }.getOrNull()
                            made = runCatching { kotlinx.datetime.LocalDate.parse(told!!["created"]!!.jsonPrimitive.content.take(10)).toString() }.getOrNull()
                            if (format != 1) throw NotARecord("This export was made by a newer app, or is not an Ebbflow export.")
                            manifest = true
                        }
                        !manifest -> throw NotARecord("This is not an Ebbflow export.")
                        name.startsWith("local/streams/") && name.endsWith("/stream.md") -> {
                            val sha = Regex("^sha256: \"?([0-9a-f]{64})\"?$", RegexOption.MULTILINE).find(small(zip, budget))?.groupValues?.get(1)
                            expected = sha?.let { name.removeSuffix("/stream.md") to it }
                        }
                        name.startsWith("local/streams/") && name.endsWith("/data.jsonl") -> {
                            val hash = newSha256()
                            val batch = ArrayList<Observation>(BATCH)
                            lines(zip, budget, hash) { line ->
                                val o = observation(line) ?: throw NotARecord("A reading in this export is damaged, so nothing was restored.")
                                readings++
                                first = minOf(first ?: o.atMs, o.atMs); last = maxOf(last ?: o.atMs, o.atMs)
                                batch += o
                                if (batch.size == BATCH) { keep.readings(batch.toList()); batch.clear() }
                            }
                            if (batch.isNotEmpty()) keep.readings(batch)
                            val sum = hex(hash.digest())
                            expected?.let { (folder, sha) ->
                                if (name == "$folder/data.jsonl" && sha != sum) throw NotARecord("Part of this export has changed since it was made, so nothing was restored.")
                            }
                        }
                        name.startsWith("local/baseline/") && name.endsWith(".json") -> {
                            runCatching { BaselineFile.parse(small(zip, budget)) }.getOrNull()?.let { keep.baseline(it); baselines++ }
                        }
                        name == EbbflowState.PATH ->
                            keep.state(small(zip, budget).let { text -> runCatching { json.decodeFromString(EbbflowState.serializer(), text) }.getOrNull() ?: throw NotARecord("The habits and choices in this export are damaged, so nothing was restored.") })
                        // metrics and everything under derived/ are worked out again from the readings
                        else -> {}
                    }
                }
            }
        } catch (e: BadZip) {
            throw NotARecord("This file is not a zip Ebbflow can read.")
        } catch (e: CutOff) {
            throw NotARecord("This export is cut off, so nothing was restored.")
        }
        if (!manifest) throw NotARecord("This is not an Ebbflow export.")
        return Summary(readings, baselines, first, last, made = made)
    }

    private fun observation(line: String): Observation? = runCatching { json.decodeFromString(Observation.serializer(), line) }.getOrNull()
        ?.takeUnless { SampleRecord.isSample(it) }
        ?.takeIf { it.id.length <= 200 && it.key.length <= 300 && it.src.length <= 300 && runCatching { Zones.of(it.zone) }.isSuccess }

    private class Budget(var left: Long) {
        fun spend(n: Int) { left -= n; if (left < 0) throw NotARecord("This file is far larger than an Ebbflow export.") }
    }

    /** Stops a small file that would unpack into an endless one. */
    private class Counted(private val input: ByteSource, private var left: Long) : ByteSource {
        private fun spend(n: Int): Int { if (n > 0) { left -= n; if (left < 0) throw NotARecord("This file is far larger than an Ebbflow export.") }; return n }
        override fun read(into: ByteArray, offset: Int, length: Int): Int = spend(input.read(into, offset, length))
        override fun close() = input.close()
    }

    private fun small(input: ByteSource, budget: Budget): String {
        val out = BytesOut(); val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            budget.spend(n); out.write(buf, 0, n)
            if (out.size > limits.smallFile) throw NotARecord("This file is far larger than an Ebbflow export.")
        }
        return out.text()
    }

    private fun lines(input: ByteSource, budget: Budget, hash: Hash, each: (String) -> Unit) {
        val line = BytesOut(); val buf = ByteArray(16 * 1024)
        fun flush() { if (line.size > 0) { val s = line.text(); if (s.isNotBlank()) each(s); line.reset() } }
        while (true) {
            val n = input.read(buf); if (n < 0) break
            budget.spend(n); hash.update(buf, 0, n)
            var from = 0
            for (i in 0 until n) if (buf[i] == '\n'.code.toByte()) { line.write(buf, from, i - from); flush(); from = i + 1 }
            line.write(buf, from, n - from)
            if (line.size > limits.lineChars) throw NotARecord("A reading in this export is damaged, so nothing was restored.")
        }
        flush()
    }

    private companion object { const val BATCH = 500 }
}
