package ai.ebbflow.ios

import ai.ebbflow.rhythm.*
import kotlinx.serialization.Serializable

/** One stream of the drawing with what stands in it. Its banks are x at each of [River.steps] heights from [from] to [to], in widths of the drawing. */
@Serializable
data class Flow(
    val id: String, val run: Run, val grain: Grain, val strength: Float, /** Above 0: this stands for so many more, and a tap brings them. */ val more: Int,
    val from: Float, val to: Float, val left: List<Float>, val right: List<Float>, val reach: Float, val name: String, /** What it does with the main thing, "−29 min". */ val value: String?, val aloud: String,
)

/** Something joined to the main thing: a [link] with a page of its own, or a [name] and in what way. */
@Serializable
data class JoinRow(val name: String, val hint: String?, val link: LinkView?)

/** Links as a list: the first [top] are one for each join, the rest are what is behind "All". */
@Serializable
data class Shelf(val top: Int, val all: List<LinkView>)

/** A thing in the graph: [kind] is the engine's own word, [hint] the person's. */
@Serializable
data class ThingRow(val key: String, val label: String, val kind: Thing, val hint: String)

/** Two things the person said to forget. They have no page any more, so they come back from the list. */
@Serializable
data class Forgot(val a: String, val b: String, val title: String)

/** The graph as one river, and everything the screen says under it. With no [main] there is nothing to draw yet. */
@Serializable
data class RiverPicture(
    val main: ThingRow?, /** The names above it, in order. */ val mains: List<ThingRow>, val things: List<ThingRow>, val months: List<String>, val month: Int, val note: String?, val aloud: String,
    val tall: Float, val top: Float, val bottom: Float, val left: List<Float>, val right: List<Float>, val streams: List<Flow>,
    /** Whether the devices behind the main thing follow a rule. */ val ruled: Boolean, val joined: List<JoinRow>, /** Links of its parts: they say much the same. */ val parts: List<LinkView>,
    val links: Shelf, /** The links that don't run through the main thing. */ val others: Shelf, val explained: List<LinkView>, val away: List<LinkView>, val forgot: List<Forgot>,
)

