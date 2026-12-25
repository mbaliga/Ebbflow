package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.Acts
import ai.ebbflow.baseline.app.ui.Place
import ai.ebbflow.baseline.app.ui.Scene
import ai.ebbflow.baseline.app.ui.kit.*
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.Frame
import ai.ebbflow.rhythm.LifeEdge
import ai.ebbflow.rhythm.LifeGraph
import ai.ebbflow.rhythm.LifeNode
import ai.ebbflow.rhythm.Relation
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Step
import ai.ebbflow.rhythm.Thing
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Rivers
import ai.ebbflow.rhythm.Run
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One thing at a time, as a river: what comes first runs in, what follows runs out. The names above it, a tap on a stream and a
 * swipe all lead to the next thing, and the links that don't run through this one are listed under it.
 */
@Composable
fun GraphRoom(s: Scene, act: Acts, start: String? = null, first: Int = 0) {
    val a = s.a
    var view by rememberSaveable { mutableIntStateOf(first) }; var picked by rememberSaveable { mutableStateOf(start) }; var lit by rememberSaveable { mutableStateOf(start != null) }
    var month by rememberSaveable { mutableIntStateOf(-1) }; var search by rememberSaveable { mutableStateOf<String?>(null) }; var page by remember(picked, view) { mutableStateOf(emptyMap<Run, Int>()) }
    val type = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val g by produceState<LifeGraph?>(null, a) { value = a?.let { act.graph(it) } }
    val sources by produceState<LifeGraph?>(null, a) { value = a?.let { withContext(Dispatchers.Default) { LifeGraph.sources(it, s.nameOf) } } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(listOf("Life", "Sources"), view, { view = it; picked = null; lit = false }, Modifier.weight(1f)); Icon(Mark.SEARCH, "Search", { search = if (search == null) "" else null }); SettingsDoor(act)
        }
        val graph = (if (view == 0) g else sources) ?: return@Column
        if (a == null) return@Column
        fun to(id: String) { picked = id; lit = true }
        val frame = graph.frames.getOrNull(if (month < 0 || view == 1) graph.frames.lastIndex else month) ?: graph.frames.last()
        search?.let { q -> Column(Modifier.padding(horizontal = EDGE)) { Field(q, { search = it.take(30) }, "Find"); graph.nodes.filter { q.isNotBlank() && it.kind != Thing.RULE && it.label.contains(q.trim(), true) }.take(5).forEach { n -> Line(n.label, { to(n.id); search = null }, hint = thing(n.kind), go = false) } } }
        val mains = remember(graph) { Rivers.mains(graph) }
        if (mains.isEmpty()) { Column(Modifier.padding(horizontal = EDGE)) { Emblem(Modifier.fillMaxWidth().height(260.dp).padding(vertical = 20.dp)); Mid(if (view == 0) "Needs a week of readings." else "Nothing connected.", Type.label) }; return@Column }
        val main = picked?.takeIf { graph.node(it) != null } ?: mains.first(); val n = graph.node(main)!!
        val said = remember(graph, frame, main) { said(graph, frame, main, a) }
        val river = remember(graph, frame, main, type, page) { Rivers.of(graph, main, frame, type, page) }
        val names = (if (main in mains) mains else listOf(main) + mains)
        Strip(names.map { graph.node(it)?.label ?: it }, names.indexOf(main), { to(names[it]) })
        RiverMap(river, lit, said, { t -> if (t.more > 0) page = page + (t.run to (page[t.run] ?: 0) + 1) else to(t.id) }, { lit = !lit }, { d -> names.getOrNull(names.indexOf(main) + d)?.let(::to) }, Modifier.padding(horizontal = 4.dp))
        if (river.streams.isEmpty()) Mid(if (view == 1) "Told by one source." else if (frame.links.isEmpty()) "No links yet. They take a few weeks." else "Nothing joined to it yet.", Type.label, Modifier.padding(horizontal = EDGE, vertical = 6.dp))
        if (view == 0) MonthSlider(graph.frames.map { it.label }, graph.frames.indexOf(frame), { month = if (it == graph.frames.lastIndex) -1 else it }, Modifier.padding(horizontal = EDGE))
        Column(Modifier.padding(horizontal = EDGE)) {
            val joins = remember(graph, frame) { Rivers.joins(graph, frame) }
            if (view == 1) { Told(n, graph, act); val rest = mains.filter { it != main }; if (rest.isNotEmpty()) { Part("Others", tip = SHAPE); rest.forEach { id -> val o = graph.node(id)!!; val k = joins.count { it.a == id && it.of.first().relation == Relation.MEASURES }; Line(o.label, { to(id) }, hint = if (o.kind == Thing.SOURCE) Say.count(k, "measure") else Say.count(joins.count { it.b == id && it.of.first().relation == Relation.MEASURES }, "source"), go = false) } } }
            else {
                if (lit) Joined(n, graph, frame, s, act, month < 0)
                // One line for each join, the surest first: a night's parts say the same as the night.
                if (month < 0) {
                    var all by rememberSaveable { mutableStateOf(false) }
                    val links = remember(a, joins, main, lit) { joins.filter { !lit || (it.a != main && it.b != main) }.mapNotNull { w -> w.of.firstOrNull { it.relation == Relation.LINK }?.let { e -> a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag } } }.filter { it.explainedBy == null && !it.aside } }
                    if (links.isNotEmpty()) { Part(if (lit) "Other links" else "Links", tip = SHAPE); val every = remember(a, links) { links + a.linkViews.filter { l -> l !in links && l.explainedBy == null && !l.aside && graph.node(l.a) != null && graph.node(l.b) != null && (!lit || (l.a != main && l.b != main)) } }
                    (if (all) every else links.take(6)).forEach { LinkLine(it, act) }; if (every.size > minOf(6, links.size)) Word(if (all) "Fewer" else "All ${every.size}", { all = !all }, Modifier.flush(), strong = false) }
                    val out = remember(a) { a.linkViews.filter { it.explainedBy != null } }
                    if (out.isNotEmpty() && !lit) { Part("Explained away"); out.take(4).forEach { l -> Line(l.title, { act.go(Place.Link(l.a, l.b, l.lag)) }, hint = l.explainedBy, go = false) } }
                    val away = remember(a) { a.linkViews.filter { it.aside } }
                    // A pair that was forgotten isn't worked out any more, so it has no page: it comes back from here.
                    val forgot = a.mine.words.filter { it.say == LinkWord.Say.FORGET && it.a in a.days.keys && it.b in a.days.keys }
                    if ((away.isNotEmpty() || forgot.isNotEmpty()) && !lit) { Part("Put away"); away.forEach { l -> Line(l.title, { act.go(Place.Link(l.a, l.b, l.lag)) }, go = false) }
                        forgot.forEach { w -> Line("${a.labelOf(w.a)} and ${Say.inline(a.labelOf(w.b))}", { act.change("Back in") { m -> m.copy(words = m.words - w) } }, value = "Bring back", go = false) } }
                }
            }
            Spacer(Modifier.height(36.dp))
        }
    }
}

