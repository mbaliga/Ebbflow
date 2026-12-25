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
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Step
import ai.ebbflow.rhythm.Thing
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Web
import ai.ebbflow.rhythm.Webs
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

/** The living map. Cells that move together sit side by side; a tap lights up what is joined. */
@Composable
fun GraphRoom(s: Scene, act: Acts, start: String? = null, first: Int = 0) {
    val a = s.a
    var view by rememberSaveable { mutableIntStateOf(first) }; var picked by rememberSaveable { mutableStateOf(start) }; var month by rememberSaveable { mutableIntStateOf(-1) }; var search by rememberSaveable { mutableStateOf<String?>(null) }
    val g by produceState<LifeGraph?>(null, a) { value = a?.let { act.graph(it) } }
    val sources = remember(a) { a?.let { LifeGraph.sources(it, s.nameOf) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(listOf("Life", "Sources"), view, { view = it; picked = null }, Modifier.weight(1f)); Icon(Mark.SEARCH, "Search", { search = if (search == null) "" else null }); SettingsDoor(act)
        }
        val graph = (if (view == 0) g else sources) ?: return@Column
        if (a == null) return@Column
        val frame = graph.frames.getOrNull(if (month < 0 || view == 1) graph.frames.lastIndex else month) ?: graph.frames.last()
        search?.let { q -> Column(Modifier.padding(horizontal = EDGE)) { Field(q, { search = it.take(30) }, "Find"); graph.nodes.filter { q.isNotBlank() && it.kind != Thing.RULE && it.label.contains(q.trim(), true) }.take(5).forEach { n -> Line(n.label, { picked = n.id; search = null }, hint = thing(n.kind), go = false) } } }
        if (graph.map.cells.size < 3) { Column(Modifier.padding(horizontal = EDGE)) { Emblem(Modifier.fillMaxWidth().height(260.dp).padding(vertical = 20.dp)); Mid(if (view == 0) "Needs a week of readings." else "Nothing connected.", Type.label) }; return@Column }
        // Large text gets larger cells, so the names still stand inside them.
        val type = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
        val whole by produceState(graph.web.takeIf { type < 1.05f }, graph, type) { value = if (type < 1.05f) graph.web else withContext(Dispatchers.Default) { if (view == 0) Webs.of(graph.nodes, graph.edges + graph.frames.last().links, type = type) else Webs.sources(graph.nodes, graph.edges, type = type) } }
        val base = whole ?: return@Column
        val web = remember(base, frame) { if (frame === graph.frames.last()) base else Webs.then(base, frame.links + graph.edges.filter { it.a in frame.alive && it.b in frame.alive }) }
        val odd = remember(a) { a.views.today(a.today).rows.filter { it.place == ai.ebbflow.rhythm.Place.HIGHEST || it.place == ai.ebbflow.rhythm.Place.LOWEST }.map { it.key }.toSet() }
        val said = remember(graph, web, picked, a) { said(graph, web, picked, a, if (view == 0 && month < 0) odd else emptySet()) }
        val near = remember(web, picked) { picked?.let { id -> Webs.around(web, id, type) { said[it]?.run { listOfNotNull(name, more).joinToString("\n") } ?: "" } } }
        WebMap(web, near, picked?.let { web.home(it)?.id }, said, { picked = it }, "${graph.nodes.size} things, ${frame.links.size} links", Modifier.padding(horizontal = 6.dp))
        if (view == 0) MonthSlider(graph.frames.map { it.label }, graph.frames.indexOf(frame), { month = if (it == graph.frames.lastIndex) -1 else it }, Modifier.padding(horizontal = EDGE))
        Column(Modifier.padding(horizontal = EDGE)) {
            val n = picked?.let(graph::node)
            if (n != null) { if (view == 0) Joined(n, graph, frame, s, act, view) else Told(n, graph, act) }
            else if (view == 1) {
                Part("Devices", tip = "More fibres, leads on more days. Buds are what only one device tells.")
                web.cells.filter { graph.node(it.id)?.kind == Thing.SOURCE && it.named }.map { d -> graph.node(d.id)!! to web.all.count { it.a == d.id && it.of.first().relation == Relation.MEASURES } }.sortedByDescending { it.second }.forEach { (d, k) -> Line(d.label, { picked = d.id }, hint = if (k == 1) "1 measure" else "$k measures", go = false) }
            } else {
                // The surest first, and one line for each strand: a night's parts say the same as the night.
                val links = remember(a, web) { web.all.reversed().mapNotNull { w -> w.of.firstOrNull { it.relation == Relation.LINK }?.let { e -> a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag } } }.filter { it.explainedBy == null && it.say == null } }
                if (links.isNotEmpty() && month < 0) { Part("Links", tip = "More fibres, surer. They meet at what follows. A lit cell is out of the usual today."); links.take(8).forEach { LinkLine(it, act) } }
                val out = remember(a) { a.linkViews.filter { it.explainedBy != null } }
                if (out.isNotEmpty() && month < 0) { Part("Explained away"); out.take(4).forEach { l -> Line(l.title, { act.go(Place.Link(l.a, l.b, l.lag)) }, hint = l.explainedBy, go = false) } }
            }
            Spacer(Modifier.height(36.dp))
        }
    }
}

