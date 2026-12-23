package ai.ebbflow.rhythm

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase encryption in the age format (age-encryption.org/v1, scrypt recipient).
 *
 * A backup has to outlive Ebbflow, so it is locked with a published format and not one of our own: the
 * `age` command line tool, or any other age program, opens it with the same passphrase.
 */
object Age {
    class WrongPassphrase : Exception("That passphrase does not open this backup.")
    class Damaged(message: String = "This backup is damaged or cut off.") : Exception(message)

    private const val INTRO = "age-encryption.org/v1"
    private const val CHUNK = 64 * 1024
    private const val TAG = 16
    /** 2^16: 64 MB and well under a second or two on a phone. age itself accepts up to 2^22. */
    const val WORK = 16
    private const val MAX_WORK = 18

    /** True when [head], the first bytes of a file, begin an age file. */
    fun looksLike(head: ByteArray): Boolean = String(head, Charsets.US_ASCII).startsWith(INTRO)

    /** Everything written to the result is encrypted into [out]. Closing it finishes the file. */
    fun encrypt(out: OutputStream, passphrase: CharArray, work: Int = WORK, random: SecureRandom = SecureRandom()): OutputStream {
        fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
        val fileKey = bytes(16); val salt = bytes(16)
        val wrapped = seal(wrapKey(passphrase, salt, work), ByteArray(12), fileKey, fileKey.size)
        val head = "$INTRO\n-> scrypt ${b64(salt)} $work\n${b64(wrapped)}\n---"
        val mac = hmac(hkdf(fileKey, ByteArray(0), "header"), head.toByteArray())
        val nonce = bytes(16)
        out.write("$head ${b64(mac)}\n".toByteArray())
        out.write(nonce)
        return Sealing(out, hkdf(fileKey, nonce, "payload"))
    }

    /** The plain contents of an age file. Reading throws [Damaged] if any part was changed or is missing. */
    fun decrypt(input: InputStream, passphrase: CharArray): InputStream {
        val lines = mutableListOf<String>()
        while (true) {
            val line = headerLine(input)
            lines += line
            if (line.startsWith("---")) break
            if (lines.size > 20) throw Damaged("This is not an Ebbflow backup.")
        }
        if (lines.size != 4 || lines[0] != INTRO) throw Damaged("This is not an Ebbflow backup.")
        val stanza = lines[1].split(' ')
        if (stanza.size != 4 || stanza[0] != "->" || stanza[1] != "scrypt") throw Damaged("This backup was not locked with a passphrase.")
        val salt = unb64(stanza[2]); val work = stanza[3].toIntOrNull() ?: 0
        if (salt.size != 16 || work !in 1..MAX_WORK) throw Damaged("This backup asks for more memory than a phone has.")
        val body = unb64(lines[2])
        if (body.size != 32) throw Damaged()
        val fileKey = try { open(wrapKey(passphrase, salt, work), ByteArray(12), body, body.size) } catch (e: AEADBadTagException) { throw WrongPassphrase() }
        val mac = unb64(lines[3].removePrefix("---").trim())
        val head = lines.take(3).joinToString("\n") + "\n---"
        if (!MessageDigest.isEqual(mac, hmac(hkdf(fileKey, ByteArray(0), "header"), head.toByteArray()))) throw Damaged()
        val nonce = ByteArray(16)
        if (readFully(input, nonce) != 16) throw Damaged()
        return Opening(input, hkdf(fileKey, nonce, "payload"))
    }

    private fun wrapKey(passphrase: CharArray, salt: ByteArray, work: Int): ByteArray {
        val text = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(passphrase))
        val pass = ByteArray(text.remaining()).also { text.get(it) }
        return Scrypt.derive(pass, "$INTRO/scrypt".toByteArray() + salt, 1 shl work, 8, 1, 32).also { pass.fill(0) }
    }

    /** 11 bytes of counter, then 1 on the last chunk: chunks cannot be dropped, swapped or cut off unseen. */
    private fun chunkNonce(count: Long, last: Boolean) = ByteArray(12).also { n ->
        for (i in 0 until 8) n[10 - i] = (count ushr (8 * i)).toByte()
        n[11] = if (last) 1 else 0
    }

    private class Sealing(private val out: OutputStream, private val key: ByteArray) : OutputStream() {
        private val buf = ByteArray(CHUNK); private var n = 0; private var count = 0L; private var closed = false
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = off; var left = len
            while (left > 0) {
                if (n == CHUNK) flushChunk(false) // only once more is coming, so the last chunk is known
                val take = minOf(left, CHUNK - n)
                System.arraycopy(b, at, buf, n, take); n += take; at += take; left -= take
            }
        }
        private fun flushChunk(last: Boolean) { out.write(seal(key, chunkNonce(count++, last), buf, n)); n = 0 }
        override fun close() { if (closed) return; closed = true; flushChunk(true); out.close() }
    }

    private class Opening(private val input: InputStream, private val key: ByteArray) : InputStream() {
        private var plain = ByteArray(0); private var at = 0; private var count = 0L; private var done = false
        private var next = ByteArray(CHUNK + TAG); private var nextLen = readFully(input, next)
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at == plain.size) { if (done) return -1; fill() }
            val take = minOf(len, plain.size - at)
            System.arraycopy(plain, at, b, off, take); at += take
            return take
        }
        private fun fill() {
            val cur = next; val curLen = nextLen
            next = ByteArray(CHUNK + TAG); nextLen = if (curLen == CHUNK + TAG) readFully(input, next) else 0
            val last = nextLen == 0
            if (curLen < TAG || (last && curLen == TAG && count > 0)) throw Damaged()
            plain = try { open(key, chunkNonce(count++, last), cur, curLen) } catch (e: AEADBadTagException) { throw Damaged() }
            at = 0; done = last
        }
        override fun close() = input.close()
    }

    private fun headerLine(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw Damaged("This is not an Ebbflow backup.")
            if (b == '\n'.code) return out.toString("US-ASCII")
            out.write(b)
            if (out.size() > 200) throw Damaged("This is not an Ebbflow backup.")
        }
    }

    private fun readFully(input: InputStream, into: ByteArray): Int {
        var n = 0
        while (n < into.size) { val r = input.read(into, n, into.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun aead(mode: Int, key: ByteArray, nonce: ByteArray, data: ByteArray, len: Int): ByteArray =
        Cipher.getInstance("ChaCha20-Poly1305").run { init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce)); doFinal(data, 0, len) }
    private fun seal(key: ByteArray, nonce: ByteArray, data: ByteArray, len: Int) = aead(Cipher.ENCRYPT_MODE, key, nonce, data, len)
    private fun open(key: ByteArray, nonce: ByteArray, data: ByteArray, len: Int) = aead(Cipher.DECRYPT_MODE, key, nonce, data, len)

    private fun b64(b: ByteArray) = Base64.getEncoder().withoutPadding().encodeToString(b)
    private fun unb64(s: String): ByteArray = try { Base64.getDecoder().decode(s) } catch (e: IllegalArgumentException) { throw Damaged() }

    internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256")); doFinal(data) }

    /** HKDF-SHA256 for one 32-byte key (RFC 5869). */
    private fun hkdf(secret: ByteArray, salt: ByteArray, info: String): ByteArray =
        hmac(hmac(salt, secret), info.toByteArray() + byteArrayOf(1))
}

