package ai.ebbflow.rhythm

/** SHA-256 (FIPS 180-4) in plain Kotlin. */
internal class PureHash : Hash {
    private val h = intArrayOf(0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(), 0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19)
    private val block = ByteArray(64); private val w = IntArray(64); private var n = 0; private var total = 0L

    override fun update(data: ByteArray, offset: Int, length: Int) {
        total += length; var at = offset; var left = length
        while (left > 0) {
            val take = minOf(left, 64 - n); data.copyInto(block, n, at, at + take); n += take; at += take; left -= take
            if (n == 64) { mix(); n = 0 }
        }
    }

    override fun digest(): ByteArray {
        val bits = total * 8
        block[n++] = 0x80.toByte()
        if (n > 56) { block.fill(0, n, 64); mix(); n = 0 }
        block.fill(0, n, 56)
        for (i in 0 until 8) block[56 + i] = (bits ushr (56 - 8 * i)).toByte()
        mix()
        return ByteArray(32) { (h[it / 4] ushr (24 - 8 * (it % 4))).toByte() }
    }

    private fun mix() {
        for (i in 0 until 16) w[i] = ((block[4 * i].toInt() and 0xff) shl 24) or ((block[4 * i + 1].toInt() and 0xff) shl 16) or ((block[4 * i + 2].toInt() and 0xff) shl 8) or (block[4 * i + 3].toInt() and 0xff)
        for (i in 16 until 64) {
            val a = w[i - 15]; val b = w[i - 2]
            w[i] = w[i - 16] + (a.rotateRight(7) xor a.rotateRight(18) xor (a ushr 3)) + w[i - 7] + (b.rotateRight(17) xor b.rotateRight(19) xor (b ushr 10))
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0 until 64) {
            val t1 = hh + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + K[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }

    companion object {
        /** The first 32 bits of the fractional parts of the cube roots of the first 64 primes. */
        private val K = longArrayOf(
            0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
            0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
            0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
            0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2).let { l -> IntArray(64) { l[it].toInt() } }

        fun hmac(key: ByteArray, data: ByteArray): ByteArray {
            val k = ByteArray(64); (if (key.size > 64) PureHash().run { update(key); digest() } else key).copyInto(k)
            val inner = PureHash().run { update(ByteArray(64) { (k[it].toInt() xor 0x36).toByte() }); update(data); digest() }
            return PureHash().run { update(ByteArray(64) { (k[it].toInt() xor 0x5c).toByte() }); update(inner); digest() }
        }
    }
}

/** ChaCha20-Poly1305 (RFC 8439) without extra data, in plain Kotlin. */
internal object PureSeal {
    fun seal(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length + 16); data.copyInto(out, 0, 0, length)
        stream(key, nonce, 1, out, length)
        tag(key, nonce, out, length).copyInto(out, length)
        return out
    }

    fun open(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray? {
        if (length < 16) return null
        val n = length - 16; val want = tag(key, nonce, data, n)
        var off = 0; for (i in 0 until 16) off = off or (want[i].toInt() xor data[n + i].toInt())
        if (off != 0) return null
        return data.copyOf(n).also { stream(key, nonce, 1, it, n) }
    }

    private fun le(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24)

    private fun block(key: ByteArray, nonce: ByteArray, counter: Int, out: ByteArray) {
        val s = IntArray(16)
        s[0] = 0x61707865; s[1] = 0x3320646e; s[2] = 0x79622d32; s[3] = 0x6b206574
        for (i in 0 until 8) s[4 + i] = le(key, 4 * i)
        s[12] = counter; for (i in 0 until 3) s[13 + i] = le(nonce, 4 * i)
        val x = s.copyOf()
        fun q(a: Int, b: Int, c: Int, d: Int) {
            x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(16); x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(12)
            x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(8); x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(7)
        }
        repeat(10) { q(0, 4, 8, 12); q(1, 5, 9, 13); q(2, 6, 10, 14); q(3, 7, 11, 15); q(0, 5, 10, 15); q(1, 6, 11, 12); q(2, 7, 8, 13); q(3, 4, 9, 14) }
        for (i in 0 until 16) { val v = x[i] + s[i]; out[4 * i] = v.toByte(); out[4 * i + 1] = (v ushr 8).toByte(); out[4 * i + 2] = (v ushr 16).toByte(); out[4 * i + 3] = (v ushr 24).toByte() }
    }

    private fun stream(key: ByteArray, nonce: ByteArray, from: Int, data: ByteArray, length: Int) {
        val b = ByteArray(64); var at = 0; var counter = from
        while (at < length) { block(key, nonce, counter++, b); val n = minOf(64, length - at); for (i in 0 until n) data[at + i] = (data[at + i].toInt() xor b[i].toInt()).toByte(); at += n }
    }

    private fun tag(key: ByteArray, nonce: ByteArray, cipher: ByteArray, length: Int): ByteArray {
        val one = ByteArray(64); block(key, nonce, 0, one)
        val pad = (16 - length % 16) % 16
        val m = ByteArray(length + pad + 16); cipher.copyInto(m, 0, 0, length)
        for (i in 0 until 8) m[length + pad + 8 + i] = (length.toLong() ushr (8 * i)).toByte()
        return poly(one, m)
    }

    /** Poly1305 with five limbs of 26 bits. */
    private fun poly(key: ByteArray, m: ByteArray): ByteArray {
        fun w(b: ByteArray, o: Int) = le(b, o).toLong() and 0xffffffffL
        val r0 = w(key, 0) and 0x3ffffff; val r1 = (w(key, 3) ushr 2) and 0x3ffff03; val r2 = (w(key, 6) ushr 4) and 0x3ffc0ff
        val r3 = (w(key, 9) ushr 6) and 0x3f03fff; val r4 = (w(key, 12) ushr 8) and 0x00fffff
        val s1 = r1 * 5; val s2 = r2 * 5; val s3 = r3 * 5; val s4 = r4 * 5
        var h0 = 0L; var h1 = 0L; var h2 = 0L; var h3 = 0L; var h4 = 0L
        for (o in m.indices step 16) { // always whole blocks: the caller pads
            h0 += w(m, o) and 0x3ffffff; h1 += (w(m, o + 3) ushr 2) and 0x3ffffff; h2 += (w(m, o + 6) ushr 4) and 0x3ffffff
            h3 += w(m, o + 9) ushr 6 and 0x3ffffff; h4 += (w(m, o + 12) ushr 8) or (1L shl 24)
            val d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1
            val d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2
            val d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3
            val d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4
            val d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0
            var c = d0 ushr 26; h0 = d0 and 0x3ffffff
            val e1 = d1 + c; c = e1 ushr 26; h1 = e1 and 0x3ffffff
            val e2 = d2 + c; c = e2 ushr 26; h2 = e2 and 0x3ffffff
            val e3 = d3 + c; c = e3 ushr 26; h3 = e3 and 0x3ffffff
            val e4 = d4 + c; c = e4 ushr 26; h4 = e4 and 0x3ffffff
            h0 += c * 5; c = h0 ushr 26; h0 = h0 and 0x3ffffff; h1 += c
        }
        var c = h1 ushr 26; h1 = h1 and 0x3ffffff; h2 += c; c = h2 ushr 26; h2 = h2 and 0x3ffffff; h3 += c; c = h3 ushr 26; h3 = h3 and 0x3ffffff
        h4 += c; c = h4 ushr 26; h4 = h4 and 0x3ffffff; h0 += c * 5; c = h0 ushr 26; h0 = h0 and 0x3ffffff; h1 += c
        var g0 = h0 + 5; c = g0 ushr 26; g0 = g0 and 0x3ffffff
        var g1 = h1 + c; c = g1 ushr 26; g1 = g1 and 0x3ffffff
        var g2 = h2 + c; c = g2 ushr 26; g2 = g2 and 0x3ffffff
        var g3 = h3 + c; c = g3 ushr 26; g3 = g3 and 0x3ffffff
        val g4 = h4 + c - (1L shl 26)
        if (g4 >= 0) { h0 = g0; h1 = g1; h2 = g2; h3 = g3; h4 = g4 }
        val f = longArrayOf((h0 or (h1 shl 26)) and 0xffffffffL, ((h1 ushr 6) or (h2 shl 20)) and 0xffffffffL, ((h2 ushr 12) or (h3 shl 14)) and 0xffffffffL, ((h3 ushr 18) or (h4 shl 8)) and 0xffffffffL)
        val out = ByteArray(16); var carry = 0L
        for (i in 0 until 4) { carry += f[i] + w(key, 16 + 4 * i); for (k in 0 until 4) out[4 * i + k] = (carry ushr (8 * k)).toByte(); carry = carry ushr 32 }
        return out
    }
}

internal object Crc32 {
    private val table = IntArray(256) { n -> var c = n; repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }; c }
    fun update(crc: Int, b: ByteArray, off: Int, len: Int): Int { var c = crc.inv(); for (i in off until off + len) c = table[(c xor b[i].toInt()) and 0xff] xor (c ushr 8); return c.inv() }
}

/** Reads a zip from front to back, as the platform readers do. */
internal class PureZipReader(private val src: ByteSource) : ZipReader {
    private val buf = ByteArray(32 * 1024); private var at = 0; private var end = 0
    private var stored = -1L; private var inflate: Inflate? = null; private var descriptor = false; private var open = false; private var crc = 0; private var promised = 0; private var size = 0L

