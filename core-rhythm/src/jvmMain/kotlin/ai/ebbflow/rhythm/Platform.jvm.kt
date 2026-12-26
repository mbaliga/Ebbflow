package ai.ebbflow.rhythm

import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal actual fun newSha256(): Hash = object : Hash {
    private val d = MessageDigest.getInstance("SHA-256")
    override fun update(data: ByteArray, offset: Int, length: Int) = d.update(data, offset, length)
    override fun digest(): ByteArray = d.digest()
}

internal actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256")); doFinal(data) }

private fun aead(mode: Int, key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray =
    Cipher.getInstance("ChaCha20-Poly1305").run { init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce)); doFinal(data, 0, length) }

internal actual fun sealBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray = aead(Cipher.ENCRYPT_MODE, key, nonce, data, length)
internal actual fun openBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray? =
    try { aead(Cipher.DECRYPT_MODE, key, nonce, data, length) } catch (e: AEADBadTagException) { null }

internal actual fun randomBytes(n: Int): ByteArray = ByteArray(n).also { SecureRandom().nextBytes(it) }

internal actual fun zipReader(source: ByteSource): ZipReader = object : ZipReader {
    private val zip = ZipInputStream(source.asInputStream())
    private fun <T> telling(f: () -> T): T = try { f() } catch (e: ZipException) { throw BadZip() } catch (e: EOFException) { throw CutOff() }
    override fun next(): String? = telling { zip.nextEntry?.name }
    override fun read(into: ByteArray, offset: Int, length: Int): Int = telling { zip.read(into, offset, length) }
    override fun close() = zip.close()
}

internal actual fun zipWriter(sink: ByteSink): ZipWriter = object : ZipWriter {
    private val zip = ZipOutputStream(sink.asOutputStream())
    override fun file(path: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry() }
    override fun close() = zip.close()
}

// Streams, for apps on a Java runtime.

fun InputStream.asByteSource(): ByteSource = object : ByteSource {
    override fun read(into: ByteArray, offset: Int, length: Int): Int = this@asByteSource.read(into, offset, length)
    override fun close() = this@asByteSource.close()
}

fun OutputStream.asByteSink(): ByteSink = object : ByteSink {
    override fun write(from: ByteArray, offset: Int, length: Int) = this@asByteSink.write(from, offset, length)
    override fun close() = this@asByteSink.close()
}

fun ByteSource.asInputStream(): InputStream = object : InputStream() {
    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int = this@asInputStream.read(b, off, len)
    override fun close() = this@asInputStream.close()
}

fun ByteSink.asOutputStream(): OutputStream = object : OutputStream() {
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) = this@asOutputStream.write(b, off, len)
    override fun close() = this@asOutputStream.close()
}

fun Age.encrypt(out: OutputStream, passphrase: CharArray, work: Int = Age.WORK): OutputStream = encrypt(out.asByteSink(), passphrase, work).asOutputStream()
fun Age.decrypt(input: InputStream, passphrase: CharArray): InputStream = decrypt(input.asByteSource(), passphrase).asInputStream()
fun RepoImport.read(input: InputStream, keep: RepoImport.Keeper = object : RepoImport.Keeper {}): RepoImport.Summary = read(input.asByteSource(), keep)
@Suppress("FunctionName") fun ZipSink(out: OutputStream): ZipSink = ZipSink(out.asByteSink())

class DirectorySink(private val root: File) : RepoSink {
    override fun write(path: String, bytes: ByteArray) {
        val file = File(root, path)
        require(file.canonicalPath.startsWith(root.canonicalPath)) { "Path escapes the export: $path" }
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
    }
}
