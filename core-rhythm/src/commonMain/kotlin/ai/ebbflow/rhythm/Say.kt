package ai.ebbflow.rhythm

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Every shared word, so three apps say the same thing the same short way.
 *
 * Labels, not sentences. A drawing says what it shows; a word is added only where the drawing cannot.
 * See `ux-rules.md`. The engine itself returns codes and numbers, and only this file turns them to text.
 */
object Say {
    /** The phone's own clock style. The app sets it once at the start. */
    @kotlin.concurrent.Volatile var h24: Boolean = true

    // Numbers.

    /** `6 h 12`, `8,214`, `54 bpm`, `23:40`. */
    fun value(key: String, v: Double, unit: String = Signals.kindOf(key).unit): String = when (unit) {
        "min" -> minutes(v)
        CLOCK -> clock(v.roundToInt())
        "count", "value", "drinks" -> number(v)
        "m" -> if (abs(v) >= 1000) "${oneDecimal(v / 1000)} km" else "${number(v)} m"
        "ml" -> if (abs(v) >= 1000) "${oneDecimal(v / 1000)} L" else "${number(v)} ml"
        "fraction" -> "${(v * 100).roundToInt()}%"
        "%" -> "${v.roundToInt()}%"
        "of 5", "of 4" -> (if (v == round(v)) Habits.scale(key).getOrNull(v.toInt() - Habits.lowest(key)) else null) ?: oneDecimal(v)
        "°C from usual" -> (if (v > 0.05) "+" else "") + oneDecimal(v) + "°"
        "kg" -> "${oneDecimal(v)} kg"
        ChangeDetector.DAYS_A_WEEK -> "${oneDecimal(v)} days a week"
        else -> "${number(v)} $unit"
    }

    /** A difference, with its sign: `+1,200`, `−18 min`. */
    fun size(key: String, v: Double, unit: String = Signals.kindOf(key).unit): String {
        val much = if (unit == CLOCK) minutes(abs(v)) else if (unit.startsWith("of ")) oneDecimal(abs(v)) else value(key, abs(v), unit).removePrefix("+")
        // Nothing has no direction.
        return (if (much.none { it in '1'..'9' }) "" else if (v < 0) "−" else "+") + much
    }

    fun minutes(v: Double): String {
        val m = v.roundToInt(); val a = abs(m)
        return (if (m < 0) "−" else "") + if (a < 60) "$a min" else "${a / 60} h" + if (a % 60 == 0) "" else " ${two(a % 60)}"
    }

    fun clock(minutesAfterMidnight: Int): String {
        val m = minutesAfterMidnight.mod(24 * 60); val h = m / 60
        return if (h24) "${two(h)}:${two(m % 60)}" else "${(h + 11) % 12 + 1}${if (m % 60 == 0) "" else ":" + two(m % 60)} ${if (h < 12) "am" else "pm"}"
    }

    fun number(v: Double): String {
        if (abs(v) < 10 && abs(v - v.roundToLong()) > 0.04) return oneDecimal(v)
        val digits = abs(v.roundToLong()).toString()
        return (if (v <= -0.5) "−" else "") + digits.reversed().chunked(3).joinToString(",").reversed()
    }

    fun oneDecimal(v: Double): String {
        val t = (abs(v) * 10).roundToLong()
        return (if (v < 0 && t > 0) "−" else "") + "${t / 10}" + if (t % 10 == 0L) "" else ".${t % 10}"
    }

    /** For a screen reader: no abbreviations. */
    fun aloud(key: String, v: Double, unit: String = Signals.kindOf(key).unit): String = if (unit != "min") value(key, v, unit) else {
        val m = abs(v.roundToInt()); val h = m / 60
        listOfNotNull(if (h > 0) count(h, "hour") else null, if (m % 60 > 0 || h == 0) count(m % 60, "minute") else null).joinToString(" ")
    }

    fun count(n: Int, one: String, many: String = one + "s"): String = "${number(n.toDouble())} ${if (n == 1) one else many}"

    // Days.

    /** `Tue 23 Dec`. */
    fun day(d: LocalDate, now: LocalDate): String = "${DayNames.short(d)} ${DayNames.date(d, now)}"
    /** `Today`, `Yesterday`, or the date. */
    fun near(d: LocalDate, now: LocalDate): String = when (d) { now -> "Today"; now.minusDays(1) -> "Yesterday"; else -> day(d, now) }
    /** `7 Dec` or `7 to 12 Dec`. */
    fun days(from: LocalDate, until: LocalDate, now: LocalDate): String = when {
        from == until -> DayNames.date(from, now)
        from.monthNumber == until.monthNumber && from.year == until.year -> "${from.dayOfMonth} to ${DayNames.date(until, now)}"
        else -> "${DayNames.date(from, now)} to ${DayNames.date(until, now)}"
    }
    /** `Every day`, `Weekdays`, `Weekends`, `Mondays`, `Mon Wed Fri`. */
    fun weekdays(iso: Collection<Int>): String { val s = iso.toSet(); return when {
        s.size == 7 -> "Every day"
        s == setOf(1, 2, 3, 4, 5) -> "Weekdays"
        s == setOf(6, 7) -> "Weekends"
        s.size == 1 -> DayNames.fullOf(s.first()) + "s"
        else -> s.sorted().joinToString(" ") { DayNames.week()[it - 1] }
    } }

    // Where a day stands.

