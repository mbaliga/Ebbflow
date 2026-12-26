package ai.ebbflow.rhythm

// What each platform does its own way. Every one of these has a plain Kotlin twin (PureHash, PureSeal,
// PureZip) that gives the same bytes, so a platform without its own can use that.

internal interface Hash { fun update(data: ByteArray, offset: Int = 0, length: Int = data.size - offset); fun digest(): ByteArray }

internal expect fun newSha256(): Hash
internal expect fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray
/** ChaCha20-Poly1305 over the first [length] bytes of [data]: the ciphertext with its tag. */
internal expect fun sealBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray
/** Null when the tag does not fit. */
internal expect fun openBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray?
internal expect fun randomBytes(n: Int): ByteArray
internal expect fun zipReader(source: ByteSource): ZipReader
internal expect fun zipWriter(sink: ByteSink): ZipWriter

internal fun sha256(data: ByteArray): ByteArray = newSha256().run { update(data); digest() }

/** The files in a zip, one after another. */
internal interface ZipReader : ByteSource {
    /** Moves to the next file and gives its name, or null after the last. [read] then reads that file. */
    fun next(): String?
}
internal interface ZipWriter : AutoCloseable { fun file(path: String, bytes: ByteArray) }

internal class BadZip : Exception("not a zip")
internal class CutOff : Exception("the file ends too soon")
