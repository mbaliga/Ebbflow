package ai.ebbflow.rhythm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Where an export goes: a folder, a zip, or a test's map. */
interface RepoSink {
    fun write(path: String, bytes: ByteArray)
}

class DirectorySink(private val root: File) : RepoSink {
    override fun write(path: String, bytes: ByteArray) {
        val file = File(root, path)
        require(file.canonicalPath.startsWith(root.canonicalPath)) { "Path escapes the export: $path" }
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }
}

class ZipSink(out: OutputStream) : RepoSink, AutoCloseable {
    private val zip = ZipOutputStream(out)
    override fun write(path: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }
    override fun close() = zip.close()
}

/**
 * Writes the person's record in the personal-data-repo layout, so any app that reads the repo can read
 * Ebbflow, and an Ebbflow export unzipped into an empty folder is a valid repo.
 *
 * - `manifest.json`
 * - `local/streams/<yyyy>/<yyyy-mm>-<src>/stream.md` + `data.jsonl`: every observation, retracted ones
 *   included (they carry `retracted`), one stream per source per month (stream/1, irregular, jsonl)
 * - `local/metrics/<key>.jsonl`: one line per day (metric/1, D-AU)
 * - `local/baseline/<id>.json`: every Baseline file, newest and superseded alike (baseline/1)
 * - `derived/ebbflow/`: changes, the graph and the ontology. Rebuildable; never truth.
 *
 * Everything lands under `local/` or `derived/`: the body's signals are held (spec §5.2).
 */
class RepoExport(
    private val appVersion: String,
    private val zone: ZoneId,
    private val now: () -> Instant = Instant::now,
) {
    private val json = Json { explicitNulls = false; encodeDefaults = true }
    private val pretty = Json { prettyPrint = true; explicitNulls = false; encodeDefaults = true }

    fun export(
        sink: RepoSink,
        observations: List<Observation>,
        baselines: List<BaselineFile>,
        changes: List<ChangeEvent>,
        graph: SignalGraph?,
    ) {
        val stamp = now().atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

        sink.write("manifest.json", pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("format", 1)
            put("created", stamp)
            putJsonObject("domains") { put("stream", 1); put("metric", 1); put("baseline", 1) }
            putJsonObject("writers") { put("ebbflow", appVersion) }
            put("held", false)
        }).toByteArray())

        writeStreams(sink, observations)
        writeMetrics(sink, observations)

        baselines.forEach { sink.write("local/baseline/${it.id}.json", it.toJson().toByteArray()) }

        sink.write("derived/ebbflow/changes.jsonl", lines(changes.map { json.encodeToString(ChangeEvent.serializer(), it) }))
        if (graph != null) {
            sink.write("derived/ebbflow/graph/nodes.jsonl", lines(graph.nodes.map { json.encodeToString(GraphNode.serializer(), it) }))
            sink.write("derived/ebbflow/graph/edges.jsonl", lines(graph.edges.map { json.encodeToString(GraphEdge.serializer(), it) }))
            sink.write("derived/ebbflow/ontology.json", pretty.encodeToString(JsonObject.serializer(), ontology(graph)).toByteArray())
        }
    }

    private fun writeStreams(sink: RepoSink, observations: List<Observation>) {
        val groups = observations.groupBy { o ->
            val day = Series.localDate(o)
            "%04d/%04d-%02d-%s".format(day.year, day.year, day.monthValue, o.src.replace(':', '-'))
        }.toSortedMap()
        for ((folder, rows) in groups) {
            val sorted = rows.sortedWith(compareBy({ it.atMs }, { it.id }))
            val data = lines(sorted.map { json.encodeToString(Observation.serializer(), it) })
            val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            val keys = sorted.map { it.key }.distinct().sorted()
            val sidecar = buildString {
                appendLine("---")
                appendLine("schema: stream/1")
                appendLine("id: ${folder.substringAfter('/')}")
                appendLine("at: ${iso(sorted.first().atMs, sorted.first().zone)}")
                appendLine("until: ${iso(sorted.last().untilMs ?: sorted.last().atMs, sorted.last().zone)}")
                appendLine("src: ${sorted.first().src}")
                appendLine("class: private")
                appendLine("res: sample")
                appendLine("rate_hz: 0")
                appendLine("format: jsonl")
                appendLine("rows: ${sorted.size}")
                appendLine("sha256: \"$sha\"")
                appendLine("keys: [${keys.joinToString(", ")}]")
                appendLine("ver: { app: \"ebbflow $appVersion\", algo: \"observation/1\" }")
                appendLine("---")
                appendLine()
                appendLine("One observation per line: id, key, at, until, value, unit, res, src, class, zone, retracted, supersedes.")
            }
            sink.write("local/streams/$folder/stream.md", sidecar.toByteArray())
            sink.write("local/streams/$folder/data.jsonl", data)
        }
    }

    private fun writeMetrics(sink: RepoSink, observations: List<Observation>) {
        for (key in Series.keys(observations)) {
            val unit = observations.first { it.key == key }.unit
            val days = Series.daily(observations, key)
            val rows = days.map { (day: LocalDate, v: Double) ->
                json.encodeToString(JsonObject.serializer(), buildJsonObject {
                    put("id", "$day-${key.replace(':', '-')}")
                    put("schema", "metric/1")
                    put("key", key)
                    put("at", day.toString())
                    put("v", v)
                    put("unit", unit)
                    put("res", "day")
                    put("src", "ebbflow")
                    put("auth", "machine")
                    put("class", "private")
                    putJsonObject("ver") { put("app", "ebbflow $appVersion"); put("algo", "daily-rollup/1") }
                })
            }
            sink.write("local/metrics/${key.replace(':', '-')}.jsonl", lines(rows))
        }
    }

    private fun ontology(graph: SignalGraph): JsonObject = buildJsonObject {
        put("schema", "ontology/1")
        put("src", "ebbflow")
        put("window", JsonPrimitive("${graph.window.from}..${graph.window.until}"))
        putJsonObject("categories") {
            graph.nodes.groupBy { it.category }.toSortedMap().forEach { (cat, nodes) ->
                put(cat.name.lowercase(), JsonArray(nodes.map { JsonPrimitive(it.id) }))
            }
        }
        put("edges", graph.edges.size)
        put("tested", graph.tested)
    }

    private fun iso(ms: Long, zone: String) =
        Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun lines(rows: List<String>): ByteArray =
        (if (rows.isEmpty()) "" else rows.joinToString("\n", postfix = "\n")).toByteArray()
}
