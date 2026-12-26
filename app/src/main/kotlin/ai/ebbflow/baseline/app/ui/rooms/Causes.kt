package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.SelfTest
import ai.ebbflow.rhythm.SelfTests
import ai.ebbflow.rhythm.Verdict
import ai.ebbflow.rhythm.plusDays
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Behind a link: how big, how sure, and the person's word on it. */
@Composable
fun LinkPage(s: Scene, act: Acts, at: Place.Link) {
    val a = s.a ?: return; val l = remember(a, at) { a.linkViews.firstOrNull { it.a == at.a && it.b == at.b && it.lag == at.lag } } ?: return act.back()
    var why by remember { mutableStateOf(false) }; val high = hyle().textHigh
    fun word(say: LinkWord.Say?, reason: String? = null, told: String) = act.change(told) { m -> m.copy(words = m.words.filterNot { it.about(l.a, l.b) } + listOfNotNull(say?.let { LinkWord(l.a, l.b, it, reason) })) }
    Page(l.title, act::back) {
        if (l.effect != null && l.size != null) {
            T(l.effect!!, Type.number, Modifier.padding(top = 12.dp)); Mid("per ${l.per}" + if (l.lag == 1) ", next day" else "", Type.label)
            EffectPlot(l.size!!.b, minOf(l.size!!.low, l.size!!.high), maxOf(l.size!!.low, l.size!!.high), "Likely ${l.range}", Modifier.padding(top = 14.dp)); Mid("Likely ${l.range}")
        }
        Mid("${Say.count(l.days, "day")}, ${l.dates}", modifier = Modifier.padding(top = 2.dp))
        l.explainedBy?.let { T("Explained by ${Say.inline(it)}", Type.body, Modifier.padding(top = 14.dp)) }
        Part("How sure")
        l.climbs.forEach { c -> Line(c.label, null, lead = { Canvas(Modifier.size(14.dp).semantics { contentDescription = if (c.passed) "Yes" else "Not yet" }) { if (c.passed) cell(center, size.minDimension * .46f, high) else drawPath(cellAt(center, size.minDimension * .42f), high.copy(alpha = .5f), style = Stroke(1.2.dp.toPx())) } }, tip = c.info) }
        Part("Taken out", tip = "Each of these could have made the link. It was measured with them removed."); T(l.accounted.joinToString("  "), Type.label)
        Part("You know better")
        when (l.say) {
            LinkWord.Say.FORGET -> Line("You put it away", { word(null, told = "Back in") }, value = "Undo", go = false)
            LinkWord.Say.NO -> Line("You said it can't be", { word(null, told = "Back in") }, value = "Undo", go = false)
            else -> {
                l.reason?.let { Line("Your reason: $it", { word(null, told = "Reason removed") }, value = "Remove", go = false) }
                if (l.test != null) Line("Your test", { act.go(Place.Test(l.test!!)) }) else Line("Test it", { act.go(Place.NewTest(l.a, l.b, l.lag)) })
                Line("There's another reason", { why = !why }, go = false)
                if (why) { val keys = a.views.main().filter { it != l.a && it != l.b }.take(12); val kinds = a.mine.allKinds().filter { k -> a.mine.marks.any { it.kind == k.id } || k.id == "training" }
                    Words(kinds.map { it.label } + keys.map { a.labelOf(it) }, -1, { i -> why = false; word(LinkWord.Say.REASON, if (i < kinds.size) "kind:${kinds[i].id}" else keys[i - kinds.size], "Counted in") }) }
                Line("It can't be", { word(LinkWord.Say.NO, told = "Hidden from the graph"); act.back() }, go = false)
                Line("Forget this pair", { word(LinkWord.Say.FORGET, told = "Forgotten"); act.back() }, go = false)
            }
        }
        Row(Modifier.padding(top = 18.dp).flush()) { Word(a.labelOf(l.a), { act.go(Place.Measure(l.a, a.today.toEpochDays().toLong())) }, strong = false); Word(a.labelOf(l.b), { act.go(Place.Measure(l.b, a.today.toEpochDays().toLong())) }, strong = false) }
    }
}

