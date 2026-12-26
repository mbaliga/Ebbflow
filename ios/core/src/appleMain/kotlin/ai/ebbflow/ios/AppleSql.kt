@file:OptIn(ExperimentalForeignApi::class)

package ai.ebbflow.ios

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import sqlite3.SQLITE_DONE
import sqlite3.SQLITE_NULL
import sqlite3.SQLITE_OK
import sqlite3.SQLITE_OPEN_CREATE
import sqlite3.SQLITE_OPEN_FULLMUTEX
import sqlite3.SQLITE_OPEN_READWRITE
import sqlite3.SQLITE_ROW
import cnames.structs.sqlite3
import sqlite3.sqlite3_bind_double
import sqlite3.sqlite3_bind_int64
import sqlite3.sqlite3_bind_null
import sqlite3.sqlite3_bind_text
import sqlite3.sqlite3_busy_timeout
import sqlite3.sqlite3_changes
import sqlite3.sqlite3_clear_bindings
import sqlite3.sqlite3_close_v2
import sqlite3.sqlite3_column_double
import sqlite3.sqlite3_column_int64
import sqlite3.sqlite3_column_text
import sqlite3.sqlite3_column_type
import sqlite3.sqlite3_errmsg
import sqlite3.sqlite3_finalize
import sqlite3.sqlite3_open_v2
import sqlite3.sqlite3_prepare_v2
import sqlite3.sqlite3_reset
import sqlite3.sqlite3_step
import cnames.structs.sqlite3_stmt

class SqlTrouble(message: String) : Exception(message)

/** The SQLite that comes with iOS. */
class AppleSql(path: String) : Sql {
    private val db: CPointer<sqlite3> = memScoped {
        val out = alloc<CPointerVar<sqlite3>>()
        val code = sqlite3_open_v2(path, out.ptr, SQLITE_OPEN_READWRITE or SQLITE_OPEN_CREATE or SQLITE_OPEN_FULLMUTEX, null)
        val made = out.value
        if (code != SQLITE_OK || made == null) { sqlite3_close_v2(made); throw SqlTrouble("cannot open the record ($code)") }
        made
    }

    private var open = true

    init {
        sqlite3_busy_timeout(db, 5_000)
        // A look at the record must work also when the iPhone is full.
        try { all("PRAGMA journal_mode=WAL") { }; run("PRAGMA temp_store=MEMORY") } catch (e: Exception) { close(); throw e }
    }

    private fun trouble(sql: String): Nothing = throw SqlTrouble("${sqlite3_errmsg(db)?.toKString()} in ${sql.take(80)}")

    private inline fun <T> with(sql: String, work: (CPointer<sqlite3_stmt>) -> T): T = memScoped {
        if (!open) throw SqlTrouble("closed")
        val out = alloc<CPointerVar<sqlite3_stmt>>()
        if (sqlite3_prepare_v2(db, sql, -1, out.ptr, null) != SQLITE_OK) trouble(sql)
        val s = out.value ?: trouble(sql)
        try { work(s) } finally { sqlite3_finalize(s) }
    }

    private fun bind(s: CPointer<sqlite3_stmt>, row: List<Any?>) = row.forEachIndexed { i, v ->
        when (v) {
            null -> sqlite3_bind_null(s, i + 1)
            is String -> sqlite3_bind_text(s, i + 1, v, -1, COPY)
            is Double -> sqlite3_bind_double(s, i + 1, v)
            is Number -> sqlite3_bind_int64(s, i + 1, v.toLong())
            else -> throw SqlTrouble("cannot store $v")
        }
    }

    override fun run(sql: String, rows: List<List<Any?>>) = with(sql) { s ->
        for (row in rows) {
            bind(s, row)
            var code = sqlite3_step(s)
            while (code == SQLITE_ROW) code = sqlite3_step(s)
            if (code != SQLITE_DONE) trouble(sql)
            sqlite3_reset(s); sqlite3_clear_bindings(s)
        }
    }

    override fun <T> all(sql: String, args: List<Any?>, each: (Sql.Row) -> T): List<T> = with(sql) { s ->
        bind(s, args)
        val row = object : Sql.Row {
            private fun none(i: Int) = sqlite3_column_type(s, i) == SQLITE_NULL
            override fun text(i: Int): String? = sqlite3_column_text(s, i)?.reinterpret<ByteVar>()?.toKString()
            override fun long(i: Int): Long? = if (none(i)) null else sqlite3_column_int64(s, i)
            override fun real(i: Int): Double? = if (none(i)) null else sqlite3_column_double(s, i)
        }
        buildList {
            while (true) when (sqlite3_step(s)) { SQLITE_ROW -> add(each(row)); SQLITE_DONE -> break; else -> trouble(sql) }
        }
    }

    override fun changed(): Int = sqlite3_changes(db)
    override fun close() { if (open) { open = false; sqlite3_close_v2(db) } }

    private companion object {
        /** SQLITE_TRANSIENT: SQLite takes a copy, because the text is gone after the call. */
        val COPY = (-1L).toCPointer<CFunction<(COpaquePointer?) -> Unit>>()
    }
}
