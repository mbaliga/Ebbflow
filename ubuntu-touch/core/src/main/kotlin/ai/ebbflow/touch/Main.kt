package ai.ebbflow.touch

import java.io.BufferedReader
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintStream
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
    Core(home, cache).use { core ->
        val asked = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
        while (true) {
            val line = asked.readLine() ?: break
            if (line.isBlank()) continue
            out.println(answer(core, line)); out.flush()
        }
    }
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
        buildJsonObject { put("id", id); put("no", code) }
    } catch (e: OutOfMemoryError) {
        buildJsonObject { put("id", id); put("no", "toobig") }
    }
    return said.toString()
}
