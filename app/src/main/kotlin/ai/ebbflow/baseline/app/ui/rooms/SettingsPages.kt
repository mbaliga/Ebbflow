package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Incoming
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.SourceRow
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Overlap
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.RulesPreview
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.DailyRollup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun SettingsPage(s: Scene, act: Acts) = Page("Settings", act::back) {
    val a = s.a
    Spacer(Modifier.height(12.dp))
    Line("Sources", { act.go(Place.Sources) }, value = s.sources.count { it.state == SourceRow.State.ON }.takeIf { it > 0 }?.let { "$it on" })
    Line("Measures", { act.go(Place.Signals) }, value = a?.let { "${it.selected.size}" })
    Line("Sensitive", { act.go(Place.Sensitive) }, value = a?.mine?.open?.size?.takeIf { it > 0 }?.let { "$it on" } ?: "Off")
    Line("Backup", { act.go(Place.Backup) }, value = if (s.backup.on && s.backup.problem != null) "Not written" else if (s.backup.on) s.backup.last ?: "On" else "Off")
    if ((s.readers.isNotEmpty() || s.followers.isNotEmpty()) && !s.sample) Line("Sharing", { act.go(Place.Sharing) }, value = (a?.mine?.readers.orEmpty() + s.following).size.takeIf { it > 0 }?.let { "$it on" } ?: "Off")
    if (a != null) {
        val m = a.mine
        Switch(m.checkin.on, "Evening check-in", { on -> act.change(null) { it.copy(checkin = it.checkin.copy(on = on)) }; if (on) act.remind() })
        if (m.checkin.on) NoReminders(s, act)
        // It asks about what is written down by hand. With nothing to ask it does not come.
        if (m.checkin.on && m.habits.none { it.active && it.how != ai.ebbflow.rhythm.HabitHow.AUTOMATIC && !m.off(it.key) } && m.shownTests().none { it.stopped == null && it.last >= a.today }) Line("Needs a habit to ask about", { act.go(Place.EditHabit(null)) }, value = "Add", go = false)
        if (m.checkin.on) Stepper("At", Say.clock(m.checkin.at), { act.change(null) { it.copy(checkin = it.checkin.copy(at = (it.checkin.at - 30).coerceAtLeast(12 * 60))) } }, { act.change(null) { it.copy(checkin = it.checkin.copy(at = (it.checkin.at + 30).coerceAtMost(23 * 60 + 30))) } })
        var asked by rememberSaveable { mutableStateOf(false) }; var typed by rememberSaveable { mutableStateOf("") }
        Switch(m.latitude != null || asked, "Day length", { on -> asked = on && m.latitude == null; if (!on) act.change(null) { it.copy(latitude = null) } }, tip = "Daylight can be the reason two things move together. Only a whole degree of latitude is kept.")
        if (asked && m.latitude == null) { val v = typed.trim().replace('−', '-').toIntOrNull(); Row(verticalAlignment = Alignment.Bottom) { Field(typed, { typed = it.take(3) }, "Your latitude, south with a minus", Modifier.weight(1f), problem = if (typed.length > 1 && v !in -70..70) "-70 to 70" else null); Word("Save", { act.change(null) { it.copy(latitude = v) }; asked = false }, enabled = v != null && v in -70..70) } }
        m.latitude?.let { l -> Stepper("Latitude", if (l >= 0) "$l° N" else "${-l}° S", { act.change(null) { it.copy(latitude = (l - 1).coerceAtLeast(-70)) } }, { act.change(null) { it.copy(latitude = (l + 1).coerceAtMost(70)) } }) }
    }
    Switch(s.sample, "Made-up samples", { act.samples(it) }, hint = if (s.sample) "Your own days wait. Android keeps phone use for a week." else null)
    Line("Privacy", { act.go(Place.Privacy) })
    Line("Delete everything", { act.go(Place.Delete) })
    Mid("${s.version}   ${Say.HEALTH_LIMIT}", modifier = Modifier.padding(top = 26.dp))
}

