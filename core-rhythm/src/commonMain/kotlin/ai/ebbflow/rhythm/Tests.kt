package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A test a person runs on themselves: one change, one result, on days picked at random.
 *
 * Days come in pairs next to each other, one with the change and one without, in an order drawn before the
 * start. The result, the length and the maths are fixed then too, and nothing is worked out until the last
 * day, because looking early and stopping at a good moment finds effects that are not there.
 */
@Serializable
data class SelfTest(
    val id: String,
    /** What is done on the days it is on: `No coffee after 15:00`. */
    val change: String,
    /** The signal behind the change, when there is one: joins the test to a link in the graph. */
    val from: String? = null,
    /** The signal that is watched. */
    val result: String,
    /** 0: the same day. 1: the next day, as for the night after. */
    val lag: Int = 1,
    /** The first day. */
    val start: String,
    /** A letter a day: `1` with the change, `0` without. Drawn once, and kept. */
    val plan: String,
    /** Whether the person did the change that day, by day number, also on days planned without it. Missing: they did not say. */
    val did: Map<Int, Boolean> = emptyMap(),
    /** Minutes after midnight for the day's reminder. */
    val remind: Int? = null,
    /** The day it was given up. A test that stops early has no result. */
    val stopped: String? = null,
    val algo: String = SelfTests.ALGO,
) {
    val first: LocalDate get() = LocalDate.parse(start)
    val days: Int get() = plan.length
    /** The last day whose result is needed. */
    val last: LocalDate get() = first.plusDays(days - 1 + lag)
    fun on(day: LocalDate): Boolean? = number(day)?.let { plan[it] == '1' }
    /** The day's place in the test, from 0. */
    fun number(day: LocalDate): Int? = (day.toEpochDay() - first.toEpochDay()).toInt().takeIf { it in plan.indices }
}

@Serializable
enum class Verdict { @SerialName("running") RUNNING, @SerialName("likely") LIKELY, @SerialName("no_clear") NO_CLEAR, /** Too few pairs had a result. */ @SerialName("too_few") TOO_FEW, @SerialName("stopped") STOPPED }

@Serializable
data class TestResult(
    val test: SelfTest, val verdict: Verdict,
    /** The average change on days with it, and the likely range. Null until the test has ended. */
    val effect: Double? = null, val low: Double? = null, val high: Double? = null, val p: Double? = null,
    val pairs: Int = 0,
    /** Days the person kept to the plan, of those they answered for. */
    val kept: Int = 0, val answered: Int = 0,
    /** Every day of the test that has a result: its number, and the value. */
    val seen: Map<Int, Double> = emptyMap(),
    /** For most of the pairs the person never said what they did: there is nothing to judge. */
    val silent: Boolean = false,
)

object SelfTests {
    const val ALGO = "ebbflow-selftest/1"
    const val DAYS = 42
    val LENGTHS = listOf(28, 42, 56)
    internal const val MIN_PAIRS = 8
    private const val FLIPS = 4000

    /** Pairs of neighbouring days, one with and one without, each pair in a random order. */
    fun plan(days: Int, random: Random = Random.Default): String = buildString { repeat(days / 2) { append(if (random.nextBoolean()) "10" else "01") } }

    /**
     * The smallest average change a test of [days] days would find eight times in ten, from how much the
     * result has moved from one day to the next lately. Null with too little to go by.
     */
    fun couldNotice(table: DayTable, result: String, days: Int, until: LocalDate): Double? {
        val v = table.comparable(result, until).subMap(until.minusDays(89), until.plusDays(1))
        val steps = v.entries.mapNotNull { (d, x) -> v[d.plusDays(1)]?.let { it - x } }
        if (steps.size < 14) return null
        return 2.8 * Stats.robustSpread(steps, 1e-6) / sqrt(days / 2.0)
    }

