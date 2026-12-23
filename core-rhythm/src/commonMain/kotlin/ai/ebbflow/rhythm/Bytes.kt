package ai.ebbflow.rhythm


/** Where bytes come from. */
interface ByteSource : AutoCloseable {
    /** How many bytes were put into [into], or -1 at the end. */
    fun read(into: ByteArray, offset: Int = 0, length: Int = into.size - offset): Int
}

/** Where bytes go. */
interface ByteSink : AutoCloseable {
    fun write(from: ByteArray, offset: Int = 0, length: Int = from.size - offset)
}

class BytesIn(private val data: ByteArray) : ByteSource {
    private var at = 0
    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (at == data.size) return -1
        val n = minOf(length, data.size - at); data.copyInto(into, offset, at, at + n); at += n
        return n
    }
    override fun close() {}
}

class BytesOut : ByteSink {
    private var data = ByteArray(1024)
    var size = 0
        private set
    override fun write(from: ByteArray, offset: Int, length: Int) {
        if (size + length > data.size) data = data.copyOf(maxOf(data.size * 2, size + length))
        from.copyInto(data, size, offset, offset + length); size += length
    }
    fun write(b: Int) = write(byteArrayOf(b.toByte()))
    fun reset() { size = 0 }
    fun text(): String = data.decodeToString(0, size)
    fun bytes(): ByteArray = data.copyOf(size)
    override fun close() {}
}

fun ByteSource.readAll(): ByteArray { val out = BytesOut(); val buf = ByteArray(16 * 1024); while (true) { val n = read(buf); if (n < 0) return out.bytes(); out.write(buf, 0, n) } }
internal fun ByteSource.readFully(into: ByteArray): Int { var n = 0; while (n < into.size) { val r = read(into, n, into.size - n); if (r < 0) break; n += r }; return n }
