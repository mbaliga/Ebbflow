package ai.ebbflow.rhythm

import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The bars in the plan, on made-up people whose causes are known. */
class CausesTest {
    private val start = LocalDate(2026, 6, 1)
    private fun Random.gauss() = sqrt(-2 * ln(1 - nextDouble())) * kotlin.math.cos(2 * kotlin.math.PI * nextDouble())
    private fun carried(r: Random, n: Int, rho: Double = 0.4): DoubleArray { var c = r.gauss(); return DoubleArray(n) { c = rho * c + sqrt(1 - rho * rho) * r.gauss(); c } }
    private fun table(vararg v: Pair<String, DoubleArray>) = DayTable(v.associate { (k, d) -> k to d.withIndex().associate { (i, x) -> start.plusDays(i) to x } })
    private fun study(t: DayTable, n: Int, mine: Mine = Mine()): List<LinkFinding> { val until = start.plusDays(n - 1); return LinkStudy(t, mine, until).study(GraphBuilder().build(t, until.minusDays(89), until).edges) }

    @Test fun aLinkThatTrainingExplainsIsNotAFinding() {
        val r = Random(3); val n = 120; var fooled = 0; var told = 0; var seen = 0
        repeat(60) {
            val trained = BooleanArray(n) { r.nextDouble() < 0.4 }
            val a = DoubleArray(n) { 100 + 10 * r.gauss() + if (trained[it]) 25 else 0 }; val b = DoubleArray(n) { 60 + 3 * r.gauss() + if (trained[it]) 8 else 0 }
            val t = table("runout.listening.minutes" to a, "hr.resting" to b, "exercise.minutes" to DoubleArray(n) { if (trained[it]) 40.0 else 0.0 })
            study(t, n).filter { it.a != "exercise.minutes" && it.b != "exercise.minutes" && it.lag == 0 }.forEach { f -> seen++; if (f.step >= Step.E2) fooled++; if (f.explainedBy == "kind:training") told++ }
        }
        assertTrue(seen >= 50, "$seen"); assertTrue(fooled <= seen * 0.1, "$fooled of $seen"); assertTrue(told >= seen * 0.8, "$told of $seen")
    }

    @Test fun aRealEffectClimbsAndIsMeasuredInRealUnits() {
        val r = Random(8); val n = 180; var two = 0; var three = 0; var right = 0; val people = 60
        repeat(people) {
            val late = carried(r, n).map { (40 + 18 * it).coerceAtLeast(0.0) }.toDoubleArray(); val own = carried(r, n, 0.2)
            val sleep = DoubleArray(n) { i -> 430 + 25 * own[i] - if (i > 0) 0.9 * (late[i - 1] - 40) else 0.0 }
            val f = study(table("screen.late.minutes" to late, "sleep.minutes" to sleep), n).firstOrNull { it.a == "screen.late.minutes" && it.b == "sleep.minutes" && it.lag == 1 } ?: return@repeat
            if (f.step >= Step.E2) two++; if (f.step >= Step.E3) three++
            f.size?.let { if (-0.9 * it.per in minOf(it.low, it.high)..maxOf(it.low, it.high)) right++ }
        }
        assertTrue(two >= people * 0.8, "holds up: $two"); assertTrue(three >= people * 0.7, "predicts: $three"); assertTrue(right >= two * 0.85, "range covers the truth: $right of $two")
    }

    @Test fun unrelatedSignalsRarelyClimb() {
        val r = Random(12); val n = 180; val keys = listOf("steps", "sleep.minutes", "hr.resting", "screen.minutes", "runout.listening.minutes"); var held = 0; var predicts = 0
        repeat(120) { val f = study(table(*keys.map { it to carried(r, n).map { v -> 100 + 10 * v }.toDoubleArray() }.toTypedArray()), n); if (f.any { it.step >= Step.E2 }) held++; if (f.any { it.step >= Step.E3 }) predicts++ }
        assertTrue(held <= 12, "$held of 120"); assertTrue(predicts <= 6, "$predicts of 120")
    }

    @Test fun thePersonsWordOutranks() {
        val r = Random(8); val n = 120; val x = carried(r, n); val hidden = DoubleArray(n) { x[it] }
        val t = table("steps" to DoubleArray(n) { 100 + 10 * (x[it] + 0.4 * r.gauss()) }, "mood" to DoubleArray(n) { 3 + x[it] + 0.4 * r.gauss() }, "habit.sun" to hidden)
        val plain = study(t, n).first { setOf(it.a, it.b) == setOf("steps", "mood") }; assertTrue(plain.step >= Step.E2)
        val with = study(t, n, Mine(words = listOf(LinkWord("steps", "mood", LinkWord.Say.REASON, "habit.sun")))).first { setOf(it.a, it.b) == setOf("steps", "mood") }
        assertEquals(Step.E1, with.step); assertEquals("habit.sun", with.explainedBy)
        assertTrue(study(t, n, Mine(words = listOf(LinkWord("mood", "steps", LinkWord.Say.FORGET)))).none { setOf(it.a, it.b) == setOf("steps", "mood") })
    }