/** scrypt (RFC 7914). Android has no scrypt of its own. */
object Scrypt {
    fun derive(pass: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, length: Int): ByteArray {
        require(n > 1 && n and (n - 1) == 0) { "N must be a power of two" }
        val blocks = pbkdf2(pass, salt, p * 128 * r)
        for (i in 0 until p) mix(blocks, i * 128 * r, n, r)
        return pbkdf2(pass, blocks, length)
    }

    /** PBKDF2-HMAC-SHA256 with one iteration, which is all scrypt uses. */
    private fun pbkdf2(pass: ByteArray, salt: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length); var at = 0; var i = 1
        while (at < length) {
            val t = Age.hmac(pass, salt + byteArrayOf((i ushr 24).toByte(), (i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte()))
            val take = minOf(t.size, length - at); System.arraycopy(t, 0, out, at, take); at += take; i++
        }
        return out
    }

    private fun mix(b: ByteArray, off: Int, n: Int, r: Int) {
        val words = 32 * r
        var x = IntArray(words) { i -> val o = off + i * 4
            (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24) }
        var y = IntArray(words)
        // Rows, not one array: a phone's heap has room for 64 MB in pieces more readily than in one.
        val v = Array(n) { IntArray(0) }
        for (i in 0 until n) { v[i] = x.copyOf(); blockMix(x, y, r); val t = x; x = y; y = t }
        for (i in 0 until n) {
            val row = v[x[(2 * r - 1) * 16] and (n - 1)]
            for (k in 0 until words) x[k] = x[k] xor row[k]
            blockMix(x, y, r); val t = x; x = y; y = t
        }
        for (i in 0 until words) { val o = off + i * 4
            b[o] = x[i].toByte(); b[o + 1] = (x[i] ushr 8).toByte(); b[o + 2] = (x[i] ushr 16).toByte(); b[o + 3] = (x[i] ushr 24).toByte() }
    }

    private fun blockMix(input: IntArray, out: IntArray, r: Int) {
        val x = input.copyOfRange((2 * r - 1) * 16, 2 * r * 16)
        for (i in 0 until 2 * r) {
            for (k in 0 until 16) x[k] = x[k] xor input[i * 16 + k]
            salsa8(x)
            System.arraycopy(x, 0, out, (if (i % 2 == 0) i / 2 else r + i / 2) * 16, 16)
        }
    }

    private fun salsa8(b: IntArray) {
        val x = b.copyOf()
        fun q(a: Int, c: Int, d: Int, s: Int) { x[a] = x[a] xor Integer.rotateLeft(x[c] + x[d], s) }
        repeat(4) {
            q(4, 0, 12, 7); q(8, 4, 0, 9); q(12, 8, 4, 13); q(0, 12, 8, 18)
            q(9, 5, 1, 7); q(13, 9, 5, 9); q(1, 13, 9, 13); q(5, 1, 13, 18)
            q(14, 10, 6, 7); q(2, 14, 10, 9); q(6, 2, 14, 13); q(10, 6, 2, 18)
            q(3, 15, 11, 7); q(7, 3, 15, 9); q(11, 7, 3, 13); q(15, 11, 7, 18)
            q(1, 0, 3, 7); q(2, 1, 0, 9); q(3, 2, 1, 13); q(0, 3, 2, 18)
            q(6, 5, 4, 7); q(7, 6, 5, 9); q(4, 7, 6, 13); q(5, 4, 7, 18)
            q(11, 10, 9, 7); q(8, 11, 10, 9); q(9, 8, 11, 13); q(10, 9, 8, 18)
            q(12, 15, 14, 7); q(13, 12, 15, 9); q(14, 13, 12, 13); q(15, 14, 13, 18)
        }
        for (i in 0 until 16) b[i] += x[i]
    }
}
