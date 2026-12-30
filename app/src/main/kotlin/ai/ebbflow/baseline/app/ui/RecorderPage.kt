package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.baseline.app.model.StreamState
import ai.ebbflow.baseline.app.now.NowHub
import ai.ebbflow.baseline.app.now.NowStore
import ai.ebbflow.baseline.app.now.NowWords
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.eeg.Asked
import ai.ebbflow.eeg.NowWhy
import ai.ebbflow.eeg.Teaching
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the headset's page can ask for. */
interface HeadsetActs { fun start(madeUpOne: Boolean); fun stop(); fun restAgain(); fun bubble(on: Boolean); fun go(to: Place); fun back() }

private const val HONEST = "Compares the signal with two examples of your own: resting, and counting back in your head. It is a guess at effort, not a measure of attention, and the reading isn't kept. Ebbflow keeps only how good the signal was."

/** The EEG headset: what it says of the person, against their own examples, and how well it is being picked up. */
@Composable
fun RecorderPage(s: StreamState, n: NowHub.State, kept: NowStore.Kept, /** Apps that follow it, or null when none here asks to. */ follow: Int?, floats: Boolean, act: HeadsetActs) {
    val on = s.phase == StreamPhase.STREAMING; val busy = s.phase in setOf(StreamPhase.SCANNING, StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM); val r = n.reading; val taught = kept.own != null || s.sample
    Page("EEG headset", act::back, tip = HONEST, foot = {
        Row(verticalAlignment = Alignment.CenterVertically) { if (on || busy) Do("Stop", act::stop) else { Do("Record", { act.start(false) }); Spacer(Modifier.weight(1f)); Word("No headset? Try one", { act.start(true) }, strong = false) } }
    }) {
        Head(if (on) NowWords.of(r) else word(s.phase), Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
        Mid(listOfNotNull("Made-up headset, sample data".takeIf { s.sample }, s.deviceName.takeIf { !s.sample }, s.batteryPercent?.let { "Battery $it%" }, NowWords.more(r).takeIf { on }).joinToString(". "), Type.label)
        s.message?.takeIf { s.phase == StreamPhase.ERROR }?.let { T(it, Type.label, Modifier.padding(top = 10.dp)) }
        if (on && r.why != NowWhy.UNTAUGHT) { Between(r.level); Row(Modifier.flush()) { Word("Rest again", act::restAgain, strong = false, enabled = r.why != NowWhy.SETTLING) } }

        Part("Your two examples")
        Line(if (taught) "Teach it again" else "Teach it yours", { act.go(Place.Teach) }, hint = kept.own?.takeIf { !s.sample }?.let { "Told apart ${percent(it.told)} of the time" } ?: if (s.sample) "The made-up headset's own" else "Until then it can't tell", value = "6 min")

        Part("Where it shows")
        Switch(kept.bubble && floats, "Floating bubble", act::bubble, hint = if (kept.bubble && !floats) "Android doesn't allow it" else "Over other apps, while a headset records")
        if (follow != null) Line("Apps that follow it", { act.go(Place.Sharing) }, value = if (follow > 0) "$follow on" else "Off")

        if (on) {
            Part("Signal")
            s.usableChannelsFraction?.let { Line("Usable", null, value = percent(it)) }
            if (s.latestChannelsUv.isNotEmpty()) Channels(s.latestChannelsUv)
            s.clippedSamplesFraction?.let { Line("Clipped", null, value = "%.1f%%".format(it * 100)) }; s.flatlineChannelsFraction?.let { Line("Flat", null, value = percent(it)) }; Line("Lost on the way", null, value = "%.1f%%".format(s.errorRatePercent))
        }
    }
}

private fun percent(x: Double) = "${(x * 100).roundToInt()}%"

/** Where someone is between their own rest and their own concentrating. Empty while nothing can be said. */
@Composable
private fun Between(level: Int?) {
    val c = hyle(); val still = LocalStill.current; val at by animateFloatAsState((level ?: 0) / 100f, if (still) snap() else tween(900))
    Canvas(Modifier.fillMaxWidth().padding(top = 18.dp).height(34.dp).semantics { contentDescription = if (level != null) "$level of 100, from your rest to your concentrating" else "Nothing to say yet" }) {
        val y = size.height / 2; val edge = 9.dp.toPx(); val n = 25
        for (i in 0 until n) { val x = edge + (size.width - 2 * edge) * i / (n - 1); cell(Offset(x, y), (1.4f + 2.6f * i / (n - 1)).dp.toPx(), c.textMid.copy(alpha = if (level == null) .3f else .65f)) }
        if (level != null) lit(Offset(edge + (size.width - 2 * edge) * at, y), 6.dp.toPx(), c)
    }
    Row(Modifier.fillMaxWidth()) { Mid("Your rest", modifier = Modifier.weight(1f)); Mid("Your concentrating") }
}

/** Six minutes: resting and counting back in the head, in turn. */
@Composable
fun TeachPage(s: StreamState, n: NowHub.State, onStart: () -> Unit, onBack: () -> Unit) {
    val on = s.phase == StreamPhase.STREAMING; val step = n.teaching; val done = n.taught; val tick = LocalTick.current; val view = LocalView.current
    DisposableEffect(step != null) { view.keepScreenOn = step != null; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(step?.index) { step?.let { tick(it.index % 4); view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } }
    Page("Teach it yours", onBack, tip = HONEST, foot = { if (step == null && on) Do(if (done == null) "Start" else "Again", onStart) else if (step != null) Mid("Leaving stops it", Type.label) }) {
        if (s.sample) Mid("Made-up headset, sample data, twelve times as fast", Type.label)
        when {
            step != null -> {
                Head(if (step.asked == Asked.REST) "Rest" else "Count back from ${step.from ?: 300} by 7", Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
                Mid(if (step.asked == Asked.REST) "Look at something still" else "In your head, jaw loose", Type.label)
                T("${step.left}", Type.number, Modifier.padding(top = 18.dp)); Steps(step.index)
                if (Teaching.BLOCK_SECONDS - step.left > 12 && step.good < (Teaching.BLOCK_SECONDS - step.left) / 2 - 4) T("Little of this can be used. Is the headset snug?", Type.label, Modifier.padding(top = 12.dp))
            }
            done is NowHub.Result.Told -> { Head(if (done.enough) "Told apart ${percent(done.share)} of the time" else "Too alike to tell", Modifier.padding(top = 14.dp)); Mid(if (done.enough) "Half would be chance" else "${percent(done.share)}, and half is chance. Check the fit and try again.", Type.label) }
            done == NowHub.Result.TooLittle -> { Head("Too little signal", Modifier.padding(top = 14.dp)); Mid("Check the fit and try again", Type.label) }
            !on -> T("Start recording first.", Type.body, Modifier.padding(top = 14.dp))
            else -> { T("Six minutes: rest, and count back in your head, in turn.", Type.body, Modifier.padding(top = 14.dp)); T("Eyes open, jaw loose, sit still.", Type.body, Modifier.padding(top = 10.dp)) }
        }
    }
}

/** Eight stretches: rest is empty, counting is full, and the one under way is lit. */
@Composable
private fun Steps(now: Int) {
    val c = hyle()
    Canvas(Modifier.fillMaxWidth().padding(top = 20.dp).height(26.dp).semantics { contentDescription = "Part ${now + 1} of ${Teaching.ORDER.size}" }) {
        val w = size.width / Teaching.ORDER.size; val h = 14.dp.toPx(); val y = (size.height - h) / 2
        Teaching.ORDER.forEachIndexed { i, a -> stretch(i * w + w * .08f, (i + 1) * w - w * .08f, y, h, if (a == Asked.REST) Texture.DOTS else Texture.SOLID, if (i == now) (if (c.dark) Radium else c.textHigh) else c.textMid.copy(alpha = if (i < now) .8f else .35f)) }
    }
}

@Composable
private fun Channels(uv: List<Double>) {
    val c = hyle()
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = uv.joinToString(", ") { "%+.0f".format(it) } + " microvolts" }) {
        val w = size.width / uv.size; val mid = size.height / 2
        hair(Offset(0f, mid), Offset(size.width, mid), c.textMid.copy(alpha = .5f))
        uv.forEachIndexed { i, v -> val h = (mid - 4.dp.toPx()) * (abs(v) / 100).toFloat().coerceIn(.02f, 1f); stretch(i * w + w * .22f, (i + 1) * w - w * .22f, if (v >= 0) mid - h else mid, h, if (abs(v) >= 100) Texture.CROSS else Texture.SOLID, c.textHigh) }
    }
}

private fun word(p: StreamPhase) = when (p) {
    StreamPhase.IDLE, StreamPhase.STOPPED -> "Not recording"; StreamPhase.SCANNING -> "Looking for it"; StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM -> "Connecting"; StreamPhase.STREAMING -> "Recording"; StreamPhase.ERROR -> "Couldn't connect"
}