    /** Fewer usable days than this and the test cannot say anything. */
    fun result(test: SelfTest, table: DayTable, today: LocalDate): TestResult {
        val kept = test.did.count { (i, did) -> did == (test.plan.getOrNull(i) == '1') }; val answered = test.did.size
        if (test.stopped != null) return TestResult(test, Verdict.STOPPED, kept = kept, answered = answered)
        if (today <= test.last) return TestResult(test, Verdict.RUNNING, kept = kept, answered = answered)
        val days = table.comparable(test.result, test.last)
        val seen = test.plan.indices.mapNotNull { i -> days[test.first.plusDays(i + test.lag)]?.let { i to it } }.toMap()
        // Every pair counts as it was drawn, also where the person did not keep to it: leaving those out would undo the draw.
        val differences = (0 until test.days / 2).mapNotNull { p ->
            val a = seen[2 * p] ?: return@mapNotNull null; val b = seen[2 * p + 1] ?: return@mapNotNull null
            if (test.plan[2 * p] == '1') a - b else b - a
        }
        if (differences.size < MIN_PAIRS) return TestResult(test, Verdict.TOO_FEW, pairs = differences.size, kept = kept, answered = answered, seen = seen)
        // For most pairs nobody said what was done. The draw alone changes nothing, so there is no test to read.
        val told = (0 until test.days / 2).count { p -> 2 * p in seen && 2 * p + 1 in seen && (2 * p in test.did || 2 * p + 1 in test.did) }
        if (told * 2 < differences.size) return TestResult(test, Verdict.TOO_FEW, pairs = differences.size, kept = kept, answered = answered, seen = seen, silent = true)
        // Most pairs were lived otherwise than drawn, and the person said so: then this was no test of the change.
        val broken = (0 until test.days / 2).count { p -> 2 * p in seen && 2 * p + 1 in seen && listOf(2 * p, 2 * p + 1).any { i -> test.did[i]?.let { it != (test.plan[i] == '1') } == true } }
        if (broken * 2 > differences.size) return TestResult(test, Verdict.TOO_FEW, pairs = differences.size, kept = kept, answered = answered, seen = seen)
        val flips = flips(differences.size, test.id)
        val p = chance(differences, 0.0, flips); val mean = differences.average()
        return TestResult(test, if (p < 0.05) Verdict.LIKELY else Verdict.NO_CLEAR, mean, edge(differences, mean, -1, flips), edge(differences, mean, 1, flips), p, differences.size, kept, answered, seen)
    }

    private fun flips(n: Int, id: String): Array<BooleanArray> { val r = Random(id.fold(7) { h, c -> h * 31 + c.code }); return Array(FLIPS) { BooleanArray(n) { r.nextBoolean() } } }

    /** How often a draw of the same days in another order gives a change at least this big, if the true change were [shift]. */
    private fun chance(d: List<Double>, shift: Double, flips: Array<BooleanArray>): Double {
        val v = DoubleArray(d.size) { d[it] - shift }; val seen = abs(v.sum()) - 1e-9
        var n = 1
        for (f in flips) { var s = 0.0; for (i in v.indices) s += if (f[i]) v[i] else -v[i]; if (abs(s) >= seen) n++ }
        return n.toDouble() / (flips.size + 1)
    }

    /** The furthest change on one side that the days do not rule out. */
    private fun edge(d: List<Double>, mean: Double, side: Int, flips: Array<BooleanArray>): Double {
        var inside = 0.0; var outside = (d.maxOf { abs(it - mean) } + 1e-6) * 2
        repeat(24) { val m = (inside + outside) / 2; if (chance(d, mean + side * m, flips) >= 0.05) inside = m else outside = m }
        return mean + side * inside
    }

    /** One thing that can be tried, and the results it may touch. */
    @Serializable
    data class Idea(val change: String, val from: String?, val results: List<String>)

