package ai.ebbflow.baseline.app.ingest

import ai.ebbflow.baseline.app.data.SignalQualitySampleDao
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.PrivacyClass
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Signals
import java.time.ZoneId

/**
 * Turns MW75 capture into rhythm observations: per recorded minute, `eeg.minutes` (1) and `eeg.usable`
 * (mean share of usable channels). Acquisition quality only; nothing about the mind is inferred here.
 */
class EegSource(private val dao: SignalQualitySampleDao) {
    /** Complete minutes from [sinceMs] up to [untilMs], so a minute is never written half-full. */
    suspend fun read(sinceMs: Long, untilMs: Long): List<Observation> {
        val zone = ZoneId.systemDefault().id
        return dao.since(sinceMs)
            .filter { it.timestampMs < untilMs }
            .groupBy { it.timestampMs / MINUTE_MS }
            .flatMap { (minute, samples) ->
                val at = minute * MINUTE_MS
                listOf(
                    Observation.of(Signals.EEG_MINUTES.key, at, 1.0, "min", Resolution.SAMPLE, SRC, zone,
                        untilMs = at + MINUTE_MS, device = DEVICE, privacy = PrivacyClass.MEDICAL, algo = "eeg-minute/1"),
                    Observation.of(Signals.EEG_USABLE.key, at, samples.map { it.usableChannelsFraction }.average(),
                        "fraction", Resolution.SAMPLE, SRC, zone, untilMs = at + MINUTE_MS, device = DEVICE,
                        privacy = PrivacyClass.MEDICAL, algo = "eeg-minute/1"),
                )
            }
    }

    companion object {
        const val SRC = "ebbflow"
        const val DEVICE = "mw75-neuro"
        const val MINUTE_MS = 60_000L
    }
}