@Composable
fun SourceLine(r: SourceRow, act: Acts, tap: (() -> Unit)? = null) {
    val (word, go) = when (r.state) { SourceRow.State.ON -> null to null; SourceRow.State.OFF -> "Allow" to { act.allow(r.id) }; SourceRow.State.STOPPED -> "Read again" to { act.allow(r.id) }; SourceRow.State.MISSING -> null to null }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Line(r.label, tap, Modifier.weight(1f), go = false, hint = r.hint ?: if (r.count > 0) Say.count(r.count.toInt(), "reading") else null)
        if (word != null && go != null) Word(word, go, about = r.label) else if (r.state == SourceRow.State.MISSING && r.hint != SourceRow.UPDATE) Mid("Not on this phone", modifier = Modifier.padding(end = 10.dp))
    }
}

/** Where readings come from, and whose word counts. */
@Composable
fun SourcesPage(s: Scene, act: Acts) {
    var stopping by remember { mutableStateOf<String?>(null) }; val a = s.a
    LaunchedEffect(Unit) { act.refresh() }
    Page("Sources", act::back) {
        s.sources.forEach { r ->
            if (r.state == SourceRow.State.ON) Line(r.label, { stopping = if (stopping == r.id) null else r.id }, hint = r.hint ?: Say.count(r.count.toInt(), "reading"), value = "On", go = false) else SourceLine(r, act, if (r.state != SourceRow.State.STOPPED && r.count > 0) ({ stopping = if (stopping == r.id) null else r.id }) else null)
            if (stopping == r.id) { T("Not read, and its ${Say.count(r.count.toInt(), "reading")} hidden, until you read it again.", Type.label); Row(Modifier.flush()) { Word("Stop", { stopping = null; act.stop(r.id) }); Word("Keep", { stopping = null }, strong = false) } }
        }
        Line("EEG headset", { act.go(Place.Recorder) })
        if (s.extras.isNotEmpty()) { Part("More from Health Connect"); s.extras.forEach { SourceLine(it, act) } }
        if (a != null && s.devices.isNotEmpty()) {
            val rules = a.rules
            Part("Who counts first", tip = "When two devices record the same time, the first one here is used. They are never added up.")
            s.undecided?.let { (x, y) -> T("${s.nameOf(x)} or ${s.nameOf(y)}?", Type.body, Modifier.padding(top = 4.dp)); Row(Modifier.flush()) { listOf(x, y).forEach { d -> Word(s.nameOf(d), { act.rules { r -> r.leading(d, s.devices.filter { s.kindOf(it) == s.kindOf(d) }) } }) } } }
            val kinds = rules.order.filter { k -> s.devices.any { s.kindOf(it) == k } || k in FIRST }
            kinds.forEachIndexed { i, k -> Order(Say.kind(k), s.devices.filter { s.kindOf(it) == k }.joinToString("  ") { s.nameOf(it) + if (rules.isMain(it)) " (main)" else "" }.ifEmpty { null }, i > 0, i < kinds.lastIndex, { up -> act.rules { r -> r.copy(order = swap(r.order, k, kinds[if (up) i - 1 else i + 1])) } }) }
            s.devices.groupBy(s.kindOf).values.filter { it.size > 1 }.forEach { same -> Mid("Main ${Say.kind(s.kindOf(same[0])).lowercase()}", Type.label, Modifier.padding(top = 12.dp)); Words(same.map(s.nameOf), same.indexOfFirst(rules::isMain), { act.rules { r -> r.leading(same[it], same) } }) }
            Switch(rules.workoutLeads, "Workout watch leads", { on -> act.rules { r -> r.copy(workoutLeads = on) } }, tip = "During a workout, the watch it was started on comes first.")
            val many = remember(a) { a.resolved.filter { (k, d) -> k in a.selected && d.values.flatMap { r -> r.parts.map { it.device } + r.others.map { it.device } }.distinct().size > 1 || (!rules.isDefaultFor(k) && k in a.selected) }.keys.plus(rules.measures.keys.filter { !rules.isDefaultFor(it) && Resolver.settles(it) && it !in a.resolved }).sortedBy { a.labelOf(it) } }
            if (many.isNotEmpty()) { Part("By measure"); many.forEach { k -> Line(a.labelOf(k), { act.go(Place.Rule(k)) }, value = if (rules.isDefaultFor(k)) "Same order" else "Your own") } }
            if (rules != SourceRules()) Word("Put all back", { act.rules { SourceRules() } }, Modifier.padding(top = 10.dp).flush(), strong = false)
        }
    }
}