    /** A night is filed under the day it ends on, so what a day does to it stands one day later. The same day's own readings stand on it. */
    fun lag(result: String): Int = if (NIGHT.any(result::startsWith)) 1 else 0
    private val NIGHT = listOf("sleep.", "hr.resting", "hrv.", "breath.rate", "spo2", "skin.temp", "phone.rest", "phone.first")

    /** Safe things to try, those the person has data on first. Nothing about a signal that is off. */
    fun ideas(a: Analysis): List<Idea> {
        val night = listOf("sleep.minutes", "sleep.midpoint", "sleep.deep.minutes", "hr.resting", "hrv.rmssd", "hrv.sdnn")
        val day = listOf("mood", "energy.felt", "stress.felt", "phone.screen.minutes", "screen.minutes", "steps")
        return listOf(
            Idea("No phone after ${Say.clock(22 * 60)}", "screen.late.minutes", night),
            Idea("No caffeine after ${Say.clock(14 * 60)}", "caffeine.mg", night),
            Idea("No alcohol", "alcohol.drinks", night),
            Idea("Evening walk", "steps", night),
            Idea("Morning workout", "exercise.minutes", day + night),
            Idea("Read before bed", "reading.minutes", night),
            Idea("Ten quiet minutes", "mindful.minutes", day + night),
            Idea("Practise in the morning", "bocal.practice.minutes", day),
            Idea("Phone in another room", "phone.unlocks", day),
        ).map { it.copy(results = it.results.filter { r -> r in a.days.keys && a.days.days(r).size >= 14 }) }.filter { it.results.isNotEmpty() && (it.from == null || !a.mine.off(it.from)) }
            .sortedByDescending { i -> i.from != null && i.from in a.days.keys }
    }

    /** Said about a tablet, these make it a medicine and not a screen. */
    private val TAKEN = Regex(" (tablets|(take|taking|skip|skipping|stop|miss|half|halve|double|extra|another|one|two|my) (a |the |my |morning |evening |daily |water |heart |pain |sleeping )*tablet)")
    private val REFUSED = Regex(" (medic|meds? |tablets |vitamin|birth control|contracept|hormone|statin|antibiotic|antihistamin|antipsychot|beta.?blocker|laxative|ozempic|semaglutide|wegovy|mounjaro|therapist|psychiatrist|painkiller|aspirin|paracetamol|acetaminophen|ibuprofen|naproxen|metformin|thyrox|levothyrox|sertraline|fluoxetine|citalopram|escitalopram|lexapro|zoloft|prozac|xanax|adderall|ritalin|lithium|warfarin|steroid|creatine|nicotine patch|[a-z]{3,}(pril|sartan|statin|prazole|azepam|oxetine|cillin|mycin|zepam|triptan|gliptin|glutide) |pills? |doses? |drugs? |insulin|inhaler|antidepress|treatment|therapy|prescri|supplement|melatonin|" +
        "(no|skip|skipping|without|miss) (a |my |the )?(breakfast|lunch|dinner|supper|meal)|one meal|only water|water only|eat nothing|eating nothing|nothing to eat|no food|not eat|no eating|eat less|starv|calorie|kcal|fasted|juice only|only juice|juice cleanse|purg|no water|" +
        "no sleep|less sleep|sleep less|stay awake|stay up|all-nighter|all nighter|[0-9]+ ?(h|hours|hrs) (of )?sleep|sleep (only )?(for )?[0-9]+ ?(h |hours|hrs)|[0-9]+ ?(h|hours|hrs) in bed|cold turkey|ill |sick |smoke|start smoking|drink alcohol|get drunk)")
    private val QUIT = Regex(" (no|quit|stop|less|fewer|without) (smok|cigar)| smoke less | smoke nothing ")
    /** Going without food, and not going at a good pace. By words, because not every platform's patterns can look behind. */
    private fun fasting(t: String): Boolean { val w = t.trim().split(' '); return w.indices.any { i -> w[i] in FAST && w.getOrNull(i - 1) !in PACE_BEFORE && PACE_AFTER.none { w.getOrNull(i + 1).orEmpty().startsWith(it) } } }
    private val FAST = setOf("fast", "fasts", "fasting")
    private val PACE_BEFORE = setOf("walk", "walking", "run", "running", "cycle", "bike", "ride", "swim", "row", "go", "very", "too", "type", "work")
    private val PACE_AFTER = listOf("walk", "run", "jog", "cycl", "ride", "pace", "swim", "row", "music", "interval", "typing")