private const val SHAPE = "What comes first runs in from above, what follows runs out below. Beside it: the same day, either way round. The further the ink reaches, the surer. Tap a stream to go there."

/** What the main thing is, and everything joined to it. */
@Composable
private fun Joined(n: LifeNode, g: LifeGraph, f: Frame, s: Scene, act: Acts, now: Boolean) {
    val a = s.a!!; var parts by remember(n.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Head(n.label, style = Type.value); Mid(thing(n.kind)) }
        if (n.kind != Thing.CONTEXT) Icon(Mark.EDIT, "Edit ${n.label}", { act.go(open(n)) }) }
    val near = remember(g, f, n) { Rivers.joins(g, f, n.id).filter { it.a == n.id || it.b == n.id } }
    fun link(e: LifeEdge) = if (e.relation == Relation.LINK && now) a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag } else null
    near.forEach { j -> val e = j.of.first(); val o = g.node(j.other(n.id)) ?: return@forEach; val l = link(e)
        if (l != null) LinkLine(l, act) else Line(o.label, null, hint = if (e.relation == Relation.LINK) "Moved together in the three months to then" else relation(e, n.id)) }
    // Deep sleep says much the same as sleep: out of the way, and never out of reach.
    val rest = near.flatMap { it.of.drop(1) }.mapNotNull(::link)
    if (rest.isNotEmpty()) { if (parts) rest.forEach { LinkLine(it, act) }; Word(if (parts) "Fewer" else "${rest.size} more", { parts = !parts }, Modifier.flush(), strong = false) }
    if (n.id in a.days.keys) Line("Days", { act.go(Place.Measure(n.id, a.today.toEpochDays().toLong())) })
}

/** Who tells a measure and who leads, or what a device tells. */
@Composable
private fun Told(n: LifeNode, g: LifeGraph, act: Acts) {
    val near = remember(g, n) { Rivers.joins(g).filter { it.a == n.id || it.b == n.id } }; val rule = g.edges.any { it.relation == Relation.SETTLES && it.b == n.id }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Head(n.label, style = Type.value); Mid(thing(n.kind)) }; if (rule) Word("Change", { act.go(Place.Rule(n.id)) }) }
    near.forEach { j -> val e = j.of.first(); val o = g.node(j.other(n.id)) ?: return@forEach
        Line(o.label, null, hint = if (e.relation == Relation.DELIVERS) relation(e, n.id) else if (g.edges.none { it.relation == Relation.SETTLES && it.b == j.b }) null else lead(e)) }
}

private fun lead(e: LifeEdge) = if (e.effect >= .005f) "Leads ${(e.effect * 100).toInt()}% of days" else "Compared"