/** What the picked cell is, and everything joined to it. */
@Composable
private fun Joined(n: LifeNode, g: LifeGraph, f: Frame, s: Scene, act: Acts, view: Int) {
    val a = s.a!!
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Head(n.label, style = Type.value); Mid(thing(n.kind)) }
        if (view == 0 && n.kind != Thing.CONTEXT) Icon(Mark.EDIT, "Edit ${n.label}", { act.go(open(n)) }) }
    val near = (f.links + g.edges).filter { it.a == n.id || it.b == n.id }.sortedByDescending { it.step?.ordinal ?: -1 }
    near.take(10).forEach { e ->
        val o = g.node(if (e.a == n.id) e.b else e.a) ?: return@forEach; val link = if (e.relation == Relation.LINK) a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag } else null
        if (link != null) LinkLine(link, act) else Line(o.label, null, hint = relation(e, n.id))
    }
    if (view == 0 && n.id in a.days.keys) Line("Days", { act.go(Place.Measure(n.id, a.today.toEpochDays().toLong())) })
}

/** Who tells a measure and who leads, or what a device tells. */
@Composable
private fun Told(n: LifeNode, g: LifeGraph, act: Acts) {
    val near = g.web.all.filter { it.a == n.id || it.b == n.id }.reversed(); val rule = g.edges.any { it.relation == Relation.SETTLES && it.b == n.id }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Head(n.label, style = Type.value); Mid(thing(n.kind)) }; if (rule) Word("Change", { act.go(Place.Rule(n.id)) }) }
    near.forEach { w -> val e = w.of.first(); val o = g.node(if (w.a == n.id) w.b else w.a) ?: return@forEach
        Line(o.label, null, hint = if (e.relation == Relation.DELIVERS) relation(e, n.id) else if (!g.edges.any { it.relation == Relation.SETTLES && it.b == w.b }) null else if (e.effect >= .005f) "Leads ${(e.effect * 100).toInt()}% of days" else "Compared") }
}

private fun open(n: LifeNode): Place = when { n.id.startsWith("test:") -> Place.Test(n.id.removePrefix("test:")); n.id.startsWith("habit:") -> Place.EditHabit(n.id.removePrefix("habit:")); n.id.startsWith("mark:") -> Place.Days(0, mark = n.id.removePrefix("mark:")); else -> Place.Thing(n.id) }

private fun thing(t: Thing) = when (t) { Thing.BEHAVIOUR -> "Habit"; Thing.SIGNAL -> "Measure"; Thing.SOURCE -> "Source"; Thing.RULE -> "Rule"; Thing.STATE -> "How you felt"; Thing.EVENT -> "Event"; Thing.CONTEXT -> "Context"; Thing.TEST -> "Test"; Thing.LINK -> "Link" }

private fun relation(e: LifeEdge, me: String) = when (e.relation) {
    Relation.LINK -> Say.step(e.step ?: Step.E1); Relation.MEASURED_BY -> if (e.a == me) "Measured by" else "Measures"; Relation.DELIVERS -> if (e.a == me) "Passes on" else "Comes through"
    Relation.SETTLES -> if (e.a == me) "Settles" else "Settled by"; Relation.EXPLAINS -> if (e.a == me) "Covers a change in" else "May explain a change"; Relation.TRUE_ON -> "Differs at weekends"
    Relation.CHANGES -> if (e.a == me) "Changes" else "Changed by"; Relation.MEASURES -> if (e.a == me) "Watches" else "Watched by"; Relation.PART_OF -> "Part of"
}

/** The names in the drawing, what the picked one does to each, and what is out of the usual today. */
private fun said(g: LifeGraph, web: Web, picked: String?, a: Analysis, odd: Set<String>): Map<String, Said> {
    val home = picked?.let { web.home(it)?.id }
    return g.nodes.associate { n ->
        val top = home?.takeIf { it != n.id }?.let { h -> web.all.firstOrNull { (it.a == n.id && it.b == h) || (it.b == n.id && it.a == h) }?.of?.firstOrNull { it.relation == Relation.LINK && (h == picked || it.a == picked || it.b == picked) } }
        val more = top?.let { e -> a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag }?.effect }
        n.id to Said(n.label, more, n.id in odd || g.web.cell(n.id)?.parts?.any { it.id in odd } == true)
    }
}

/** A signal as the person wants it: its name, joined with another, or off the screens. */
@Composable
fun ThingPage(s: Scene, act: Acts, id: String) {
    val a = s.a ?: return; var name by rememberSaveable { mutableStateOf(a.labelOf(id)) }; var join by remember { mutableStateOf(false) }
    val same = remember(a) { a.available.filter { it != id && it !in a.mine.hidden && !it.startsWith("app.minutes") && !ai.ebbflow.rhythm.Resolver.settles(it) && ai.ebbflow.rhythm.Signals.kindOf(it).unit == ai.ebbflow.rhythm.Signals.kindOf(id).unit }.sortedBy { a.labelOf(it) } }
    Page(a.labelOf(id), act::back, foot = { Do("Save", { act.change("Renamed") { m -> m.copy(names = if (name.isBlank()) m.names - id else m.names + (id to name.trim())) }; act.back() }) }) {
        Field(name, { name = it.take(30) }, "Name", Modifier.padding(top = 18.dp))
        if (same.isNotEmpty() && !ai.ebbflow.rhythm.Resolver.settles(id)) { Line("Same as", { join = !join }, Modifier.padding(top = 12.dp), go = false); if (join) Words(same.map { a.labelOf(it) }, -1, { i -> act.change("Joined") { m -> m.copy(merged = m.merged + (id to same[i])) }; act.back() }) }
        a.mine.merged.filterValues { it == id }.keys.forEach { k -> Line("${a.labelOf(k)} is joined in", { act.change("Split") { m -> m.copy(merged = m.merged - k) } }, value = "Split", go = false) }
        Line("Hide", { act.change("Hidden") { m -> m.copy(hidden = m.hidden + id) }; act.back(); }, tip = "Off the screens and the graph. Still recorded.", go = false)
    }
}