    /** Null for a usual day: nothing is said about the usual. */
    fun tag(place: Place, n: Int, timing: Boolean, body: Boolean = false): String? = when (place) {
        Place.LOW, Place.HIGH -> if (body) (if (place == Place.HIGH) "Above usual" else "Below usual") else edge(place, timing)
        Place.LOWEST -> "${if (timing) "Earliest" else "Lowest"} of ${n + 1}"
        Place.HIGHEST -> "${if (timing) "Latest" else "Highest"} of ${n + 1}"
        Place.USUAL, Place.UNKNOWN -> null
    }

    private fun edge(place: Place, timing: Boolean) = if (place == Place.HIGH) (if (timing) "Late" else "High") else if (timing) "Early" else "Low"

    /** What a doctor also measures or asks about. It is only ever told against the person's own usual: `Low blood oxygen` would be a finding. */
    fun isVital(key: String): Boolean = key in VITAL || key.startsWith("hr")
    private val VITAL = setOf("breath.rate", "spo2", "skin.temp", "weight.kg", "mood", "stress.felt", "cycle.flow")

    /** Two or three words for a headline: `Short sleep`, `Few steps`. */
    fun unusual(key: String, label: String, high: Boolean): String = when (key) {
        "sleep.minutes" -> if (high) "Long sleep" else "Short sleep"
        "sleep.midpoint" -> if (high) "Late night" else "Early night"
        "steps" -> if (high) "Many steps" else "Few steps"
        "exercise.minutes" -> if (high) "Big workout" else "Light workout"
        "sleep.awake.minutes" -> if (high) "Restless night" else "Calm night"
        "phone.first" -> if (high) "Late first look" else "Early first look"
        "phone.last" -> if (high) "Phone late" else "Phone away early"
        "phone.unlocks" -> if (high) "Many unlocks" else "Few unlocks"
        else -> if (isVital(key)) "$label ${if (high) "above" else "below"} usual" else (if (high) "High " else "Low ") + inline(label)
    }

    /** A label inside a line: `Resting heart rate` as `resting heart rate`, but `HRV` stays. */
    fun inline(label: String): String = if ((label.length > 1 && label[1].isUpperCase()) || DayOfWeek.entries.any { label.startsWith(it.name, ignoreCase = true) }) label else if (label.startsWith("Do Not")) label else label.replaceFirstChar(Char::lowercase)

    // Devices and rules.

    fun why(w: Why): String = when (w) {
        Why.YOUR_CHOICE -> "Your choice"
        Why.ACTIVITY -> "Workout"
        Why.MEASURE -> "Your order here"
        Why.KIND -> "Device order"
        Why.MAIN -> "Main device"
        Why.PROVISIONAL -> "Worn more"
        Why.ONLY_ONE -> "Only one"
    }
    fun rule(r: Rule): String = when (r) {
        Rule.TIME_SLICES -> "One device per stretch, never added up."
        Rule.ONE_SENSOR -> "One sensor at a time. The next steps in after half an hour of silence."
        Rule.WHOLE_NIGHT -> "One device per night. Another adds only what came after."
        Rule.WHOLE_WORKOUT -> "Overlapping recordings are one workout."
        Rule.WHOLE_DAY -> "One device per day."
    }
    fun kind(k: DeviceKind): String = when (k) {
        DeviceKind.CHEST_STRAP -> "Chest strap"; DeviceKind.WATCH -> "Watch"; DeviceKind.BAND -> "Band"; DeviceKind.RING -> "Ring"
        DeviceKind.HEAD -> "Headset"; DeviceKind.SCALE -> "Scale"; DeviceKind.PHONE -> "Phone"; DeviceKind.OTHER, DeviceKind.UNKNOWN -> "Other"
    }
    fun overlap(o: Overlap): String = when (o) { Overlap.LEAD -> "One leads"; Overlap.AVERAGE -> "Average"; Overlap.BOTH -> "Show both" }
    fun certainty(c: Certainty): String = when (c) {
        Certainty.AGREED -> "Devices agree"; Certainty.ONE_SOURCE -> "One device"; Certainty.ESTIMATED -> "Estimated"; Certainty.DISPUTED -> "Devices differ"
    }

    // How sure.

    fun step(s: Step): String = when (s) {
        Step.E0 -> "Recorded"; Step.E1 -> "Moves together"; Step.E2 -> "Holds up"; Step.E3 -> "Predicts"; Step.E4 -> "Study"; Step.E5 -> "Likely cause"
    }
    /** Behind the info mark of each step. */
    fun stepInfo(s: Step): String = when (s) {
        Step.E0 -> "Both are in your record."
        Step.E1 -> "They move together beyond weekday, slow drift and carry-over."
        Step.E2 -> "Still there after the day before and the kinds of day you marked."
        Step.E3 -> "Improves the forecast on days it never saw."
        Step.E4 -> "A planned before and after. Not in this version."
        Step.E5 -> "You tested it, on days picked at random."
    }
    fun reason(r: String, labelOf: (String) -> String): String = when (r) {
        "weekday" -> "Weekday"; "drift" -> "Slow drift"; "carry_over" -> "Carry-over"; "day_before" -> "Day before"
        else -> labelOf(r)
    }

    const val HEALTH_LIMIT = "Not a medical device."
    const val CLOCK = "min_after_midnight"
}

/** Where a day stands among days like it. */
@kotlinx.serialization.Serializable
enum class Place { LOWEST, LOW, USUAL, HIGH, HIGHEST, UNKNOWN }

/** The steps of certainty, the same names everywhere: Baseline's evidence grades. */
@kotlinx.serialization.Serializable
enum class Step { E0, E1, E2, E3, E4, E5 }
