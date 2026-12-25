package ai.ebbflow.touch

import java.io.BufferedReader
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Ebbflow's core as the window's other half. One question a line on standard input, one answer a line on
 * standard output, in the order asked. It ends when the window does.
 *
 * `{"id":1,"op":"today","args":{}}` is answered by `{"id":1,"ok":{...}}` or `{"id":1,"no":"code"}`.
 */
fun main(args: Array<String>) {
    // Only answers go to the window: whatever a library prints goes where errors go.
    val out = PrintStream(FileOutputStream(FileDescriptor.out).buffered(1 shl 16), false, "UTF-8")
    System.setOut(System.err)
    val home = File(args.getOrElse(0) { "." }).apply { mkdirs() }
    val cache = File(args.getOrElse(1) { "$home/tmp" }).apply { mkdirs() }
    Door(home, cache).use { door ->
        val asked = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
        while (true) {
            val line = asked.readLine() ?: break
            if (line.isNotBlank()) { out.println(door.answer(line)); out.flush() }
        }
    }
}

/**
 * Opens the record at the first question, and tries again at the next when it could not: a full phone can be emptied.
 * While it does not open, a person can still take its file along, or start over.
 */
internal class Door(private val home: File, private val cache: File) : AutoCloseable {
    private var core: Core? = null
    private var trouble: String? = null   // why the last greeting failed

    /** On a full phone things fail in many ways, and the person needs to know the one reason. */
    fun answer(line: String): String = tried(line).let { if (it.length < 200 && it.endsWith("\"no\":\"broken\"}") && home.usableSpace < 100_000) it.replace("\"broken\"}", "\"full\"}") else it }

    private fun tried(line: String): String {
        val q = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull(); val op = q?.get("op")?.let { it as? JsonPrimitive }?.contentOrNull
        fun said(what: String, v: JsonElement) = buildJsonObject { put("id", q?.get("id") ?: JsonPrimitive(0)); put(what, v) }.toString()
        if (op == "raw") return try { said("ok", buildJsonObject { put("file", raw().path) }) } catch (e: Exception) { said("no", JsonPrimitive(Core.codeOf(e))) }
        if (trouble == "damaged" && op == "afresh" && !whole()) { shut(); parts().forEach { it.delete() }; trouble = null; return said("ok", JsonObject(emptyMap())) }
        // The other app has its copy, or did not want one.
        if (op == "sent") { File(cache, "out").deleteRecursively(); return said("ok", JsonObject(emptyMap())) }
        val open = core ?: try { Core(home, cache).also { core = it } } catch (e: Exception) {
            val code = Core.codeOf(e); if (code == "broken") System.err.println("ebbflow: ${e.stackTraceToString().take(2000)}")
            trouble = code; return said("no", JsonPrimitive(code))
        }
        if (op == "hello" && trouble == "damaged" && !whole()) return said("no", JsonPrimitive("damaged"))
        val said = answer(open, line); val no = no(said)
        if (op == "hello") trouble = no?.takeIf { it != "damaged" }
        if (no != "damaged" && no != "broken") return said
        // That can be about a file that was brought in, or about the sample. Only a record that is not whole itself has to be saved or begun again.
        if (!whole()) { trouble = "damaged"; return said("no", JsonPrimitive("damaged")) }
        if (op == "look" || op == "bring" || !open.leaveSample()) return said
        // A question is asked again, of the person's own record. A change was meant for the sample, and is let go with it.
        return if (op in QUESTIONS) answer(open, line) else said("no", JsonPrimitive("damaged"))
    }

    private fun whole() = SqliteStore.whole(File(home, "record.db"))

    private fun no(said: String) = if (said.length > 200) null else (Json.parseToJsonElement(said).jsonObject["no"] as? JsonPrimitive)?.contentOrNull
    private fun parts() = listOf("", "-wal", "-shm").map { File(home, "record.db$it") }.filter { it.exists() }
    private fun shut() { runCatching { core?.close() }; core = null }

    /** The record's file as it is. Closing it puts the newest changes in; if they stay beside it, both go into one zip. */
    private fun raw(): File {
        shut(); val here = parts(); if (here.isEmpty()) throw java.io.FileNotFoundException()
        if (here.none { it.name.endsWith("-wal") && it.length() > 0 }) return here.first()
        val zip = File(File(cache, "out").apply { deleteRecursively(); mkdirs() }, "ebbflow-record.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z -> here.forEach { f -> z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) } } }
        return zip
    }
    override fun close() = shut()

    private companion object { val QUESTIONS = setOf("hello", "day", "signal", "habits", "links", "link", "graph", "weeks", "year", "thing", "signals", "sources", "preview", "habit.on", "habit.days", "test", "test.ideas", "test.least") }
}

internal fun answer(core: Core, line: String): String {
    var id: JsonElement = JsonPrimitive(0)
    val said = try {
        val q = Json.parseToJsonElement(line).jsonObject
        id = q["id"] ?: id
        val given = core.ask(q["op"]?.jsonPrimitive?.contentOrNull ?: "", q["args"] as? JsonObject ?: JsonObject(emptyMap()))
        buildJsonObject { put("id", id); put("ok", given) }
    } catch (e: Exception) {
        val code = Core.codeOf(e)
        if (code == "broken") System.err.println("ebbflow: ${e.stackTraceToString().take(2000)}")
        if (e is java.sql.SQLException) runCatching { core.again() }
        buildJsonObject { put("id", id); put("no", code) }
    } catch (e: OutOfMemoryError) {
        buildJsonObject { put("id", id); put("no", "toobig") }
    }
    return said.toString()
}
