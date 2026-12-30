package ai.ebbflow.baseline.app.now

import ai.ebbflow.eeg.Asked
import ai.ebbflow.eeg.EegPacket
import ai.ebbflow.eeg.LiveReading
import ai.ebbflow.eeg.NowReading
import ai.ebbflow.eeg.NowState
import ai.ebbflow.eeg.NowWhy
import ai.ebbflow.eeg.OwnRest
import ai.ebbflow.eeg.Teaching
import android.content.Context
import android.os.SystemClock
import com.asystemofcells.rhythmnow.RhythmNow
import com.asystemofcells.rhythmnow.RhythmNowContract
import com.asystemofcells.rhythmnow.RhythmNowProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/** The one live reading in the app: the screens, the bubble and the provider all look here. It is never written down. */
object NowHub {
    data class State(
        val reading: NowReading = NowReading(), /** A made-up headset is speaking. */ val sample: Boolean = false,
        /** On the phone's own clock since it started. */ val since: Long = 0, val at: Long = 0,
        val teaching: Teaching.Step? = null, /** What the last teaching came to, until the page is left. */ val taught: Result? = null,
    )
    sealed interface Result { data object TooLittle : Result; data class Told(val share: Double) : Result { val enough get() = share >= OwnRest.ENOUGH } }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    /** The recording under way, for the two things a person can ask of it. */
    @Volatile var session: NowSession? = null; internal set

    internal fun update(by: (State) -> State) = _state.update(by)

    /** As the other apps read it. */
    fun row(): RhythmNow { val s = _state.value; val r = s.reading; val now = SystemClock.elapsedRealtime()
        return RhythmNow.of(when (r.state) { NowState.CONCENTRATING -> RhythmNowContract.STATE_CONCENTRATING; NowState.BETWEEN -> RhythmNowContract.STATE_BETWEEN; NowState.RESTING -> RhythmNowContract.STATE_RESTING; null -> RhythmNowContract.STATE_UNKNOWN }, r.level,
            when (r.why) { NowWhy.OFF -> RhythmNowContract.WHY_OFF; NowWhy.UNTAUGHT -> RhythmNowContract.WHY_UNTAUGHT; NowWhy.SETTLING -> RhythmNowContract.WHY_SETTLING; NowWhy.SIGNAL -> RhythmNowContract.WHY_SIGNAL; null -> "" },
            now - s.since, GOOD_FOR_MS - (now - s.at), s.sample, OwnRest.ALGO)
    }
    const val GOOD_FOR_MS = 15_000L
}

/** One recording's reading. Fed from the thread that reads the headset, and only from there. */
class NowSession(private val app: Context, private val sample: Boolean, private var own: OwnRest?) {
    private var live = LiveReading(own)
    @Volatile private var teaching: Teaching? = null
    @Volatile private var wanted: (() -> Unit)? = null
    private var told: NowReading? = null
    private var toldAt = 0L

    /** What is asked of the person at this moment, while they teach. */
    val asked: Asked? get() = teaching?.step?.asked

    init { NowHub.session = this; NowHub.update { NowHub.State(live.now, sample, now(), now()) } }

    /** Asked from the screen, done on the headset's thread. */
    fun teach() { wanted = { teaching = Teaching(); NowHub.update { it.copy(taught = null) } } }
    fun stopTeaching() { wanted = { teaching = null; NowHub.update { it.copy(teaching = null, taught = null) } } }
    fun restAgain() { wanted = { live.again() } }

    fun add(p: EegPacket) {
        wanted?.let { wanted = null; it() }
        teaching?.let { t -> t.add(p); val step = t.step; if (t.done) finish(t) else if (NowHub.state.value.teaching != step) NowHub.update { it.copy(teaching = step) } }
        say(live.add(p) ?: return)
    }

    private fun finish(t: Teaching) {
        teaching = null; val r = t.result(System.currentTimeMillis())
        if (r != null && r.told >= OwnRest.ENOUGH) { own = r; if (!sample) NowStore.get(app).teach(r); live = LiveReading(r) }
        NowHub.update { it.copy(teaching = null, taught = if (r == null) NowHub.Result.TooLittle else NowHub.Result.Told(r.told)) }
    }

    private fun say(r: NowReading) {
        val t = now(); NowHub.update { it.copy(reading = r, at = t, since = if (it.reading.state == r.state && it.reading.why == r.why) it.since else t) }
        val was = told
        // The others are told when it changes, and now and then so that what they hold stays good.
        if (was == null || was.state != r.state || was.why != r.why || abs((was.level ?: 0) - (r.level ?: 0)) >= 4 || t - toldAt >= 5_000) { told = r; toldAt = t; RhythmNowProvider.changed(app) }
    }

    fun close() { if (NowHub.session === this) { NowHub.session = null; NowHub.update { NowHub.State() }; RhythmNowProvider.changed(app) } }

    private fun now() = SystemClock.elapsedRealtime()
}