private fun open(n: LifeNode): Place = when { n.id.startsWith("test:") -> Place.Test(n.id.removePrefix("test:")); n.id.startsWith("habit:") -> Place.EditHabit(n.id.removePrefix("habit:")); n.id.startsWith("mark:") -> Place.Days(0, mark = n.id.removePrefix("mark:")); else -> Place.Thing(n.id) }

private fun thing(t: Thing) = when (t) { Thing.BEHAVIOUR -> "Habit"; Thing.SIGNAL -> "Measure"; Thing.SOURCE -> "Source"; Thing.RULE -> "Rule"; Thing.STATE -> "How you felt"; Thing.EVENT -> "Event"; Thing.CONTEXT -> "Context"; Thing.TEST -> "Test"; Thing.LINK -> "Link" }

private fun relation(e: LifeEdge, me: String) = when (e.relation) {
    Relation.LINK -> Say.step(e.step ?: Step.E1); Relation.MEASURED_BY -> if (e.a == me) "Measured by" else "Measures"; Relation.DELIVERS -> if (e.a == me) "Passes on" else "Comes through"
    Relation.SETTLES -> if (e.a == me) "Settles" else "Settled by"; Relation.EXPLAINS -> if (e.a == me) "Covers a change in" else "May explain a change"; Relation.TRUE_ON -> "Differs at weekends"
    Relation.CHANGES -> if (e.a == me) "Changes" else "Changed by"; Relation.MEASURES -> if (e.a == me) "Watches" else "Watched by"; Relation.PART_OF -> "Part of"
}

/** What stands in the drawing: names, what each does with the main thing, and the same in words for the ear. */
private fun said(g: LifeGraph, f: Frame, main: String, a: Analysis): (String) -> Said {
    val joins = Rivers.joins(g, f, main); val own = joins.filter { it.a == main || it.b == main }.associateBy { it.other(main) }
    val before = own.count { it.value.directed && it.value.b == main }; val after = own.count { it.value.directed && it.value.a == main }; val along = own.size - before - after; val name = g.node(main)?.label ?: main
    val all = mutableMapOf<String, Said>()
    return { id -> all.getOrPut(id) {
        val label = g.node(id)?.label ?: id
        if (id == main) Said(label, aloud = listOfNotNull(label, "$before before".takeIf { before > 0 }, "$after after".takeIf { after > 0 }, "$along beside".takeIf { along > 0 }).joinToString(", "))
        else { val j = own[id]; val now = f === g.frames.last(); val e = j?.of?.first()?.takeIf { it.relation != Relation.LINK || (j.own != null && now) }
            val more = when { e == null -> null; e.relation == Relation.LINK -> a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag }?.effect; e.relation == Relation.MEASURES && e.effect > 0 && g.edges.any { it.relation == Relation.SETTLES && it.b == j.b } -> "${(e.effect * 100).toInt()}% of days"; else -> null }
            Said(label, more, listOfNotNull(label, if (j == null) null else if (!j.directed) "same day as $name" else if (j.b == main) "before $name" else "after $name", more, e?.takeIf { it.relation == Relation.LINK }?.let { Say.step(it.step ?: Step.E1) }).joinToString(", ")) }
    } }
}

/** A signal as the person wants it: its name, joined with another, or off the screens. */
@Composable
fun ThingPage(s: Scene, act: Acts, id: String) {
    val a = s.a ?: return; var name by rememberSaveable { mutableStateOf(a.labelOf(id)) }; var join by remember { mutableStateOf(false) }
    val same = remember(a) { a.available.filter { it != id && it !in a.mine.hidden && !it.startsWith("app.minutes") && !ai.ebbflow.rhythm.Resolver.settles(it) && ai.ebbflow.rhythm.Signals.kindOf(it).unit == ai.ebbflow.rhythm.Signals.kindOf(id).unit }.sortedBy { a.labelOf(it) } }
    Page(a.labelOf(id), act::back, foot = { Do("Save", { act.change("Renamed") { m -> m.copy(names = if (name.isBlank()) m.names - id else m.names + (id to name.trim()), habits = m.habits.map { if (it.key == id && name.isNotBlank()) it.copy(label = name.trim()) else it }) }; act.back() }) }) {
        Field(name, { name = it.take(30) }, "Name", Modifier.padding(top = 18.dp))
        if (same.isNotEmpty() && !ai.ebbflow.rhythm.Resolver.settles(id) && a.mine.habits.none { it.active && it.key == id }) { Line("Same as", { join = !join }, Modifier.padding(top = 12.dp), go = false); if (join) Words(same.map { a.labelOf(it) }, -1, { i -> act.change("Joined") { m -> m.copy(merged = m.merged + (id to same[i])) }; act.back() }) }
        a.mine.merged.filterValues { it == id }.keys.forEach { k -> Line("${a.labelOf(k)} is joined in", { act.change("Split") { m -> m.copy(merged = m.merged - k) } }, value = "Split", go = false) }
        Line("Hide", { act.change("Hidden") { m -> m.copy(hidden = m.hidden + id) }; act.back(); }, tip = "Off the screens and the graph. Still recorded.", go = false)
    }
}
