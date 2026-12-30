package ai.ebbflow.eeg

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A headset that does not exist, for trying things without one. It makes twelve channels of noise that falls with frequency
 * the way a brain's does, with a little more alpha at rest and more theta while concentrating, and goes through the same code
 * as the real one. Whatever comes out of it must be marked as a sample wherever it shows.
 *
 * How far apart it puts the two is made up. It says nothing about how well the real headset can tell them apart.
 */
class MadeUpHeadset(seed: Int = 7, private val clear: Double = 1.0) {
    enum class Doing { REST, CONCENTRATE, /** The cups lifted off. */ LOOSE, /** Teeth clenched. */ JAW }

    private val rnd = Random(seed)
    private val slow = Array(CH) { DoubleArray(3) }
    private val alpha = Array(CH) { Band(10.0, rnd) }
    private val theta = Array(CH) { Band(6.0, rnd) }
    private val offset = DoubleArray(CH) { rnd.nextDouble(-200.0, 200.0) }
    private var n = 0L
    /** 0 at rest, 1 while concentrating: people change over, they don't switch. */
    private var effort = 0.0
    private var spare = Double.NaN

    fun next(doing: Doing): EegPacket {
        n++
        effort += ((if (doing == Doing.CONCENTRATE) 1.0 else 0.0) - effort) / (2 * ShapeReader.RATE)
        val a = 5.0 - 1.6 * clear * effort; val t = 3.0 + 1.6 * clear * effort
        val channels = List(CH) { c ->
            val w = gauss(); val s = slow[c]
            s[0] = .997 * s[0] + w * .30; s[1] = .97 * s[1] + w * .55; s[2] = .80 * s[2] + w * .55
            var x = offset[c] + s[0] + s[1] + s[2] + a * alpha[c].next() + t * theta[c].next()
            if (doing == Doing.JAW) x += 30 * gauss()
            if (doing == Doing.LOOSE && c % 4 != 0) x = LEAD_OFF
            x
        }
        return EegPacket(n * 2, Mw75Constants.EEG_EVENT_ID, (n % 256).toInt(), 0f, 0f, channels, 0)
    }

    private fun gauss(): Double { if (!spare.isNaN()) return spare.also { spare = Double.NaN }; var u: Double; var v: Double; var s: Double
        do { u = rnd.nextDouble(-1.0, 1.0); v = rnd.nextDouble(-1.0, 1.0); s = u * u + v * v } while (s >= 1 || s == 0.0)
        val k = sqrt(-2 * kotlin.math.ln(s) / s); spare = v * k; return u * k }

    /** A rhythm that swells and fades, as real ones do. */
    private class Band(private val hz: Double, private val rnd: Random) {
        private var phase = rnd.nextDouble() * 2 * PI; private var size = 1.0
        fun next(): Double { phase += 2 * PI * (hz + rnd.nextDouble(-6.0, 6.0)) / ShapeReader.RATE; size += (1.0 - size) / 400 + rnd.nextDouble(-.03, .03); return sin(phase) * size.coerceIn(0.1, 2.0) }
    }

    companion object {
        private const val CH = Mw75Constants.NUM_EEG_CHANNELS
        private const val LEAD_OFF = 200_001.17

        /** Teaches the reading from the made-up headset itself, faster than time. */
        fun taught(seed: Int = 11): OwnRest? { val h = MadeUpHeadset(seed); val t = Teaching(); while (!t.done) t.add(h.next(if (t.step.asked == Asked.REST) Doing.REST else Doing.CONCENTRATE)); return t.result(0L) }

        /** What it does by itself: concentrate, rest, a loose cup, a clenched jaw, and round again. */
        fun doing(second: Long): Doing = when (second % 170) { in 0 until 60 -> Doing.CONCENTRATE; in 60 until 120 -> Doing.REST; in 120 until 145 -> Doing.LOOSE; else -> Doing.JAW }
    }
}