private val FIRST = listOf(DeviceKind.WATCH, DeviceKind.RING, DeviceKind.PHONE)
internal fun <T> swap(l: List<T>, a: T, b: T): List<T> = l.map { if (it == a) b else if (it == b) a else it }

@Composable
private fun Order(name: String, hint: String?, up: Boolean, down: Boolean, move: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Line(name, null, Modifier.weight(1f), hint = hint); Word("Up", { move(true) }, enabled = up, strong = false, about = name); Word("Down", { move(false) }, enabled = down, strong = false, about = name)
}

/** The rule for one measure, with what it would do before it is kept. */
@Composable
fun RulePage(s: Scene, act: Acts, key: String) {
    val a = s.a ?: return; val group = Resolver.groupKey(key); val old = a.rules.measure(key)
    val devices = remember(a) { a.resolved[key].orEmpty().values.flatMap { r -> r.parts.map { it.device } + r.others.map { it.device } }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.let { l -> l + old.leftOut.filter { it !in l } } }
    var first by rememberSaveable { mutableStateOf(old.first.filter { it in devices } + devices.filter { it !in old.first }.sortedBy { a.rules.order.indexOf(s.kindOf(it)) }) }
    var out by rememberSaveable { mutableStateOf(old.leftOut) }; var overlap by rememberSaveable { mutableStateOf(old.overlap) }; var touched by rememberSaveable { mutableStateOf(false) }
    val rule = a.rules.copy(measures = a.rules.measures + (group to old.copy(first = first, overlap = overlap, leftOut = out)))
    var seen by remember { mutableStateOf<List<RulesPreview>?>(null) }
    LaunchedEffect(rule, touched) { seen = if (touched) act.preview(rule) else null }
    Page(a.labelOf(key), act::back, tip = Say.rule(Resolver.ruleOf(key)), foot = { Row(verticalAlignment = Alignment.CenterVertically) { Do("Use this", { act.rules { r -> r.copy(measures = r.measures + (group to rule.measure(key))) }; act.back() }, enabled = touched); if (!a.rules.isDefaultFor(key)) { Spacer(Modifier.weight(1f)); Word("Put back", { act.rules { r -> r.copy(measures = r.measures - group) }; act.back() }, strong = false) } } }) {
        Part("Order")
        first.forEachIndexed { i, d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Line(s.nameOf(d), { out = if (d in out) out - d else out + d; touched = true }, Modifier.weight(1f), hint = if (d in out) "Left out" else Say.kind(s.kindOf(d)), go = false)
                Word("Up", { first = swap(first, d, first[i - 1]); touched = true }, enabled = i > 0, strong = false, about = s.nameOf(d)); Word("Down", { first = swap(first, d, first[i + 1]); touched = true }, enabled = i < first.lastIndex, strong = false, about = s.nameOf(d))
            }
        }
        // The average of two counts, or of two nights, means nothing, so it is offered only for levels.
        val choices = if (Signals.kindOf(key).rollup != DailyRollup.SUM && Resolver.ruleOf(key).let { it == ai.ebbflow.rhythm.Rule.ONE_SENSOR || it == ai.ebbflow.rhythm.Rule.WHOLE_DAY }) listOf(Overlap.LEAD, Overlap.AVERAGE) else emptyList()
        if (choices.isNotEmpty()) { Part("When two overlap"); Words(choices.map(Say::overlap), choices.indexOf(overlap).coerceAtLeast(0), { overlap = choices[it]; touched = true }) }
        seen?.firstOrNull { it.key == key }?.let { p -> Part("Last three months"); Line("${p.changed} of ${p.days} days change", null, hint = "Middle day ${Say.value(key, p.before)} > ${Say.value(key, p.after)}") }
    }
}