    /** Medicine, treatment, illness, going without food, water or sleep: never offered, and not taken when typed. */
    fun refuses(change: String): Boolean {
        val t = " " + change.lowercase().map { if (it.isLetterOrDigit() || it == '\'' || it == '-') it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ").replace("fast food", "takeaway").replace("fast-food", "takeaway") + " "
        if (QUIT.containsMatchIn(t) && !TAKEN.containsMatchIn(t) && !REFUSED.containsMatchIn(t.replace("smok", "").replace("cold turkey", ""))) return false
        return TAKEN.containsMatchIn(t) || REFUSED.containsMatchIn(t) || fasting(t)
    }
}

/** The screen of a test. */
@Serializable
data class TestView(
    val id: String, val title: String, val result: String, val verdict: Verdict,
    /** One cell a day: with the change, without, and what the person said. */
    val plan: String, val did: Map<Int, Boolean>, val dayNumber: Int, val days: Int,
    /** `Today: with` or `Today: without`, while it runs. */
    val today: Boolean?,
    val word: String, val effect: String?, val range: String?,
    /** While it runs: when the result can be read. */
    val ready: String?,
    val with: List<Dot>, val without: List<Dot>, val strip: Strip?, val kept: String?, val aloud: String,
) {
    companion object {
        fun of(r: TestResult, a: Analysis): TestView {
            val t = r.test; val unit = Signals.kindOf(t.result, a.days.unit(t.result)).unit
            fun size(v: Double) = Say.size(t.result, v, unit)
            val dots = r.seen.map { (i, v) -> t.first.plusDays(i + t.lag) to v }
            val n = (a.today.toEpochDay() - t.first.toEpochDay()).toInt()
            val word = when (r.verdict) {
                Verdict.RUNNING -> if (n < 0) "Starts ${Say.day(t.first, a.today)}" else "Day ${minOf(n + 1, t.days)} of ${t.days}"
                Verdict.LIKELY -> "Likely cause"; Verdict.NO_CLEAR -> "No clear effect"; Verdict.TOO_FEW -> if (r.silent) "Too few answers" else if (r.pairs >= SelfTests.MIN_PAIRS) "Not kept often enough" else if (t.result !in a.days.keys) "Its readings are hidden" else "Too few readings"; Verdict.STOPPED -> "Stopped"
            }
            val effect = r.effect?.let(::size); val range = if (r.low != null && r.high != null) "${size(r.low)} to ${size(r.high)}" else null
            return TestView(t.id, t.change, a.labelOf(t.result), r.verdict, t.plan, t.did, n, t.days, if (r.verdict == Verdict.RUNNING) t.on(a.today) else null, word, effect, range, if (r.verdict == Verdict.RUNNING) Say.day(t.last.plusDays(1), a.today) else null,
                r.seen.filterKeys { t.plan[it] == '1' }.map { (i, v) -> Dot(t.first.plusDays(i + t.lag).toEpochDay(), v) }, r.seen.filterKeys { t.plan[it] == '0' }.map { (i, v) -> Dot(t.first.plusDays(i + t.lag).toEpochDay(), v) },
                if (dots.isEmpty()) null else Strip.of(dots, null, false), if (r.silent) "You said what you did on ${r.answered} of ${t.days} days" else if (r.answered == 0) null else "Kept ${r.kept} of ${r.answered}",
                listOfNotNull(t.change, a.labelOf(t.result), word, effect?.let { "$it, likely $range" }).joinToString(", "))
        }
    }
}