/** What to press on a day of a test. On a day as usual "Did" would read as "did as told", so the change is named. */
internal fun answers(with: Boolean) = if (with) listOf("Did it", "Didn't") else listOf("Did it anyway", "As usual")

@Composable
fun TestPage(s: Scene, act: Acts, id: String) {
    val a = s.a ?: return; val t = a.testViews.firstOrNull { it.id == id } ?: return act.back(); val c = hyle()
    fun set(f: (SelfTest) -> SelfTest) = { m: ai.ebbflow.rhythm.Mine -> m.copy(tests = m.tests.map { if (it.id == id) f(it) else it }) }
    Page(t.title, act::back) {
        Mid(t.result, Type.label)
        T(if (t.effect != null) t.effect!! else t.word, Type.number.let { if (t.effect == null) Type.headline else it }, Modifier.padding(top = 14.dp))
        if (t.effect != null) { T(t.word, Type.body); val r = a.tests.first { it.test.id == id }; EffectPlot(r.effect!!, r.low!!, r.high!!, "Likely ${t.range}", Modifier.padding(top = 10.dp)); Mid("Likely ${t.range}") }
        // Without a word from the person it is not known that anything was changed at all.
        val silent = a.tests.first { it.test.id == id }.silent; if (silent) t.kept?.let { T(it, Type.body, Modifier.padding(top = 6.dp)) }
        if (t.verdict == Verdict.RUNNING && t.today != null) {
            T(if (t.today!!) "Today: do it" else "Today: as usual", Type.value, Modifier.padding(top = 18.dp))
            Words(answers(t.today!!), t.did[t.dayNumber]?.let { if (it) 0 else 1 } ?: -1, { i -> act.change(null, set { x -> x.copy(did = x.did + (t.dayNumber to (i == 0))) }) })
        }
        // An evening is known the next morning. The question stays until it is answered, also after the last day.
        val last = t.dayNumber - 1; var late by remember(last) { mutableStateOf(last in t.plan.indices && last !in t.did && t.verdict != Verdict.STOPPED) }
        if (late) { T("Yesterday: ${if (t.plan[last] == '1') "do it" else "as usual"}", Type.value, Modifier.padding(top = 18.dp)); val say = answers(t.plan[last] == '1'); Words(say, -1, { i -> late = false; act.change(say[i], set { x -> x.copy(did = x.did + (last to (i == 0))) }) }) }
        Part("Days", tip = "Full cells: with the change. Drawn at random before the start.")
        Plan(t.plan, t.dayNumber)
        t.strip?.let { st -> if (t.with.isNotEmpty()) { Part(t.result); Mid("With"); TestPlot(t.with, t.without, st); Mid("Without") } }
        if (t.verdict == Verdict.RUNNING) { if (t.dayNumber >= 0) Mid("Answered ${t.did.size} of ${minOf(t.dayNumber + 1, t.days)} days", Type.label, Modifier.padding(top = 14.dp)) }
        else if (!silent) t.kept?.let { Mid(it, Type.label, Modifier.padding(top = 14.dp)) }
        if (t.verdict == Verdict.RUNNING) { Mid("Result: ${t.ready}", modifier = Modifier.padding(top = 20.dp)); Word("Stop the test", { act.change("Stopped", set { it.copy(stopped = a.today.toString()) }) }, strong = false) }
        else Word("Remove", { act.change("Removed") { m -> m.copy(tests = m.tests.filterNot { it.id == id }) }; act.back() }, Modifier.padding(top = 14.dp).flush(), strong = false)
    }
}