    private fun byte(): Int { if (at == end) { end = src.read(buf); at = 0; if (end <= 0) { end = 0; return -1 } }; return buf[at++].toInt() and 0xff }
    private fun need(): Int = byte().also { if (it < 0) throw CutOff() }
    private fun u16() = need() or (need() shl 8)
    private fun u32(): Long = u16().toLong() or (u16().toLong() shl 16)

    override fun next(): String? {
        if (open) { val skip = ByteArray(8192); while (read(skip, 0, skip.size) >= 0) { /* to the end of this file */ } }
        val a = byte(); if (a < 0) return null
        val sig = a.toLong() or (need().toLong() shl 8) or (u16().toLong() shl 16)
        if (sig != 0x04034b50L) return null // the directory at the end, or not a zip
        u16(); val flags = u16(); val method = u16(); u32(); promised = u32().toInt(); val packed = u32(); u32()
        val nameLen = u16(); val extra = u16()
        val name = ByteArray(nameLen) { need().toByte() }.decodeToString(); repeat(extra) { need() }
        if (flags and 1 != 0) throw BadZip()
        descriptor = flags and 8 != 0; crc = 0; size = 0; open = true
        when (method) {
            0 -> { if (descriptor && !name.endsWith("/")) throw BadZip(); stored = packed; inflate = null }
            8 -> { stored = -1; inflate = Inflate(::byte) }
            else -> throw BadZip()
        }
        return name
    }

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (!open) return -1
        if (length == 0) return 0
        val z = inflate
        val n = if (z != null) z.read(into, offset, length) else {
            if (stored == 0L) -1 else { val want = minOf(length.toLong(), stored).toInt(); var i = 0; while (i < want) into[offset + i++] = need().toByte(); stored -= want; want }
        }
        if (n < 0) {
            open = false
            if (descriptor) { var c = u32(); if (c == 0x08074b50L) c = u32(); promised = c.toInt(); u32(); u32() }
            if (crc != promised) throw BadZip()
            return -1
        }
        crc = Crc32.update(crc, into, offset, n); size += n
        return n
    }

