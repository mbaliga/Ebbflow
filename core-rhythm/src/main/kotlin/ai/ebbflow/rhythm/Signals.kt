package ai.ebbflow.rhythm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The ontology: what kinds of signal a person's record can hold, and how each one behaves over time.
 *
 * A signal is identified by a stable dotted [key] (`steps`, `hr.resting`, `app.minutes`). Keys are the
 * node ids of the graph and the rows of a Baseline file, so they never change meaning once published.
 * Sources may add keys of their own (`bocal.practice.minutes`); a key the catalogue does not know is
 * still stored and shown, with [Category.OTHER].
 */
@Serializable
enum class Category {
    @SerialName("activity") ACTIVITY,
    @SerialName("heart") HEART,
    @SerialName("sleep") SLEEP,
    @SerialName("mind") MIND,
    @SerialName("device") DEVICE,
    @SerialName("practice") PRACTICE,
    @SerialName("context") CONTEXT,
    @SerialName("other") OTHER,
}

/** How the readings of one day become that day's value. */
@Serializable
enum class DailyRollup {
    /** Counters: steps, minutes, calories. A day's value is the sum of its readings. */
    @SerialName("sum") SUM,

    /** Levels: heart rate, signal quality. A day's value is the mean of its readings. */
    @SerialName("mean") MEAN,

    /** Once-a-day measures (resting heart rate, sleep length). The newest reading wins. */
    @SerialName("last") LAST,
}

@Serializable
data class SignalKind(
    val key: String,
    val label: String,
    val unit: String,
    val category: Category,
    val rollup: DailyRollup,
    /** True when a higher value is not better or worse, only different (most signals). */
    val neutral: Boolean = true,
) {
    init {
        require(KEY_PATTERN.matches(key)) { "Signal key '$key' must be lower-case dotted words" }
        require(label.isNotBlank() && unit.isNotBlank())
    }

    companion object {
        val KEY_PATTERN = Regex("^[a-z0-9]+([._:-][a-z0-9]+)*$")
    }
}

/** The signals Ebbflow knows out of the box. Health Connect and Usage Access map onto these keys. */
object Signals {
    val STEPS = SignalKind("steps", "Steps", "count", Category.ACTIVITY, DailyRollup.SUM)
    val DISTANCE = SignalKind("distance", "Distance", "m", Category.ACTIVITY, DailyRollup.SUM)
    val ACTIVE_ENERGY = SignalKind("energy.active", "Active energy", "kcal", Category.ACTIVITY, DailyRollup.SUM)
    val EXERCISE_MINUTES = SignalKind("exercise.minutes", "Exercise", "min", Category.ACTIVITY, DailyRollup.SUM)
    val HEART_RATE = SignalKind("hr", "Heart rate", "bpm", Category.HEART, DailyRollup.MEAN)
    val RESTING_HEART_RATE = SignalKind("hr.resting", "Resting heart rate", "bpm", Category.HEART, DailyRollup.LAST)
    val HRV = SignalKind("hrv.rmssd", "Heart rate variability", "ms", Category.HEART, DailyRollup.MEAN)
    val SLEEP_MINUTES = SignalKind("sleep.minutes", "Sleep", "min", Category.SLEEP, DailyRollup.SUM)
    val SLEEP_MIDPOINT = SignalKind("sleep.midpoint", "Sleep midpoint", "min_after_midnight", Category.SLEEP, DailyRollup.LAST)
    val SCREEN_MINUTES = SignalKind("screen.minutes", "Phone use", "min", Category.DEVICE, DailyRollup.SUM)
    val APP_SESSIONS = SignalKind("app.sessions", "App switches", "count", Category.DEVICE, DailyRollup.SUM)
    val EEG_MINUTES = SignalKind("eeg.minutes", "EEG recorded", "min", Category.MIND, DailyRollup.SUM)
    val EEG_USABLE = SignalKind("eeg.usable", "EEG usable channels", "fraction", Category.MIND, DailyRollup.MEAN)

    val builtIn: List<SignalKind> = listOf(
        STEPS, DISTANCE, ACTIVE_ENERGY, EXERCISE_MINUTES,
        HEART_RATE, RESTING_HEART_RATE, HRV,
        SLEEP_MINUTES, SLEEP_MIDPOINT,
        SCREEN_MINUTES, APP_SESSIONS,
        EEG_MINUTES, EEG_USABLE,
    )

    private val byKey = builtIn.associateBy { it.key }

    /**
     * Resolves a key to its kind. Unknown keys get a neutral, summed kind in [Category.OTHER]; per-app
     * usage keys (`app.minutes:<package>`) are summed minutes in [Category.DEVICE].
     */
    fun kindOf(key: String, unit: String = "value"): SignalKind = byKey[key] ?: when {
        key.startsWith(APP_MINUTES_PREFIX) ->
            SignalKind(key, key.removePrefix(APP_MINUTES_PREFIX), "min", Category.DEVICE, DailyRollup.SUM)
        else -> SignalKind(key, key, unit, Category.OTHER, DailyRollup.SUM)
    }

    const val APP_MINUTES_PREFIX = "app.minutes:"
}
