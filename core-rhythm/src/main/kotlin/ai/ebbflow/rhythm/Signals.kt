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

/** What a day without a reading means, when the source was recording. */
@Serializable
enum class Absent {
    /** Nobody knows: the watch may have been on the charger. */
    @SerialName("unknown") UNKNOWN,

    /** It did not happen: no practice, no listening, no workout. For a habit these days matter most. */
    @SerialName("zero") ZERO,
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
    val absent: Absent = Absent.UNKNOWN,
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
    val EXERCISE_MINUTES = SignalKind("exercise.minutes", "Exercise", "min", Category.ACTIVITY, DailyRollup.SUM, absent = Absent.ZERO)
    val HEART_RATE = SignalKind("hr", "Heart rate", "bpm", Category.HEART, DailyRollup.MEAN)
    val RESTING_HEART_RATE = SignalKind("hr.resting", "Resting heart rate", "bpm", Category.HEART, DailyRollup.LAST)
    val HRV = SignalKind("hrv.rmssd", "Heart rate variability", "ms", Category.HEART, DailyRollup.MEAN)
    val SLEEP_MINUTES = SignalKind("sleep.minutes", "Sleep", "min", Category.SLEEP, DailyRollup.SUM)
    val SLEEP_MIDPOINT = SignalKind("sleep.midpoint", "Sleep midpoint", "min_after_midnight", Category.SLEEP, DailyRollup.LAST)
    val SLEEP_DEEP = SignalKind("sleep.deep.minutes", "Deep sleep", "min", Category.SLEEP, DailyRollup.SUM)
    val SLEEP_REM = SignalKind("sleep.rem.minutes", "REM sleep", "min", Category.SLEEP, DailyRollup.SUM)
    val SLEEP_AWAKE = SignalKind("sleep.awake.minutes", "Awake at night", "min", Category.SLEEP, DailyRollup.SUM)
    val SLEEP_NAPS = SignalKind("sleep.nap.minutes", "Naps", "min", Category.SLEEP, DailyRollup.SUM)
    val SCREEN_MINUTES = SignalKind("screen.minutes", "App use", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val APP_SESSIONS = SignalKind("app.sessions", "App switches", "count", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    /** What Ebbflow records from the phone itself ([PhoneStates]). */
    val PHONE_SCREEN = SignalKind("phone.screen.minutes", "Screen on", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val PHONE_UNLOCKS = SignalKind("phone.unlocks", "Unlocks", "count", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val PHONE_REST = SignalKind("phone.rest.minutes", "Longest rest from the phone", "min", Category.DEVICE, DailyRollup.LAST)
    val PHONE_DARK = SignalKind("phone.dark.minutes", "Dark theme", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val PHONE_DND = SignalKind("phone.dnd.minutes", "Do Not Disturb", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val PHONE_SILENT = SignalKind("phone.silent.minutes", "Silent", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val PHONE_VIBRATE = SignalKind("phone.vibrate.minutes", "Vibrate only", "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val EEG_MINUTES = SignalKind("eeg.minutes", "EEG recorded", "min", Category.MIND, DailyRollup.SUM)
    val EEG_USABLE = SignalKind("eeg.usable", "EEG usable channels", "fraction", Category.MIND, DailyRollup.MEAN)

    // The constellation: what A System of Cells apps share through rhythm-feed/1 (Shared-Libraries-asoc
    // docs/RHYTHM_FEED.md). Hourly totals only; never names, titles, searches or content.
    val LIFTOFF_HOME_RETURNS = SignalKind("liftoff.home.returns", "Home screen returns", "count", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val LIFTOFF_LAUNCHES = SignalKind("liftoff.launches", "Apps launched", "count", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val LIFTOFF_SEARCHES = SignalKind("liftoff.searches", "Searches", "count", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
    val RUNOUT_LISTENING = SignalKind("runout.listening.minutes", "Listening", "min", Category.CONTEXT, DailyRollup.SUM, absent = Absent.ZERO)
    val RUNOUT_SESSIONS = SignalKind("runout.sessions", "Listening sessions", "count", Category.CONTEXT, DailyRollup.SUM, absent = Absent.ZERO)
    val BOCAL_PRACTICE = SignalKind("bocal.practice.minutes", "Practice", "min", Category.PRACTICE, DailyRollup.SUM, absent = Absent.ZERO)
    val BOCAL_SESSIONS = SignalKind("bocal.sessions", "Practice sessions", "count", Category.PRACTICE, DailyRollup.SUM, absent = Absent.ZERO)

    val builtIn: List<SignalKind> = listOf(
        STEPS, DISTANCE, ACTIVE_ENERGY, EXERCISE_MINUTES,
        HEART_RATE, RESTING_HEART_RATE, HRV,
        SLEEP_MINUTES, SLEEP_MIDPOINT, SLEEP_DEEP, SLEEP_REM, SLEEP_AWAKE, SLEEP_NAPS,
        SCREEN_MINUTES, APP_SESSIONS, PHONE_SCREEN, PHONE_UNLOCKS, PHONE_REST, PHONE_DARK, PHONE_DND, PHONE_SILENT, PHONE_VIBRATE,
        EEG_MINUTES, EEG_USABLE,
        LIFTOFF_HOME_RETURNS, LIFTOFF_LAUNCHES, LIFTOFF_SEARCHES,
        RUNOUT_LISTENING, RUNOUT_SESSIONS,
        BOCAL_PRACTICE, BOCAL_SESSIONS,
    )

    private val byKey = builtIn.associateBy { it.key }

    /** Kinds that another app declared about itself (its rhythm feed's signals table). */
    private val declared = java.util.concurrent.ConcurrentHashMap<String, SignalKind>()

    /**
     * Records a kind another app declared. Built-in keys keep their built-in meaning, so a producer can
     * add signals but never change what `steps` or `sleep.minutes` mean.
     */
    fun declare(kind: SignalKind) {
        if (kind.key !in byKey && !kind.key.startsWith(APP_MINUTES_PREFIX)) declared[kind.key] = kind
    }

    fun isDeclared(key: String): Boolean = declared.containsKey(key)

    /**
     * Resolves a key to its kind. Unknown keys get a neutral, summed kind in [Category.OTHER]; per-app
     * usage keys (`app.minutes:<package>`) are summed minutes in [Category.DEVICE].
     */
    fun kindOf(key: String, unit: String = "value"): SignalKind = byKey[key] ?: declared[key] ?: when {
        key.startsWith(APP_MINUTES_PREFIX) ->
            SignalKind(key, key.removePrefix(APP_MINUTES_PREFIX), "min", Category.DEVICE, DailyRollup.SUM, absent = Absent.ZERO)
        else -> SignalKind(key, key, unit, Category.OTHER, DailyRollup.SUM)
    }

    const val APP_MINUTES_PREFIX = "app.minutes:"
}
