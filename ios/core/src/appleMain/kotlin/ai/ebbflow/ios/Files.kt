@file:OptIn(ExperimentalForeignApi::class)

package ai.ebbflow.ios

import ai.ebbflow.rhythm.ByteSink
import ai.ebbflow.rhythm.ByteSource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite

class FileTrouble(message: String) : Exception(message)

/** A file as bytes, read a piece at a time so its size does not matter. */
internal class FileIn(path: String) : ByteSource {
    private val file = fopen(path, "rb") ?: throw FileTrouble("cannot read the file")
    private var open = true
    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val n = into.usePinned { fread(it.addressOf(offset), 1.convert(), length.convert(), file).toInt() }
        if (n == 0 && ferror(file) != 0) throw FileTrouble("cannot read the file")
        return if (n == 0) -1 else n
    }
    override fun close() { if (open) { open = false; fclose(file) } }
}

internal class FileOut(path: String) : ByteSink {
    private val file = fopen(path, "wb") ?: throw FileTrouble("cannot write the file")
    private var open = true
    override fun write(from: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        val n = from.usePinned { fwrite(it.addressOf(offset), 1.convert(), length.convert(), file).toInt() }
        if (n != length) throw FileTrouble("no room to write the file")
    }
    override fun close() { if (open) { open = false; val ok = fflush(file) == 0; if (fclose(file) != 0 || !ok) throw FileTrouble("no room to write the file") } }
}

internal actual fun fileIn(path: String): ByteSource = FileIn(path)
internal actual fun fileOut(path: String): ByteSink = FileOut(path)
internal actual fun sqlAt(path: String): Sql = AppleSql(path)