/** Every day of the test, two weeks a row. */
@Composable
private fun Plan(plan: String, today: Int) {
    val c = hyle(); val rows = (plan.length + 13) / 14
    Canvas(Modifier.fillMaxWidth().height((rows * 26).dp).semantics { contentDescription = "${plan.length} days, ${plan.count { it == '1' }} with the change" }) {
        val w = size.width / 14; val h = size.height / rows; val r = minOf(w, h) * .38f
        plan.forEachIndexed { i, on -> val at = Offset((i % 14 + .5f) * w, (i / 14 + .5f) * h); val past = i <= today; if (i == today) { lit(at, r * .8f, c) } else if (on == '1') cell(at, r, c.textHigh.copy(alpha = if (past) .9f else .35f)) else drawPath(cellAt(at, r * .9f), c.textHigh.copy(alpha = if (past) .8f else .35f), style = Stroke(1.1.dp.toPx())) }
    }
}

/** Setting one up: a change, what it may touch, how long. The length, the result and the maths are fixed from here on. */
@Composable
fun NewTestPage(s: Scene, act: Acts, at: Place.NewTest) {
    val a = s.a ?: return; val ideas = remember(a) { SelfTests.ideas(a) }
    var pick by rememberSaveable { mutableIntStateOf(ideas.indexOfFirst { at.from != null && it.from == at.from }) }; var own by rememberSaveable { mutableStateOf<String?>(null) }
    var result by rememberSaveable { mutableStateOf(at.result) }; var length by rememberSaveable { mutableIntStateOf(1) }; var remind by rememberSaveable { mutableStateOf(true) }
    val idea = ideas.getOrNull(pick); val change = own?.trim() ?: idea?.change.orEmpty(); val refused = change.isNotBlank() && SelfTests.refuses(change)
    val results = ((idea?.results ?: ideas.flatMap { it.results }.distinct()) + listOfNotNull(at.result)).distinct().filter { it != idea?.from }.take(7); val r = result?.takeIf { it in results } ?: results.firstOrNull()
    val days = SelfTests.LENGTHS[length]; val least = remember(a, r, days) { r?.let { SelfTests.couldNotice(a.days, it, days, a.today.minusOne()) } }
    Page("New test", act::back, tip = "Never test medicine, fasting or losing sleep.", foot = {
        Do("Start tomorrow", {
            val t = SelfTest("t${a.today.toEpochDays()}-${kotlin.random.Random.nextInt(1_000_000)}", change, if (own == null) idea?.from else at.from, r!!, maxOf(SelfTests.lag(r), at.lag?.takeIf { r == at.result && (own != null || idea?.from == at.from) } ?: 0), a.today.plusDays(1).toString(), SelfTests.plan(days), remind = if (remind) 9 * 60 else null)
            act.change("Starts tomorrow") { m -> m.copy(tests = m.tests + t) }; if (remind) act.remind(); act.back()
        }, enabled = change.isNotBlank() && !refused && r != null)
    }) {
        Part("Change"); Words(ideas.map { it.change } + "Your own", if (own != null) ideas.size else pick, { if (it == ideas.size) { own = ""; } else { own = null; pick = it; result = at.result } })
        own?.let { Field(it, { v -> own = v.take(48) }, "On those days", Modifier.padding(top = 12.dp), problem = if (refused) "Not something to test." else null); Mid("Never medicine, fasting or losing sleep.") }
        Part("Watch"); if (results.isEmpty()) Mid("Needs two weeks of readings.") else Words(results.map { a.labelOf(it) }, results.indexOf(r), { result = results[it] })
        Part("Days"); Words(SelfTests.LENGTHS.map { "$it" }, length, { length = it })
        if (r != null && least != null) Mid("Could notice ${Say.size(r, least).drop(1)}", Type.label, Modifier.padding(top = 6.dp))
        Mid("Say each day whether you did it, that day or the next.", Type.label, Modifier.padding(top = 14.dp))
        Switch(remind, "Remind me each morning", { remind = it }, Modifier.padding(top = 14.dp))
    }
}

private fun kotlinx.datetime.LocalDate.minusOne() = plusDays(-1)
