package ai.ebbflow.eeg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How two seconds of signal are divided over three bands: theta 4-8, alpha 8-13 and low beta 13-20 Hz, as centred log
 * shares. Only the division counts, never the strength, because strength follows how the cups sit.
 *
 * Nothing above 20 Hz is used. Muscle reaches the scalp from about there, and most of all over the temples, where these
 * electrodes are (Muthukumaraswamy 2013, 10.3389/fnhum.2013.00138). 30-45 Hz serves only to notice a tight jaw.
 */
class Shape(val theta: Double, val alpha: Double, val beta: Double) {
    val values: DoubleArray get() = doubleArrayOf(theta, alpha, beta)
}

/** Cuts the stream into windows of about two seconds, one every second. */
class ShapeReader {
    /** One window: its shape, or null when too few channels could be used. */
    class Window(val shape: Shape?, val usable: Int)

    private val ring = Array(Mw75Constants.NUM_EEG_CHANNELS) { DoubleArray(SIZE) }
    private var filled = 0
    private var at = 0
    private var sinceLast = 0

    fun reset() { filled = 0; at = 0; sinceLast = 0 }

    fun add(p: EegPacket): Window? {
        for (c in ring.indices) ring[c][at] = p.channels.getOrElse(c) { Double.NaN }
        at = (at + 1) % SIZE; if (filled < SIZE) filled++; sinceLast++
        if (filled < SIZE || sinceLast < HOP) return null
        sinceLast = 0
        val good = ring.mapNotNull { r -> channel(DoubleArray(SIZE) { r[(at + it) % SIZE] }) }
        if (good.size < MIN_CHANNELS) return Window(null, good.size)
        fun mid(k: Int) = good.map { it[k] }.sorted().let { l -> if (l.size % 2 == 1) l[l.size / 2] else (l[l.size / 2 - 1] + l[l.size / 2]) / 2 }
        return Window(Shape(mid(0), mid(1), mid(2)), good.size)
    }

    /** The three log shares of one channel, or null when it is off, flat, moving or full of muscle. */
    private fun channel(x: DoubleArray): DoubleArray? {
        if (x.any { !it.isFinite() || abs(it) > LEAD_OFF_UV }) return null
        level(x)
        val spread = sqrt(x.sumOf { it * it } / SIZE)
        if (spread < FLAT_UV) return null
        for (i in 1 until SIZE) if (abs(x[i] - x[i - 1]) > JUMP_UV) return null
        val re = DoubleArray(SIZE) { x[it] * HANN[it] }; val im = DoubleArray(SIZE)
        fft(re, im)
        fun power(lo: Double, hi: Double): Double { var s = 0.0; var n = 0; for (k in 1 until SIZE / 2) { val f = k * HZ; if (f >= lo && f < hi) { s += re[k] * re[k] + im[k] * im[k]; n++ } }; return if (n == 0) 0.0 else s / n }
        val low = power(13.0, 20.0)
        if (power(30.0, 45.0) > low) return null // The brain's own signal falls with frequency. This rises: muscle, or only noise.
        if (sqrt(power(1.0, 4.0) * 6 * 2.67 / (SIZE.toDouble() * SIZE)) * sqrt(2.0) > MOVE_UV) return null
        val logs = doubleArrayOf(power(4.0, 8.0) * 4, power(8.0, 13.0) * 5, low * 7).map { ln(it.coerceAtLeast(1e-12)) }
        val mean = logs.average()
        return DoubleArray(3) { logs[it] - mean }
    }

    /** Takes out the offset and the slow drift: these electrodes are coupled straight to the skin. */
    private fun level(x: DoubleArray) {
        val m = (SIZE - 1) / 2.0; val mean = x.average(); var up = 0.0; var down = 0.0
        for (i in x.indices) { up += (i - m) * (x[i] - mean); down += (i - m) * (i - m) }
        val slope = up / down
        for (i in x.indices) x[i] -= mean + slope * (i - m)
    }

    companion object {
        const val RATE = 500.0
        const val SIZE = 1024
        const val HOP = 512
        const val SECONDS = HOP / RATE
        const val MIN_CHANNELS = 4
        private const val HZ = RATE / SIZE
        /** An electrode that touches nothing reads about 200,000 microvolts. */
        private const val LEAD_OFF_UV = 100_000.0
        private const val FLAT_UV = 0.3
        private const val JUMP_UV = 100.0
        private const val MOVE_UV = 60.0
        private val HANN = DoubleArray(SIZE) { 0.5 - 0.5 * cos(2 * PI * it / SIZE) }

        internal fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size; var j = 0
            for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j or bit; if (i < j) { re[i] = re[j].also { re[j] = re[i] }; im[i] = im[j].also { im[j] = im[i] } } }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len; val wr = cos(ang); val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cr = 1.0; var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val tr = re[b] * cr - im[b] * ci; val ti = re[b] * ci + im[b] * cr
                        re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                        val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
