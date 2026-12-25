package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.Cell
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.FoundHabit
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.HabitIdea
import ai.ebbflow.rhythm.HabitRow
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.HabitsView
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.toEpochDay
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.plusDays
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** This week, a tap a day. */
@Composable
fun HabitsRoom(s: Scene, act: Acts) {
    val h = s.habits; val a = s.a
    var open by remember { mutableStateOf<Pair<String, Int>?>(null) }; var back by rememberSaveable { mutableIntStateOf(0) }
    val monday = h?.let { dayOf(it.week).plusDays(-7 * back) }; val rows = if (h == null || a == null || back == 0) h?.rows.orEmpty() else remember(a, back) { HabitsView.week(a, monday!!) }; val lit = if (back == 0) h?.today ?: -1 else -1
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (rows.isNotEmpty()) Icon(Mark.BACK, "Week before", { open = null; if (back < 52) back++ })
            Mid(if (monday != null && a != null) Say.days(monday, monday.plusDays(6), a.today) else "", Type.label, if (rows.isEmpty()) Modifier.weight(1f) else Modifier)
            if (rows.isNotEmpty()) { Icon(Mark.NEXT, "Week after", { open = null; if (back > 0) back-- }, enabled = back > 0); Spacer(Modifier.weight(1f)) }
            Icon(Mark.ADD, "Add a habit", { act.go(Place.EditHabit(null)) }); SettingsDoor(act)
        }
        if (h == null || a == null || monday == null) return@Column
        Column(Modifier.padding(horizontal = EDGE)) {
            if (rows.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics {}) { DayNames.week().forEachIndexed { i, d -> T(d.take(1), Type.small, Modifier.weight(1f), if (i == lit) hyle().textHigh else hyle().textMid, TextAlign.Center) } }
            rows.forEach { r ->
                val habit = a.mine.habits.first { it.id == r.id }
                Column(Modifier.padding(vertical = 5.dp)) {
                    Row(Modifier.fillMaxWidth().press(onClick = { act.go(Place.EditHabit(r.id)) }).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { T(r.label, Type.body, Modifier.weight(1f), lines = 1); T(r.text, Type.label, color = hyle().textMid) }
                    WeekCells(r.week, lit, r.label, r.texts, r.how != HabitHow.AUTOMATIC, { i ->
                        val day = monday.plusDays(i)
                        if (r.how == HabitHow.DONE) { if (r.week[i] == Cell.DONE) act.unlog(habit, day) else act.log(habit, day, null) } else open = if (open == r.id to i) null else r.id to i
                    })
                    open?.takeIf { it.first == r.id }?.let { (_, i) -> LogRow(r, i, { v -> act.log(habit, monday.plusDays(i), v); if (r.how == HabitHow.SCALE) open = null }, { act.unlog(habit, monday.plusDays(i)); open = null }) }
                }
            }
            if (rows.isEmpty()) Ideas(h.ideas, act, a.today.toString())
            if (h.found.isNotEmpty()) { Part("Seen in your days", tip = "Something you do at about the same time on most such days."); h.found.forEach { Found(it, act, a.today.toString()) } }
            Part("Tests", tip = "One change, on days picked at random. The only way here to call something a likely cause.") { Word("New", { act.go(Place.NewTest()) }) }
            h.tests.forEach { t -> Line(t.title, { act.go(Place.Test(t.id)) }, hint = "${t.result}   ${listOfNotNull(t.word, t.effect).joinToString("  ")}", value = t.today?.let { if (it) "Today: yes" else "Today: no" }) }
            Spacer(Modifier.height(36.dp))
        }
    }
}

/** What one tap adds, or the words of a scale. */
@Composable
private fun LogRow(r: HabitRow, i: Int, onLog: (Double) -> Unit, onClear: () -> Unit) {
    if (r.how == HabitHow.SCALE || Habits.typed(r.key)) Column {
        if (r.how == HabitHow.SCALE) Words(r.scale, r.scale.indexOf(r.texts[i]), { onLog((it + Habits.lowest(r.key)).toDouble()) }) else Typed(onLog)
        if (r.texts[i] != null) Word("Clear", onClear, Modifier.flush(), strong = false)
    }
    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T(r.texts[i] ?: "–", Type.label, Modifier.weight(1f)); listOf(1.0, 2.0).forEach { k -> Word(Say.size(r.key, r.step * k), { onLog(r.step * k) }) }; if (r.texts[i] != null) Word("Clear", onClear, strong = false)
    }
}

