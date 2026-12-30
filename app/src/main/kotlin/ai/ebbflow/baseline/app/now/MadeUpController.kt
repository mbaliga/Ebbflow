package ai.ebbflow.baseline.app.now

import ai.ebbflow.baseline.app.bluetooth.Headset
import ai.ebbflow.baseline.app.model.StreamHub
import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.baseline.app.model.StreamState
import ai.ebbflow.eeg.Asked
import ai.ebbflow.eeg.MadeUpHeadset
import ai.ebbflow.eeg.NowWhy
import ai.ebbflow.eeg.SignalQualityEstimator
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Plays [MadeUpHeadset] through the same reading as a real one. Marked as a sample everywhere, and nothing of it is kept. */
class MadeUpController(private val context: Context) : Headset {
    @Volatile private var running = false

    override suspend fun start() = withContext(Dispatchers.Default) {
        running = true
        StreamHub.set(StreamState(StreamPhase.CONNECTING_RFCOMM, deviceName = "Made-up headset", sample = true))
        val session = NowSession(context.applicationContext, true, MadeUpHeadset.taught()); val headset = MadeUpHeadset(); val quality = SignalQualityEstimator()
        try {
            var made = 0L; var alone = 0L; var last = SystemClock.elapsedRealtime()
            while (running) {
                val t = SystemClock.elapsedRealtime(); val asked = session.asked
                // Nobody sits through six minutes of a headset that isn't there.
                val due = ((t - last).coerceAtMost(500) * 500 / 1000 * if (asked != null) 12 else 1).toInt(); if (due > 0) last = t
                repeat(due) {
                    val doing = when (session.asked) { Asked.REST -> MadeUpHeadset.Doing.REST; Asked.CONCENTRATE -> MadeUpHeadset.Doing.CONCENTRATE; null -> if (NowHub.state.value.reading.why == NowWhy.SETTLING) MadeUpHeadset.Doing.REST else MadeUpHeadset.doing(alone++ / 500) }
                    val p = headset.next(doing); made++; session.add(p)
                    quality.add(p)?.let { q -> StreamHub.update { it.copy(phase = StreamPhase.STREAMING, usableChannelsFraction = q.usableChannelsFraction, clippedSamplesFraction = q.clippedSamplesFraction, flatlineChannelsFraction = q.flatlineChannelsFraction, qualityLabel = q.label.name, validPackets = made, latestChannelsUv = p.channels) } }
                }
                delay(100)
            }
        } finally { session.close(); StreamHub.set(StreamState(StreamPhase.STOPPED)) }
    }

    override fun stop() { running = false }
}