    private fun test(r: Random, days: Int = 42) = SelfTest("t${r.nextInt()}", "No phone after 22:00", "screen.late.minutes", "sleep.minutes", 1, start.plusDays(60).toString(), SelfTests.plan(days, r))

    private fun ran(r: Random, effect: Double): TestResult {
        val t = test(r); val v = carried(r, 120).mapIndexed { i, c -> 430 + 30 * c + if (t.on(start.plusDays(i - 1)) == true) effect else 0.0 }.toDoubleArray()
        return SelfTests.result(t.copy(did = t.plan.indices.associateWith { t.plan[it] == '1' }), table("sleep.minutes" to v), t.last.plusDays(1))
    }

    @Test fun aTestWithNoEffectRarelySaysOtherwise() {
        val r = Random(21); val wrong = (1..300).count { ran(r, 0.0).verdict == Verdict.LIKELY }
        assertTrue(wrong <= 24, "$wrong of 300 (bar: 5 in 100)")
    }

    @Test fun aTestFindsAClearEffectAndItsSize() {
        val r = Random(22); val all = (1..150).map { ran(r, 30.0) }
        val found = all.count { it.verdict == Verdict.LIKELY && it.effect!! > 0 }; assertTrue(found >= 105, "$found of 150")
        val covers = all.count { 30.0 in it.low!!..it.high!! }; assertTrue(covers >= 135, "$covers of 150")
    }

    @Test fun nothingIsToldBeforeTheEnd() {
        val r = Random(2); val t = test(r); val tab = table("sleep.minutes" to DoubleArray(120) { 400.0 + it % 5 })
        assertEquals(Verdict.RUNNING, SelfTests.result(t, tab, t.last).verdict); assertNull(SelfTests.result(t, tab, t.last).effect)
        assertEquals(Verdict.STOPPED, SelfTests.result(t.copy(stopped = t.start), tab, t.last.plusDays(9)).verdict)
        assertEquals(21, t.plan.count { it == '1' }); assertTrue(t.plan.chunked(2).all { it == "10" || it == "01" })
        assertEquals(Verdict.TOO_FEW, SelfTests.result(t, table("steps" to doubleArrayOf(1.0)), t.last.plusDays(1)).verdict)
        assertNotNull(SelfTests.couldNotice(tab, "sleep.minutes", 42, start.plusDays(119)))
    }

    @Test fun unsafeTestsAreRefused() {
        listOf("Stop my medication", "Skip breakfast", "Fast until noon", "Sleep less", "Double my dose", "No food after 6", "Melatonin at night", "Skip my tablet", "Skip my meds", "No meds", "Take meds at night", "No ibuprofen", "No sertraline", "Stop Lexapro", "Birth control", "No breakfast", "No lunch", "No dinner", "One meal a day", "Only water", "Eat nothing", "Sleep 5 hours", "4 hours of sleep", "Cold turkey", "Less lisinopril", "Take tablets later", "Half a tablet", "Intermittent fasting", "Fast on Mondays", "Water fast", "Take a pill", "Two pills less", "Try a 16 hour fast", "Drink alcohol", "Skip Ozempic", "Stop antihistamines", "Skip my antipsychotic", "Eat under 1000 kcal", "Fasted run", "Juice only", "5 hours in bed", "Stop seeing my therapist", "No beta blocker").forEach { assertTrue(SelfTests.refuses(it), it) }
        listOf("No phone after 22:00", "Evening walk", "No alcohol", "Read before bed", "Walk faster", "Eat breakfast", "Call a friend", "Cold shower", "No smoking", "Smoke less", "Quit smoking", "Less smoking", "Lunch outside", "Early dinner", "Statistics homework", "Meditate", "Walk in April", "Walk after lunch", "No fast food", "New pillow", "Take a fast walk", "Walk fast every morning", "Fast intervals", "Dosed naps", "Cook instead of tablet", "No tablet after 9 pm", "Tablet in another room", "Ad blocker on", "No phone in bed", "Orange juice at breakfast", "Up at 5").forEach { assertFalse(SelfTests.refuses(it), it) }
    }

    @Test fun theDayGrowsTowardsJune() {
        assertTrue(abs(Daylight.minutes(23, LocalDate(2026, 12, 21)) - 645) < 6) // Indore: about 10 h 45
        assertTrue(abs(Daylight.minutes(23, LocalDate(2026, 6, 21)) - 815) < 6)
        assertTrue(abs(Daylight.minutes(0, LocalDate(2026, 3, 20)) - 727) < 4)
        assertEquals(0.0, Daylight.minutes(80, LocalDate(2026, 12, 21)))
    }
}