/** Reads one river out of a graph. The words are the ones Android uses. */
internal class RiverReader(private val a: Analysis, private val g: LifeGraph, private val sources: Boolean) {
    private val measured = g.edges.filter { it.relation == Relation.SETTLES }.map { it.b }.toSet()
    private fun row(id: String, hint: String? = null) = g.node(id)!!.let { ThingRow(id, it.label, it.kind, hint ?: thing(it.kind)) }
    private fun view(e: LifeEdge) = a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag }

    /** [month] is a place in the frames, -1 for now. [up], [down] and [side] are how often "more" was pressed there. */
    fun picture(id: String, month: Int, type: Float, up: Int, down: Int, side: Int): RiverPicture {
        val at = if (month < 0 || sources) g.frames.lastIndex else month.coerceAtMost(g.frames.lastIndex); val f = g.frames[at]; val now = at == g.frames.lastIndex
        val mains = Rivers.mains(g); val months = if (sources) emptyList() else g.frames.map { it.label }; val none = Shelf(0, emptyList())
        if (mains.isEmpty()) return RiverPicture(null, emptyList(), emptyList(), months, at, if (sources) "Nothing connected." else "Needs a week of readings.", "", 1f, 0f, 1f, emptyList(), emptyList(), emptyList(), false, emptyList(), emptyList(), none, none, emptyList(), emptyList(), emptyList())
        val main = id.takeIf { g.node(it) != null && g.node(it)?.kind != Thing.RULE } ?: mains.first()
        val r = Rivers.of(g, main, f, type, mapOf(Run.IN to up, Run.OUT to down, Run.BESIDE to side))
        val joins = Rivers.joins(g, f); val near = Rivers.joins(g, f, main).filter { it.a == main || it.b == main }; val own = near.associateBy { it.other(main) }
        val before = own.count { it.value.directed && it.value.b == main }; val after = own.count { it.value.directed && it.value.a == main }; val along = own.size - before - after; val name = g.node(main)!!.label
        val flows = r.streams.map { s ->
            val label = g.node(s.id)?.label ?: s.id; val j = own[s.id]; val e = j?.of?.first()?.takeIf { it.relation != Relation.LINK || (j.own != null && now) }
            val value = when { e == null || s.more > 0 -> null; e.relation == Relation.LINK -> view(e)?.effect; e.relation == Relation.MEASURES && e.effect > 0 && j.b in measured -> "${(e.effect * 100).toInt()}% of days"; else -> null }
            val aloud = if (s.more > 0) "${s.more} more" else listOfNotNull(label, if (j == null) null else if (!j.directed) "same day as $name" else if (j.b == main) "before $name" else "after $name", value, e?.takeIf { it.relation == Relation.LINK }?.let { Say.step(it.step ?: Step.E1) }).joinToString(", ")
            Flow(s.id, s.run, s.grain, s.strength, s.more, s.from, s.to, s.left, s.right, s.reach, label, value, aloud)
        }
        val rows = near.mapNotNull { j -> val e = j.of.first(); val o = g.node(j.other(main)) ?: return@mapNotNull null
            val l = if (e.relation == Relation.LINK && now) view(e) else null
            JoinRow(o.label, when { l != null -> null; sources && e.relation != Relation.DELIVERS -> if (j.b in measured) lead(e) else null; e.relation == Relation.LINK -> "Moved together in the three months to then"; else -> relation(e, main) }, l) }
        val shown = a.linkViews.filter { it.explainedBy == null && !it.aside }
        fun shelf(all: Boolean): Shelf { if (sources || !now) return none
            fun fits(x: String, y: String) = all || (x != main && y != main)
            val top = joins.filter { fits(it.a, it.b) }.mapNotNull { j -> j.of.firstOrNull { it.relation == Relation.LINK }?.let(::view) }.filter { it in shown }.distinct()
            return Shelf(top.size, top + shown.filter { it !in top && g.node(it.a) != null && g.node(it.b) != null && fits(it.a, it.b) }) }
        fun told(m: String) = g.node(m)!!.let { n -> if (n.kind == Thing.SOURCE) Say.count(joins.count { it.a == m && it.of.first().relation == Relation.MEASURES }, "measure") else Say.count(joins.count { it.b == m && it.of.first().relation == Relation.MEASURES }, "source") }
        return RiverPicture(
            row(main), (if (main in mains) mains else listOf(main) + mains).map { row(it, if (sources) told(it) else null) }, g.nodes.filter { it.kind != Thing.RULE }.map { row(it.id) }, months, at,
            if (r.streams.isNotEmpty()) null else if (sources) "Told by one source." else if (f.links.isEmpty()) "No links yet. They take a few weeks." else "Nothing joined to it yet.",
            listOfNotNull(name, "$before before".takeIf { before > 0 }, "$after after".takeIf { after > 0 }, "$along beside".takeIf { along > 0 }).joinToString(", "),
            r.tall, r.top, r.bottom, r.left, r.right, flows, main in measured, rows,
            if (now && !sources) near.flatMap { it.of.drop(1) }.filter { it.relation == Relation.LINK }.mapNotNull(::view) else emptyList(), shelf(true), shelf(false),
            if (sources || !now) emptyList() else a.linkViews.filter { it.explainedBy != null && !it.aside }, if (sources || !now) emptyList() else a.linkViews.filter { it.aside },
            if (sources || !now) emptyList() else a.mine.words.filter { it.say == LinkWord.Say.FORGET && it.a in a.days.keys && it.b in a.days.keys }.map { Forgot(it.a, it.b, "${a.labelOf(it.a)} and ${Say.inline(a.labelOf(it.b))}") }.distinct(),
        )
    }

    private fun lead(e: LifeEdge) = if (e.effect >= .005f) "Leads ${(e.effect * 100).toInt()}% of days" else "Compared"
    private fun thing(t: Thing) = when (t) { Thing.BEHAVIOUR -> "Habit"; Thing.SIGNAL -> "Measure"; Thing.SOURCE -> "Source"; Thing.RULE -> "Rule"; Thing.STATE -> "How you felt"; Thing.EVENT -> "Event"; Thing.CONTEXT -> "Context"; Thing.TEST -> "Test"; Thing.LINK -> "Link" }
    private fun relation(e: LifeEdge, me: String) = when (e.relation) {
        Relation.LINK -> Say.step(e.step ?: Step.E1); Relation.MEASURED_BY -> if (e.a == me) "Measured by" else "Measures"; Relation.DELIVERS -> if (e.a == me) "Passes on" else "Comes through"
        Relation.SETTLES -> if (e.a == me) "Settles" else "Settled by"; Relation.EXPLAINS -> if (e.a == me) "Covers a change in" else "May explain a change"; Relation.TRUE_ON -> "Differs at weekends"
        Relation.CHANGES -> if (e.a == me) "Changes" else "Changed by"; Relation.MEASURES -> if (e.a == me) "Watches" else "Watched by"; Relation.PART_OF -> "Part of"
    }
}