/** What is followed: in the normal, on Today and in the graph. */
@Composable
fun SignalsPage(s: Scene, act: Acts) {
    val a = s.a ?: return; var apps by rememberSaveable { mutableStateOf(false) }
    Page("Measures", act::back, tip = "What your normal is made of. The rest is still recorded.") {
        Row(Modifier.flush()) { Word("Save my normal", { act.saveNormal() }, strong = false, enabled = a.snapshot != null && !s.sample) }
        val (app, rest) = a.available.partition { it.startsWith(Signals.APP_MINUTES_PREFIX) }
        rest.sortedBy { a.labelOf(it) }.forEach { k -> val hidden = k in a.mine.hidden; Switch(k in a.selected && !hidden, a.labelOf(k), { on -> if (on && hidden) act.change(null) { it.copy(hidden = it.hidden - k) }; act.select(k, on) }, hint = a.snapshot?.baseline?.signal(k)?.takeIf { !it.comesAndGoes }?.let { Say.value(k, it.center, it.unit) }) }
        if (app.isNotEmpty()) { Line("Apps", { apps = !apps }, value = "${app.size}", go = false); if (apps) app.sortedByDescending { a.days.days(it).values.sum() }.take(40).forEach { k -> Switch(k in a.selected, a.labelOf(k), { act.select(k, it) }) } }
    }
}

@Composable
fun SensitivePage(s: Scene, act: Acts) {
    val a = s.a ?: return; var dropping by remember { mutableStateOf<String?>(null) }
    Page("Sensitive", act::back) {
        Mid("Off means not read, not asked, not shown.", Type.label, Modifier.padding(vertical = 10.dp))
        Signals.SENSITIVE.sortedBy { Signals.kindOf(it).label }.forEach { k -> Switch(k in a.mine.open, Signals.kindOf(k).label, { on -> act.change(null) { it.copy(open = if (on) it.open + k else it.open - k) }; if (on && !s.sample) act.allow(k) })
            // On, and nowhere to write it down yet.
            if (k in a.mine.open && a.mine.habits.none { it.active && it.key == k }) Habits.IDEAS.firstOrNull { it.key == k }?.let { i -> Word("Add to habits", { act.change("Added") { m -> m.adding(of(i, a.today.toString())) } }, Modifier.flush(), about = i.label) }
            // What was read or written down before stays, hidden, until it is on again or the person deletes it.
            a.kept[k]?.let { n -> if (dropping == k) { T("Deletes ${Say.count(n, "day")} for good.", Type.label); Row(Modifier.flush()) { Word("Delete", { dropping = null; act.drop(k) }); Word("Keep", { dropping = null }, strong = false) } } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Mid("${Say.count(n, "day")} kept, hidden", Type.label, Modifier.weight(1f)); Word("Delete", { dropping = k }, strong = false) } }
        }
    }
}

@Composable
fun SharingPage(s: Scene, act: Acts) {
    val a = s.a
    LaunchedEffect(Unit) { act.refresh() }
    Page("Sharing", act::back) {
        if (s.followers.isNotEmpty()) {
            Part("Concentration, live", tip = "While a headset records: one word and a number. Never the signal, and nothing is kept.")
            s.followers.forEach { (pkg, name) -> Switch(pkg in s.following, name, { on -> act.follow(pkg, on) }) }
        }
        if (s.readers.isNotEmpty() && a != null) Part("Your normal and links", tip = "Never the readings.")
        if (s.readers.isEmpty() && s.followers.isEmpty()) Mid("No app here asks", Type.label, Modifier.padding(top = 14.dp))
        if (a != null) s.readers.forEach { (pkg, name) -> Switch(pkg in a.mine.readers, name, { on -> act.change(null) { it.copy(readers = if (on) it.readers + pkg else it.readers - pkg) } }) }
    }
}

