package ai.ebbflow.baseline.app.now

import ai.ebbflow.eeg.NowReading
import ai.ebbflow.eeg.NowState
import ai.ebbflow.eeg.NowWhy

/** The few words for a reading, the same on the page, in the bubble and in the notification. */
object NowWords {
    fun of(r: NowReading): String = when (r.state) {
        NowState.CONCENTRATING -> "Concentrating"; NowState.BETWEEN -> "In between"; NowState.RESTING -> "Resting"
        null -> when (r.why) { NowWhy.SETTLING -> "Rest a moment"; NowWhy.SIGNAL -> "Can't tell"; else -> "Recording" }
    }

    fun more(r: NowReading): String? = when (r.why) { NowWhy.SETTLING -> "${r.settle} s, eyes open"; NowWhy.SIGNAL -> "Loose, moving or a tight jaw"; else -> null }
}