    override fun close() = src.close()
}

/** Raw deflate (RFC 1951), decoded as it is read. */
internal class Inflate(private val next: () -> Int) {
    private var hold = 0; private var bits = 0
    private val window = ByteArray(32 * 1024); private var pos = 0; private var total = 0L
    private var last = false; private var state = HEAD; private var left = 0; private var copy = 0; private var from = 0
    private var lit: Huffman = FIXED_LIT; private var dist: Huffman = FIXED_DIST

    private fun bit(n: Int): Int {
        while (bits < n) { val b = next(); if (b < 0) throw CutOff(); hold = hold or (b shl bits); bits += 8 }
        val v = hold and ((1 shl n) - 1); hold = hold ushr n; bits -= n
        return v
    }

    private class Huffman(lengths: IntArray, n: Int = lengths.size) {
        val count = IntArray(16); val symbol: IntArray
        init {
            for (i in 0 until n) count[lengths[i]]++
            count[0] = 0
            val offs = IntArray(16); for (l in 1 until 15) offs[l + 1] = offs[l] + count[l]
            symbol = IntArray(n); for (i in 0 until n) if (lengths[i] != 0) symbol[offs[lengths[i]]++] = i
        }
    }

    private fun decode(h: Huffman): Int {
        var code = 0; var first = 0; var index = 0
        for (len in 1..15) {
            code = code or bit(1); val c = h.count[len]
            if (code - c < first) return h.symbol[index + (code - first)]
            index += c; first = (first + c) shl 1; code = code shl 1
        }
        throw BadZip()
    }