/** A weight is a number someone read off a scale. */
@Composable
private fun Typed(onLog: (Double) -> Unit) {
    var t by remember { mutableStateOf("") }; val v = t.replace(',', '.').toDoubleOrNull()
    Row(verticalAlignment = Alignment.Bottom) { Field(t, { t = it.take(6) }, "kg", Modifier.weight(1f), KeyboardOptions(keyboardType = KeyboardType.Decimal), problem = if (v != null && t.length > 1 && v !in 20.0..400.0) "20 to 400" else null); Word("Save", { v?.let(onLog) }, enabled = v != null && v in 20.0..400.0) }
}

@Composable
private fun Found(f: FoundHabit, act: Acts, today: String) {
    Line(f.label, null, hint = "${Say.weekdays(f.days)}, ${f.seen} of ${f.of}")
    Row(Modifier.flush()) { Word("Keep", { act.change("Kept") { m -> m.adding(Habit("found-" + f.id.filter { it.isLetterOrDigit() }, f.key, f.label.substringBefore(" around"), HabitHow.AUTOMATIC, daysAWeek = f.days.size, at = f.at, found = true, since = today)) } }); Word("Not a habit", { act.change("Left out") { m -> m.copy(notHabits = m.notHabits + f.id) } }, strong = false) }
}

@Composable
private fun Ideas(ideas: List<HabitIdea>, act: Acts, today: String) {
    ideas.take(6).forEach { i -> Line(i.label, { act.change("Added") { m -> m.adding(of(i, today)) } }, value = "Add", go = false) }
    Line("Your own", { act.go(Place.EditHabit(null)) }, value = "Name it", go = false)
}

private val STEPS = listOf(1, 2, 3, 5, 10, 15, 20, 25, 30, 45, 50, 60, 100, 200, 250, 500)

/** A reminder that is on and can't come says so, where it is switched on. */
@Composable
internal fun NoReminders(s: Scene, act: Acts, quiet: (() -> Unit)? = null) {
    if (!s.reminders && !s.sample) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Line("Reminders are off in Android", null, Modifier.weight(1f)); Word("Allow", { act.remind() }, about = "reminders"); quiet?.let { Word("Not now", it, strong = false, about = "reminders") } }
}

internal fun of(i: HabitIdea, today: String) = Habit("h-" + i.key.filter { it.isLetterOrDigit() }, i.key, i.label, i.how, i.step, since = today)

/** A new habit, or one that is kept. */
@Composable
fun HabitPage(s: Scene, act: Acts, id: String?) {
    val a = s.a ?: return; val h = s.habits; val old = a.mine.habits.firstOrNull { it.id == id }; val row = h?.rows?.firstOrNull { it.id == id }
    var name by rememberSaveable { mutableStateOf(old?.label.orEmpty()) }; var how by rememberSaveable { mutableIntStateOf(if (old == null || old.how == HabitHow.DONE) 0 else if (old.how == HabitHow.SCALE) 2 else 1) }
    var goal by rememberSaveable { mutableIntStateOf(old?.daysAWeek ?: 0) }; var remind by rememberSaveable { mutableStateOf(old?.remind ?: false) }; var at by rememberSaveable { mutableIntStateOf(old?.at ?: 20 * 60) }
    var step by rememberSaveable { mutableIntStateOf((old?.step ?: 1.0).toInt().coerceAtLeast(1)) }; val steps = if (old == null) how == 1 else old.how == HabitHow.AMOUNT && old.key.startsWith(Habits.PREFIX)
    val today = a.today.toString()
    fun save(m: ai.ebbflow.rhythm.Mine): ai.ebbflow.rhythm.Mine {
        val made = old?.copy(label = name.trim(), daysAWeek = goal.takeIf { it > 0 }, remind = remind, at = if (remind || old.at != null) at else null)?.let { if (steps) it.copy(step = step.toDouble()) else it }
            ?: Habits.keyFor(name, m.habits.map { it.key }.toSet()).let { k -> Habit("own-" + k.removePrefix(Habits.PREFIX), k, name.trim(), HabitHow.entries[how], if (how == 1) step.toDouble() else 1.0, daysAWeek = goal.takeIf { it > 0 }, remind = remind, at = if (remind) at else null, since = today) }
        // One that was ended and is named again goes on as the one it was, with its past.
        val was = if (old == null) m.habits.firstOrNull { !it.active && it.label.equals(made.label, true) && it.how == made.how } else null
        if (was != null) return m.adding(was.copy(ended = null, since = today)).let { x -> x.copy(habits = x.habits.map { if (it.id == was.id) it.copy(daysAWeek = made.daysAWeek, remind = made.remind, at = made.at, step = made.step) else it }) }
        // One name everywhere, also where the graph had given it another.
        return m.copy(habits = if (old == null) m.habits + made else m.habits.map { if (it.id == old.id) made else it }, names = if (old != null && old.key in m.names) m.names + (old.key to made.label) else m.names)
    }
    Page(old?.label ?: "New habit", act::back, foot = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Do("Save", { act.change("Saved", ::save); if (remind) act.remind(); act.back() }, enabled = name.isNotBlank())
            if (old != null) { Spacer(Modifier.weight(1f)); Word("End", { act.change("Ended") { m -> m.copy(habits = m.habits.map { if (it.id == old.id) it.copy(ended = today) else it }) }; act.back() }, strong = false) }
        }
    }) {
        if (row != null) { Steady(row.weeks, row.goal, "Last ${row.weeks.size} weeks: ${row.weeks.joinToString(", ")} days", Modifier.padding(top = 16.dp)); Mid("${row.weeks.size} weeks", modifier = Modifier.padding(top = 4.dp)) }
        Field(name, { name = it.take(40) }, "Name", Modifier.padding(top = 20.dp))
        if (old == null) { Words(listOf("Done", "Amount", "1 to 5"), how, { how = it }, Modifier.padding(top = 12.dp)) }
        if (steps) Stepper("One tap adds", "$step", { step = STEPS.lastOrNull { it < step } ?: 1 }, { step = STEPS.firstOrNull { it > step } ?: step }, Modifier.padding(top = 14.dp))
        Stepper("Days a week", if (goal == 0) "Any" else "$goal", { if (goal > 0) goal-- }, { if (goal < 7) goal++ }, Modifier.padding(top = 14.dp))
        if (old?.how != HabitHow.AUTOMATIC) { Switch(remind, "Remind me", { remind = it }); if (remind) Stepper("At", Say.clock(at), { at = (at - 30).mod(1440) }, { at = (at + 30).mod(1440) }); if (old?.remind == true) NoReminders(s, act) }
        if (old == null && h != null && h.ideas.isNotEmpty()) { Part("Or"); h.ideas.forEach { i -> Line(i.label, { act.change("Added") { m -> m.adding(of(i, today)) }; act.back() }, value = "Add", go = false) } }
        if (old != null && old.key in a.days.keys) Line("Days and hours", { act.go(Place.Measure(old.key, a.today.toEpochDays().toLong())) }, Modifier.padding(top = 10.dp))
    }
}

