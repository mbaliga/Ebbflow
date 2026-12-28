package ai.ebbflow.touch.imports

import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException

/** A database another app made, opened only to be read and trusted with nothing. */
class Sqlite(file: File) : AutoCloseable {
    private val db: Connection = SQLiteConfig().apply {
        setReadOnly(true)
    }.createConnection("jdbc:sqlite:${file.absolutePath}").also { c ->
        runCatching { c.createStatement().use { it.execute("PRAGMA trusted_schema = OFF") } }
    }

    /** Table name to its columns. Names that are not plain words are not looked at. */
    val tables: Map<String, Set<String>> = try {
        db.createStatement().use { s ->
            s.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { r -> buildList { while (r.next()) add(r.getString(1)) } }
        }.filter { PLAIN.matches(it) }.associateWith { t ->
            db.createStatement().use { s -> s.executeQuery("PRAGMA table_info(\"$t\")").use { r -> buildSet { while (r.next()) add(r.getString("name")) } } }
        }
    } catch (e: SQLException) {
        db.close()
        throw CannotRead("damaged")
    }

    fun has(table: String, vararg columns: String) = tables[table]?.containsAll(columns.toList()) == true

    fun each(sql: String, vararg args: Any, row: (ResultSet) -> Unit) = try {
        db.prepareStatement(sql).use { p ->
            args.forEachIndexed { i, a -> p.setObject(i + 1, a) }
            p.executeQuery().use { r -> while (r.next()) row(r) }
        }
    } catch (e: SQLException) {
        throw CannotRead("damaged")
    }

    override fun close() = db.close()

    private companion object { val PLAIN = Regex("[A-Za-z0-9_]{1,80}") }
}