    private fun put(b: Byte, into: ByteArray, at: Int) { into[at] = b; window[pos] = b; pos = (pos + 1) and 0x7fff; total++ }

    fun read(into: ByteArray, offset: Int, length: Int): Int {
        var n = 0
        while (n < length) when {
            copy > 0 -> { put(window[from], into, offset + n++); from = (from + 1) and 0x7fff; copy-- }
            state == HEAD -> { if (last) return if (n == 0) -1 else n; head() }
            state == STORED -> if (left == 0) state = HEAD else { val b = next(); if (b < 0) throw CutOff(); put(b.toByte(), into, offset + n++); left-- }
            else -> {
                val s = decode(lit)
                when {
                    s < 256 -> put(s.toByte(), into, offset + n++)
                    s == 256 -> state = HEAD
                    s > 285 -> throw BadZip()
                    else -> {
                        copy = LEN[s - 257] + bit(LEN_BITS[s - 257])
                        val d = decode(dist); if (d > 29) throw BadZip()
                        val far = DIST[d] + bit(DIST_BITS[d]); if (far > total) throw BadZip()
                        from = (pos - far) and 0x7fff
                    }
                }
            }
        }
        return n
    }

    private fun head() {
        last = bit(1) == 1
        when (bit(2)) {
            0 -> { hold = 0; bits = 0; left = raw16(); if (left xor 0xffff != raw16()) throw BadZip(); state = STORED }
            1 -> { lit = FIXED_LIT; dist = FIXED_DIST; state = CODES }
            2 -> { dynamic(); state = CODES }
            else -> throw BadZip()
        }
    }
    private fun raw16(): Int { val a = next(); val b = next(); if (a < 0 || b < 0) throw CutOff(); return a or (b shl 8) }

    private fun dynamic() {
        val nl = bit(5) + 257; val nd = bit(5) + 1; val nc = bit(4) + 4
        if (nl > 286 || nd > 30) throw BadZip()
        val lengths = IntArray(320); for (i in 0 until nc) lengths[ORDER[i]] = bit(3)
        val codes = Huffman(lengths, 19); lengths.fill(0)
        var i = 0
        while (i < nl + nd) {
            val s = decode(codes)
            if (s < 16) { lengths[i++] = s; continue }
            val prev = if (s == 16) { if (i == 0) throw BadZip(); lengths[i - 1] } else 0
            var rep = when (s) { 16 -> 3 + bit(2); 17 -> 3 + bit(3); else -> 11 + bit(7) }
            if (i + rep > nl + nd) throw BadZip()
            while (rep-- > 0) lengths[i++] = prev
        }
        lit = Huffman(lengths, nl); dist = Huffman(lengths.copyOfRange(nl, nl + nd))
    }

    companion object {
        private const val HEAD = 0; private const val STORED = 1; private const val CODES = 2
        val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
        val LEN = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
        val LEN_BITS = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        val DIST = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
        val DIST_BITS = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
        private val FIXED_LIT = Huffman(IntArray(288) { when { it < 144 -> 8; it < 256 -> 9; it < 280 -> 7; else -> 8 } })
        private val FIXED_DIST = Huffman(IntArray(30) { 5 })
    }
}

