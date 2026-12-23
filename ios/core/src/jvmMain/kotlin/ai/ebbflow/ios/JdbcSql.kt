package ai.ebbflow.ios

import java.sql.DriverManager
import java.sql.PreparedStatement

/** SQLite on any machine with Java, so the store's SQL is tested without a Mac. */
class JdbcSql(file: String = ":memory:") : Sql {
    private val c = DriverManager.getConnection("jdbc:sqlite:$file")
    private fun bind(s: PreparedStatement, row: List<Any?>) = row.forEachIndexed { i, v -> s.setObject(i + 1, v) }
    override fun run(sql: String, rows: List<List<Any?>>) { c.prepareStatement(sql).use { s -> rows.forEach { bind(s, it); s.execute() } } }
    override fun <T> all(sql: String, args: List<Any?>, each: (Sql.Row) -> T): List<T> = c.prepareStatement(sql).use { s ->
        bind(s, args)
        s.executeQuery().use { r ->
            val row = object : Sql.Row {
                override fun text(i: Int) = r.getString(i + 1)
                override fun long(i: Int) = r.getLong(i + 1).takeUnless { r.wasNull() }
                override fun real(i: Int) = r.getDouble(i + 1).takeUnless { r.wasNull() }
            }
            buildList { while (r.next()) add(each(row)) }
        }
    }
    override fun changed() = all("SELECT changes()") { it.long(0)!!.toInt() }.first()
}