/** The evening's few taps. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Evening(s: Scene, act: Acts, day: Long?, onDone: () -> Unit) {
    // Opened to write something down, not asked by a reminder: a second glass is as welcome as the first.
    val asked = day; val opened = rememberSaveable { java.time.LocalDate.now().toEpochDay() }
    val a = s.a; val date = a?.let { x -> (day ?: opened).let(::dayOf)?.takeIf { it < x.today && it >= x.today.plusDays(-1) } ?: x.today }
    val rows = if (a == null || date == null) emptyList() else s.habits?.rows.orEmpty().filter { r -> r.how != HabitHow.AUTOMATIC && (asked == null && r.how != HabitHow.DONE || a.days.days(r.key)[date].let { it == null || (it == 0.0 && r.how != HabitHow.SCALE) }) }
    Page(if (a == null || date == a.today) "Today?" else "Yesterday?", onDone, foot = { Do("Done", onDone) }) {
        if (a == null || date == null) return@Page
        rows.forEach { r ->
            val habit = a.mine.habits.first { it.id == r.id }
            Part(r.label); val sofar = a.days.days(r.key)[date]?.takeIf { it > 0 || r.how == HabitHow.SCALE }
            if (sofar != null && r.how != HabitHow.SCALE) Mid(ai.ebbflow.rhythm.Say.value(r.key, sofar), Type.label)
            when (r.how) {
                HabitHow.SCALE -> Words(r.scale, sofar?.let { it.toInt() - Habits.lowest(r.key) } ?: -1, { act.log(habit, date, (it + Habits.lowest(r.key)).toDouble()) })
                HabitHow.DONE -> Words(listOf("Yes"), -1, { act.log(habit, date, null) })
                else -> if (Habits.typed(r.key)) Typed { act.log(habit, date, it) } else FlowRow(Modifier.flush()) { listOf(1.0, 2.0, 3.0).forEach { k -> Word(Say.size(r.key, r.step * k), { act.log(habit, date, r.step * k) }) } }
            }
        }
        val running = a.mine.shownTests().filter { t -> t.stopped == null && t.on(date) != null && (date.toEpochDay() - t.first.toEpochDay()).toInt() !in t.did }
        running.forEach { t -> val n = (date.toEpochDay() - t.first.toEpochDay()).toInt(); Part(t.change); Words(answers(t.on(date) == true), -1, { i -> act.change(answers(t.on(date) == true)[i]) { m -> m.copy(tests = m.tests.map { if (it.id == t.id) it.copy(did = it.did + (n to (i == 0))) else it }) } }) }
        if (rows.isEmpty() && running.isEmpty()) T("All done", Type.value, Modifier.padding(top = 24.dp))
    }
}

internal fun sensitive(key: String) = key in Signals.SENSITIVE