/** Deflate with the fixed codes: not the smallest, but plain, and rows of JSON still shrink to about a fifth. */
internal object Deflate {
    fun pack(data: ByteArray): ByteArray {
        val out = BytesOut(); var hold = 0; var bits = 0; val chunk = ByteArray(4096); var c = 0
        fun put(v: Int, n: Int) { hold = hold or (v shl bits); bits += n; while (bits >= 8) { chunk[c++] = hold.toByte(); if (c == chunk.size) { out.write(chunk, 0, c); c = 0 }; hold = hold ushr 8; bits -= 8 } }
        fun code(v: Int, n: Int) { var r = 0; for (i in 0 until n) if (v and (1 shl i) != 0) r = r or (1 shl (n - 1 - i)); put(r, n) }
        fun symbol(s: Int) = when { s < 144 -> code(0x30 + s, 8); s < 256 -> code(0x190 + s - 144, 9); s < 280 -> code(s - 256, 7); else -> code(0xC0 + s - 280, 8) }
        put(1, 1); put(1, 2)
        val head = IntArray(1 shl 15) { -1 }; val prev = IntArray(1 shl 15)
        fun hash(i: Int) = ((data[i].toInt() and 0xff) * 0x9E5F + (data[i + 1].toInt() and 0xff) * 0x3D + ((data[i + 2].toInt() and 0xff) shl 7)) and 0x7fff
        fun note(i: Int) { if (i + 2 < data.size) { val h = hash(i); prev[i and 0x7fff] = head[h]; head[h] = i } }
        var i = 0
        while (i < data.size) {
            var best = 0; var far = 0
            if (i + 2 < data.size) {
                var j = head[hash(i)]; var tries = 24; val max = minOf(258, data.size - i)
                while (j >= 0 && i - j <= 32_000 && tries-- > 0) {
                    var l = 0; while (l < max && data[j + l] == data[i + l]) l++
                    if (l > best) { best = l; far = i - j; if (l == max) break }
                    val p = prev[j and 0x7fff]; if (p >= j) break; j = p
                }
            }
            if (best >= 3) {
                var s = Inflate.LEN.size - 1; while (Inflate.LEN[s] > best) s--
                symbol(257 + s); put(best - Inflate.LEN[s], Inflate.LEN_BITS[s])
                var d = Inflate.DIST.size - 1; while (Inflate.DIST[d] > far) d--
                code(d, 5); put(far - Inflate.DIST[d], Inflate.DIST_BITS[d])
                repeat(best) { note(i + it) }; i += best
            } else { symbol(data[i].toInt() and 0xff); note(i); i++ }
        }
        symbol(256); if (bits > 0) put(0, 8 - bits)
        out.write(chunk, 0, c)
        return out.bytes()
    }
}

internal class PureZipWriter(private val out: ByteSink) : ZipWriter {
    private val directory = BytesOut(); private var files = 0; private var at = 0L
    private fun BytesOut.u16(v: Int) { write(v); write(v ushr 8) }
    private fun BytesOut.u32(v: Long) { u16(v.toInt()); u16((v ushr 16).toInt()) }

    override fun file(path: String, bytes: ByteArray) {
        val name = path.encodeToByteArray(); val packed = Deflate.pack(bytes); val crc = Crc32.update(0, bytes, 0, bytes.size).toLong() and 0xffffffffL
        val head = BytesOut()
        head.u32(0x04034b50); head.u16(20); head.u16(0x800); head.u16(8); head.u32(DATE); head.u32(crc); head.u32(packed.size.toLong()); head.u32(bytes.size.toLong()); head.u16(name.size); head.u16(0); head.write(name)
        directory.u32(0x02014b50); directory.u16(20); directory.u16(20); directory.u16(0x800); directory.u16(8); directory.u32(DATE); directory.u32(crc)
        directory.u32(packed.size.toLong()); directory.u32(bytes.size.toLong()); directory.u16(name.size); directory.u16(0); directory.u16(0); directory.u16(0); directory.u16(0); directory.u32(0); directory.u32(at); directory.write(name)
        out.write(head.bytes()); out.write(packed); at += head.size + packed.size; files++
    }

    override fun close() {
        val end = BytesOut(); val size = directory.size
        // Past 65,535 files the count wraps; readers that go front to back, as Ebbflow does, never look at it.
        end.u32(0x06054b50); end.u16(0); end.u16(0); end.u16(files); end.u16(files); end.u32(size.toLong()); end.u32(at); end.u16(0)
        out.write(directory.bytes()); out.write(end.bytes()); out.close()
    }

    /** The first of January 1980, the oldest date a zip can hold: when a file was packed is nobody's business. */
    private companion object { const val DATE = 0x00210000L }
}
