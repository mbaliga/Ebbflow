package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.baseline.app.model.StreamState
import ai.ebbflow.baseline.app.ui.theme.Radium
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleBanner
import com.asystemofcells.hyle.cells.HyleBannerTone
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleButtonTone
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleStatuses
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The EEG recorder, in Hyle. It shows how well the headset is recording (usable channels, clipping,
 * flat lines) and the raw channel levels, and nothing more: Ebbflow does not estimate focus, mood or any
 * other state of mind from EEG. Each recorded minute becomes `eeg.minutes` and `eeg.usable` in the rhythm.
 */
@Composable
fun StreamScreen(
    state: StreamState,
    persistedCount: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalHyleColors.current
    val streaming = state.phase == StreamPhase.STREAMING
    val busy = state.phase in setOf(StreamPhase.SCANNING, StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM)

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.padding(start = 8.dp, top = 8.dp)) {
            HyleButton(text = "Back to sources", onClick = onBack, tone = HyleButtonTone.TEXT)
        }
        HyleTitle("EEG recorder")
        Text(
            "MW75 Neuro. Ebbflow records how well the headset is picking up signal. It does not guess focus, mood or anything else about your mind.",
            style = MaterialTheme.typography.bodyMedium, color = c.textMid,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )

        HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.phase.label(), style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                    Text(
                        listOfNotNull(state.deviceName ?: "No headset connected", state.batteryPercent?.let { "battery $it%" }).joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = c.textMid,
                    )
                }
                PhaseDot(state.phase)
            }
            if (busy) {
                Spacer(Modifier.padding(4.dp))
                Body("Keep the headset on and close to the phone.", mid = true)
            }
            Spacer(Modifier.padding(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HyleButton(text = "Start recording", onClick = onStart, enabled = !streaming && !busy, modifier = Modifier.weight(1f))
                HyleButton(text = "Stop", onClick = onStop, enabled = streaming || busy, secondary = true, modifier = Modifier.weight(1f))
            }
        }

        state.message?.let {
            HyleBanner(
                tone = HyleBannerTone.ERROR, status = HyleStatuses.FAILED, body = it,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        SectionLabel("Signal quality")
        HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QualityRing(state.usableChannelsFraction, state.qualityLabel)
                Spacer(Modifier.padding(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Fact("Usable channels", state.usableChannelsFraction?.let { "${(it * 100).roundToInt()}%" })
                    Fact("Clipped samples", state.clippedSamplesFraction?.let { "%.1f%%".format(it * 100) })
                    Fact("Flat channels", state.flatlineChannelsFraction?.let { "${(it * 100).roundToInt()}%" })
                }
            }
            Spacer(Modifier.padding(4.dp))
            Text(
                "Recording quality only. A usable channel is one that is neither clipped nor flat.",
                style = MaterialTheme.typography.bodySmall, color = c.textMid,
            )
        }

        if (state.latestChannelsUv.isNotEmpty()) {
            SectionLabel("Channels now")
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                ChannelBars(state.latestChannelsUv)
                Text(
                    "Each bar is one channel's latest reading, up to ±100 µV.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                )
            }
        }

        if (streaming || state.validPackets > 0) {
            SectionLabel("This session")
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Fact("Packets received", "%,d".format(state.validPackets))
                Fact("Packets dropped", "%,d (%.2f%%)".format(state.invalidPackets, state.errorRatePercent))
                Fact("Quality samples kept", "%,d".format(state.samplesPersisted))
                Fact("Recent samples on this phone", "%,d".format(persistedCount))
            }
        }
        Spacer(Modifier.padding(bottom = 40.dp))
    }
}

@Composable
private fun Fact(label: String, value: String?) {
    val c = LocalHyleColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.textMid)
        Text(value ?: "none yet", style = MaterialTheme.typography.bodyMedium, color = if (value == null) c.textMid else c.textHigh)
    }
}

/** A filled dot while recording, a ring while connecting, nothing lit when idle. Shape, not hue, carries it. */
@Composable
private fun PhaseDot(phase: StreamPhase) {
    val c = LocalHyleColors.current
    Canvas(Modifier.size(18.dp)) {
        when (phase) {
            StreamPhase.STREAMING -> drawCircle(Radium, size.minDimension / 2)
            StreamPhase.SCANNING, StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM ->
                drawCircle(c.violet, size.minDimension / 2 - 2f, style = Stroke(3f))
            StreamPhase.ERROR -> {
                drawLine(c.error, Offset(3f, 3f), Offset(size.width - 3f, size.height - 3f), 3f)
                drawLine(c.error, Offset(size.width - 3f, 3f), Offset(3f, size.height - 3f), 3f)
            }
            else -> drawCircle(c.outline, size.minDimension / 2 - 2f, style = Stroke(2f))
        }
    }
}

/** Share of usable channels as an arc in radium: computed here, on this phone, from this headset. */
@Composable
private fun QualityRing(usable: Double?, label: String?) {
    val c = LocalHyleColors.current
    val share = (usable ?: 0.0).toFloat().coerceIn(0f, 1f)
    val word = label?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Waiting"
    Box(
        Modifier.size(112.dp).semantics {
            contentDescription = "Signal quality $word" + (usable?.let { ", ${(it * 100).roundToInt()} percent of channels usable" } ?: "")
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(c.outline, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (usable != null) {
                drawArc(Radium, 135f, 270f * share, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Text(word, style = MaterialTheme.typography.titleMedium, color = c.textHigh, textAlign = TextAlign.Center)
    }
}

/** One bar per channel around a centre line: up for positive microvolts, down for negative. */
@Composable
private fun ChannelBars(channels: List<Double>) {
    val c = LocalHyleColors.current
    Canvas(
        Modifier.fillMaxWidth().height(96.dp).semantics {
            contentDescription = "Latest level on ${channels.size} channels, " +
                channels.joinToString { "%+.0f".format(it) } + " microvolts"
        },
    ) {
        val n = channels.size
        val w = size.width / n
        val mid = size.height / 2
        drawLine(c.outline, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
        channels.forEachIndexed { i, uv ->
            val share = (abs(uv) / 100.0).toFloat().coerceIn(0f, 1f)
            val h = (mid - 4.dp.toPx()) * share
            val top = if (uv >= 0) mid - h else mid
            drawRoundRect(
                if (share >= 1f) c.error else c.violet,
                topLeft = Offset(i * w + w * 0.2f, top), size = Size(w * 0.6f, maxOf(h, 2f)),
                cornerRadius = CornerRadius(2f),
            )
        }
    }
}

private fun StreamPhase.label(): String = when (this) {
    StreamPhase.IDLE -> "Not recording"
    StreamPhase.SCANNING -> "Looking for the headset"
    StreamPhase.ACTIVATING -> "Turning on EEG"
    StreamPhase.CONNECTING_RFCOMM -> "Connecting"
    StreamPhase.STREAMING -> "Recording"
    StreamPhase.STOPPED -> "Stopped"
    StreamPhase.ERROR -> "Something went wrong"
}
