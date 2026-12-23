package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.baseline.app.model.StreamState
import ai.ebbflow.baseline.app.ui.kit.Do
import ai.ebbflow.baseline.app.ui.kit.Head
import ai.ebbflow.baseline.app.ui.kit.Line
import ai.ebbflow.baseline.app.ui.kit.Mid
import ai.ebbflow.baseline.app.ui.kit.Page
import ai.ebbflow.baseline.app.ui.kit.Part
import ai.ebbflow.baseline.app.ui.kit.T
import ai.ebbflow.baseline.app.ui.kit.Texture
import ai.ebbflow.baseline.app.ui.kit.Type
import ai.ebbflow.baseline.app.ui.kit.hair
import ai.ebbflow.baseline.app.ui.kit.hyle
import ai.ebbflow.baseline.app.ui.kit.stretch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The EEG headset: how well it is being picked up, and nothing about the mind. */
@Composable
fun RecorderPage(s: StreamState, onStart: () -> Unit, onStop: () -> Unit, onBack: () -> Unit) {
    val on = s.phase == StreamPhase.STREAMING; val busy = s.phase in setOf(StreamPhase.SCANNING, StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM)
    Page("EEG headset", onBack, tip = "MW75 Neuro. Ebbflow keeps how good the signal was, minute by minute. It doesn't read your mind.", foot = { if (on || busy) Do("Stop", onStop) else Do("Record", onStart) }) {
        val share = s.usableChannelsFraction?.takeIf { on }
        Head(if (share != null) "${(share * 100).roundToInt()}%" else word(s.phase), Modifier.padding(top = 14.dp), if (share != null) Type.number else Type.headline)
        Mid(listOfNotNull("good signal".takeIf { share != null }, s.deviceName, s.batteryPercent?.let { "battery $it%" }).joinToString(", "), Type.label)
        s.message?.takeIf { s.phase == StreamPhase.ERROR }?.let { T(it, Type.label, Modifier.padding(top = 10.dp)) }
        if (on && s.latestChannelsUv.isNotEmpty()) { Part("Channels", tip = "Each channel's last reading, up to 100 microvolts either way."); Channels(s.latestChannelsUv) }
        if (on) { s.clippedSamplesFraction?.let { Line("Clipped", null, value = "%.1f%%".format(it * 100)) }; s.flatlineChannelsFraction?.let { Line("Flat", null, value = "${(it * 100).roundToInt()}%") }; Line("Lost on the way", null, value = "%.1f%%".format(s.errorRatePercent)) }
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