@Composable
fun BackupPage(s: Scene, act: Acts) {
    val b = s.backup; var pass by remember { mutableStateOf("") }; var again by remember { mutableStateOf("") }; var setting by rememberSaveable { mutableStateOf(false) }
    Page("Backup", act::back) {
        Spacer(Modifier.height(10.dp))
        if (b.on) {
            Line(b.folder ?: "Folder", null, hint = if (b.busy) "Writing" else b.last?.let { "Last: $it" } ?: "Not written yet", tip = "Keeps this phone's last 7 days here and removes its own older ones."); b.problem?.let { T(it, Type.label) }
            Row(Modifier.flush()) { Word("Back up now", { act.backupNow() }, enabled = !b.busy); Word("Turn off", { act.backupStop() }, strong = false) }
        } else if (!setting) Line("Back up daily", { setting = true }, hint = "Locked, to a folder you pick")
        else {
            Field(pass, { pass = it }, "Passphrase, 12 or more", Modifier.padding(top = 8.dp), KeyboardOptions(keyboardType = KeyboardType.Password), hide = true)
            Field(again, { again = it }, "Again", Modifier.padding(top = 14.dp), KeyboardOptions(keyboardType = KeyboardType.Password), hide = true, problem = if (again.isNotEmpty() && !pass.startsWith(again)) "Not the same" else null)
            T("Without it the backup can't be opened. Nobody can reset it.", Type.label, Modifier.padding(top = 14.dp))
            Do("Pick a folder", { act.backupStart(pass); pass = ""; again = ""; setting = false }, Modifier.padding(top = 14.dp), enabled = pass.length >= 12 && pass == again)
        }
        Part("One file"); Line("Export", { act.export() }, hint = "What is on, not locked", go = false); Line("Restore", { act.go(Place.Restore) }, hint = "An export or a backup")
    }
}

@Composable
fun RestorePage(s: Scene, act: Acts) {
    var pass by remember { mutableStateOf("") }
    Page("Restore", { act.restoreCancel(); act.back() }) {
        Spacer(Modifier.height(16.dp))
        when (val i = s.incoming) {
            null -> { Do("Pick a file", { act.restorePick() }); Mid("Adds to what is here. The same file never counts twice.", Type.label, Modifier.padding(top = 16.dp)) }
            Incoming.Working -> T("Reading", Type.value)
            is Incoming.Locked -> { Field(pass, { pass = it }, "Passphrase", keys = KeyboardOptions(keyboardType = KeyboardType.Password), hide = true, problem = if (i.wrong) "That didn't open it" else null); Do("Open", { act.restoreUnlock(pass) }, Modifier.padding(top = 18.dp), enabled = pass.isNotEmpty()) }
            is Incoming.Found -> { T(Say.count(i.readings, "reading"), Type.headline); Mid(i.days, Type.label); Row(Modifier.padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically) { Do("Restore", { act.restoreGo() }); Word("Cancel", { act.restoreCancel() }, strong = false) } }
        }
    }
}

@Composable
fun DeletePage(s: Scene, act: Acts) {
    var sure by remember { mutableStateOf(false) }
    Page("Delete everything", act::back) {
        T("Your readings, habits, tests and settings on this phone. Files you saved elsewhere stay.", Type.body, Modifier.padding(top = 14.dp))
        Line("Export first", { act.export() }, Modifier.padding(top = 14.dp), go = false)
        Switch(sure, "I can't get this back", { sure = it }); Do("Delete", { act.deleteAll() }, Modifier.padding(top = 18.dp), enabled = sure)
    }
}

/** The same words as docs/PRIVACY.md, shorter. */
@Composable
fun PrivacyPage(onBack: () -> Unit) = Page("Privacy", onBack) {
    listOf(
        "Stays here" to "Everything is kept and worked out on this phone. Ebbflow has no internet permission, no account and no ads.",
        "Reads" to "Only what you allow. Each source can be stopped by itself; phone use and phone state start together. Health Connect: steps, distance, floors, workouts, energy, heart, breathing, oxygen, skin temperature, sleep, water, caffeine, mindfulness, and weight and periods if you turn them on. Android: which app was open and when, screen, sound mode, Do Not Disturb, theme. Your own apps' feeds. An EEG headset's signal quality, and from the signal a live guess at how hard you concentrate, which is never kept.",
        "Never reads" to "What is on your screen, messages, calls, your location or the microphone.",
        "Leaves only by you" to "An export, a locked backup, or an app you switch on under Sharing. The live guess goes only to apps switched on for it.",
        "Yours to remove" to "Stop a source, or switch off something sensitive: it isn't read, and what is here is hidden and in no open export. Sensitive can delete what it kept. Delete everything wipes the phone's copy at once.",
        "Not medical" to "Ebbflow shows patterns. It does not diagnose, treat or advise.",
    ).forEach { (h, t) -> Part(h); T(t) }
}
