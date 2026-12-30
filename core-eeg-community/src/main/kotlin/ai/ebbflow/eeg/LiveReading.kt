package ai.ebbflow.eeg

import kotlin.math.exp
import kotlin.math.roundToInt

enum class NowState { CONCENTRATING, BETWEEN, RESTING }
enum class NowWhy { OFF, UNTAUGHT, SETTLING, SIGNAL }

/** What can be said at this moment: a state with its level, or why there is none. */
data class NowReading(val state: NowState? = null, /** 0 like their rest, 100 like their concentrating. */ val level: Int? = null, val why: NowWhy? = NowWhy.OFF, /** Seconds of rest still needed. */ val settle: Int = 0)

/**
 * The live reading: the person's place between their own two examples, smoothed over about twelve seconds, with states that
 * have to be left clearly before they change. It says nothing while it is untaught, in the first forty seconds, and whenever
 * more than half of the last fifteen seconds could not be used.
 */
class LiveReading(private val own: OwnRest?) {
    private val reader = ShapeReader()
    private val first = mutableListOf<Shape>()
    private var shift: DoubleArray? = null
    private val recent = ArrayDeque<Boolean>()
    private var mean = 0.5
    private var seen = 0
    private var state: NowState? = null
    private var next: NowState? = null
    private var nextFor = 0
    private val taught = own != null && own.told >= OwnRest.ENOUGH

    var now = NowReading(why = if (taught) NowWhy.SETTLING else NowWhy.UNTAUGHT, settle = SETTLE_SECONDS); private set

    /** Find today's rest again, for example after moving the headset. */
    fun again() { first.clear(); shift = null; forget(); recent.clear(); now = NowReading(why = if (taught) NowWhy.SETTLING else NowWhy.UNTAUGHT, settle = SETTLE_SECONDS) }

    private fun forget() { mean = 0.5; seen = 0; state = null; next = null; nextFor = 0 }

    /** The new reading about once a second, else null. */
    fun add(p: EegPacket): NowReading? {
        val w = reader.add(p) ?: return null
        if (own == null || !taught) return now
        recent.addLast(w.shape != null); while (recent.size > LOOK_BACK) recent.removeFirst()
        val poor = recent.size >= 4 && recent.count { !it } * 2 > recent.size
        val sh = shift
        if (sh == null) {
            w.shape?.let { first += it }
            if (first.size >= SETTLE) shift = own.shift(first)
            now = if (poor) NowReading(why = NowWhy.SIGNAL) else NowReading(why = NowWhy.SETTLING, settle = ((SETTLE - first.size + ENOUGH_SEEN) * ShapeReader.SECONDS).roundToInt().coerceAtLeast(1))
            return now
        }
        if (poor) { forget(); now = NowReading(why = NowWhy.SIGNAL); return now }
        val s = w.shape ?: return now
        // One odd second must not pull the mean across: a place counts for at most half a step past either example.
        val at = own.place(s, sh).coerceIn(-REACH, 1 + REACH)
        seen++; val k = maxOf(1.0 / seen, STEP); mean += k * (at - mean)
        if (seen < ENOUGH_SEEN) { now = NowReading(why = NowWhy.SETTLING, settle = ((ENOUGH_SEEN - seen) * ShapeReader.SECONDS).roundToInt()); return now }
        val level = mean.coerceIn(0.0, 1.0); val want = state(level)
        if (state == null) state = want
        else if (want == state) { next = null; nextFor = 0 }
        else { if (want == next) nextFor++ else { next = want; nextFor = 1 }; if (nextFor >= HOLD) { state = want; next = null; nextFor = 0 } }
        now = NowReading(state, (level * 100).roundToInt(), null)
        return now
    }

    /** A state is entered further in than it is left. */
    private fun state(x: Double): NowState = when (state) {
        NowState.CONCENTRATING -> if (x >= .55) NowState.CONCENTRATING else if (x <= .3) NowState.RESTING else NowState.BETWEEN
        NowState.RESTING -> if (x <= .45) NowState.RESTING else if (x >= .7) NowState.CONCENTRATING else NowState.BETWEEN
        else -> if (x >= .7) NowState.CONCENTRATING else if (x <= .3) NowState.RESTING else NowState.BETWEEN
    }

    companion object {
        /** Windows of rest at the start of every recording: the cups never sit the same way twice. */
        const val SETTLE = 30
        private const val ENOUGH_SEEN = 8
        val SETTLE_SECONDS = ((SETTLE + ENOUGH_SEEN) * ShapeReader.SECONDS).roundToInt()
        private const val LOOK_BACK = 15
        /** Seconds a new state has to last before it is said. */
        private const val HOLD = 6
        private const val REACH = 1.0
        private val STEP = 1 - exp(-ShapeReader.SECONDS / 12.0)
    }
}
