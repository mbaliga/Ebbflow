package ai.ebbflow.touch

import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.DayGroup
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.ChangeMark
import ai.ebbflow.rhythm.DayKind
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.LifeEdge
import ai.ebbflow.rhythm.Join
import ai.ebbflow.rhythm.LifeGraph
import ai.ebbflow.rhythm.River
import ai.ebbflow.rhythm.Rivers
import ai.ebbflow.rhythm.Run
import ai.ebbflow.rhythm.Step
import ai.ebbflow.rhythm.Thing
import ai.ebbflow.rhythm.Like
import ai.ebbflow.rhythm.LinkView
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.MeasureRow
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Perspective
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Relation
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.SelfTests
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceGraph
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.Span
import ai.ebbflow.rhythm.Spread
import ai.ebbflow.rhythm.Strip
import ai.ebbflow.rhythm.TestView
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.minusWeeks
import ai.ebbflow.rhythm.plusDays
import ai.ebbflow.rhythm.toEpochDay
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Each screen as numbers and short words, worked out from one [Analysis] by the engine's own views. */
internal class Views(private val ledger: Ledger, val analysis: Analysis, private val store: SqliteStore, private val zone: TimeZone, /** The graphs of this analysis: worked out once, asked for with every tap. */ private val maps: MutableMap<Boolean, LifeGraph> = HashMap()) {
    private val devices: List<SourceRef> = store.devices()
    private val a = analysis
    private val today = a.today
    private val mine: Mine = a.mine
    private val kinds: Map<String, DeviceKind> = devices.associate { it.deviceId to it.kind }
    private val told: Map<String, String> = devices.mapNotNull { r -> r.device?.let { r.deviceId to it } }.toMap()

    /** Habits kept for a signal that is off are hidden with it. */
    private val habits = mine.habits.filterNot { mine.off(it.key) }
    private fun shown(key: String) = !mine.off(key) && !Resolver.isRaw(key)
    private fun label(key: String) = a.labelOf(key)
    private fun unit(key: String): String = Signals.kindOf(key, a.days.unit(key)).unit
    private fun say(key: String, v: Double) = Say.value(key, v, unit(key))
    private val views = a.views
    private fun app(key: String) = key.startsWith(Signals.APP_MINUTES_PREFIX)

    /** `phone` stands for this phone; the window has the word. */
    private fun device(id: String): String = mine.names[id] ?: a.labels[id] ?: told[id] ?: if (id.startsWith("via:")) through(id.removePrefix("via:")) else id.substringAfter(':').replace('-', ' ').replaceFirstChar(Char::uppercase)
    /** What passed readings on: a file's app by its name, another app by the last word of its package. */
    private fun through(id: String) = THROUGH[id] ?: id.substringAfter(':').substringAfterLast('.').replaceFirstChar(Char::uppercase)
    private fun kind(id: String) = (kinds[id] ?: DeviceKind.UNKNOWN).name.lowercase()

    private fun ordered(keys: Collection<String>): List<String> { val first = views.main(); return keys.filter(::shown).sortedWith(compareBy({ first.indexOf(it).let { i -> if (i < 0) first.size else i } }, ::label)) }

    private fun like(id: String?): Like? = when { id == null -> null; id.startsWith("kind:") -> Like(Like.By.KIND, id.removePrefix("kind:")); else -> Like.By.entries.firstOrNull { it.name.lowercase() == id }?.let { Like(it) } }
    private fun id(l: Like) = l.kind?.let { "kind:$it" } ?: l.by.name.lowercase()

    // The day.

    fun day(asked: LocalDate?, alike: String?): JsonElement {
        val day = asked ?: today; val t = views.today(day, like(alike))
        return buildJsonObject {
            put("day", day.toString()); put("isToday", day == today)
            put("weekday", DayNames.full(day)); put("date", DayNames.date(day, today))
            put("earlier", ledger.store.span()?.let { it.first < day.toEpochDay() } ?: false)
            put("marks", buildJsonArray { mine.marks.filter { it.covers(day) }.forEach { m -> addJsonObject { put("id", m.id); put("label", mine.kind(m.kind).label); m.note?.let { put("note", it) } } } })
            put("kinds", buildJsonArray { mine.allKinds().forEach { addJsonObject { put("id", it.id); put("label", it.label) } } })
            put("headline", t.headline); t.upToHour?.let { put("hour", it) }
            put("likes", buildJsonArray { t.choices.forEach { addJsonObject { put("id", id(it.like)); put("label", it.label); put("days", it.days) } } }); put("like", id(t.choices[t.chosen].like))
            put("signals", buildJsonArray { t.rows.forEachIndexed { i, r -> add(row(r, i < t.first)) } })
            put("lines", lines(day))
            put("habits", buildJsonArray { habits.filter { it.active }.forEach { add(habit(it, day)) } })
            put("tests", buildJsonArray { if (day == today) a.testViews.filter { it.today != null || late(it) != null }.forEach { add(test(it)) } })
        }
    }

    private fun row(r: MeasureRow, main: Boolean) = buildJsonObject {
        put("key", r.key); put("label", r.label); put("text", r.text); r.value?.let { put("value", it) }; r.strip.at?.let { put("at", it) }; r.tag?.let { put("tag", it) }; put("main", main); put("aloud", r.aloud); put("days", strip(r.strip))
    }
    private fun strip(s: Strip) = buildJsonObject {
        put("days", buildJsonArray { s.dots.forEach { add(JsonArray(listOf(JsonPrimitive(dayOf(it.day).toString()), JsonPrimitive(it.v)))) } })
        s.box?.let { put("box", Show.numbers(listOf(it.low, it.q1, it.mid, it.q3, it.high))) }
    }

    private fun clock(ms: Long) = kotlinx.datetime.Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).let { Say.clock(it.hour * 60 + it.minute) }
    private fun lines(day: LocalDate): JsonObject {
        val l = ledger.lines(day); val length = l.span.length.toDouble()
        fun part(s: Span) = Show.numbers(listOf((s.start - l.span.start) / length, (s.end - l.span.start) / length))
        return buildJsonObject {
            put("devices", buildJsonArray { l.devices.forEach { d -> addJsonObject { put("id", d.device); put("name", device(d.device)); put("kind", d.kind.name.lowercase()); put("spans", JsonArray(d.spans.map(::part))) } } })
            put("overlaps", JsonArray(l.overlaps().map(::part)))
            put("phone", buildJsonArray { l.phone.forEach { p -> addJsonObject { put("key", p.key); put("name", label(p.key)); put("looked", p.looked); put("spans", JsonArray(p.spans.map(::part))) } } })
            put("settled", buildJsonArray { ordered(l.settled.keys).mapNotNull { l.settled[it] }.filter { it.stretches.isNotEmpty() }.forEach { r -> addJsonObject {
                put("key", r.key); put("label", label(r.key)); put("text", say(r.key, r.value)); put("sure", r.certainty.name.lowercase())
                put("stretches", buildJsonArray { r.stretches.forEach { s -> addJsonObject {
                    put("from", (maxOf(s.at, l.span.start) - l.span.start) / length); put("to", (minOf(s.until, l.span.end) - l.span.start) / length); put("at", s.at); put("until", s.until); put("when", clock(maxOf(s.at, l.span.start)) + " – " + clock(minOf(s.until, l.span.end))); put("device", s.device); put("why", Say.why(s.why))
                } } })
                put("others", buildJsonArray { r.others.filter { !it.copy }.forEach { o -> addJsonObject { put("device", device(o.device)); put("theirs", say(r.key, o.theirs)); put("ours", say(r.key, o.ours)) } } })
                put("hours", Show.numbers(r.hours))
            } } })
        }
    }

    // One signal.

    fun signal(key: String, asked: LocalDate?, alike: String?): JsonElement {
        val day = asked ?: today
        val table = a.days; val normal = a.snapshot?.baseline?.signal(key)
        val m = views.measure(key, day, like(alike)); val pick = like(alike)?.takeIf { it in views.likeness.choices(day) } ?: views.likeness.first(day)
        val near = views.likeness.days(day, pick).filter { it in table.days(key) }.takeLast(11) + day
        val hours = ledger.hours(listOf(key), near.first(), day).filter { it.key == key && it.res != ai.ebbflow.rhythm.Resolution.DAY }.groupBy { Series.localDate(it) }
        val level = Signals.kindOf(key).rollup != DailyRollup.SUM
        fun hoursOf(d: LocalDate): List<Double?> { val by = hours[d].orEmpty().groupBy { Series.localHour(it) }; return (0..23).map { h -> by[h]?.let { r -> if (level) r.map { it.value }.average() else r.sumOf { it.value } } } }
        // A day still going would look low next to whole ones, so there it is left out.
        val whole = if (day == today) day.minusDays(1) else day
        return buildJsonObject {
            put("key", key); put("label", label(key)); put("unit", unit(key)); put("day", day.toString())
            put("weekdayIndex", (day.toEpochDays() + 3).mod(7))
            put("text", m.row.text); if (whole == day) m.row.value?.let { put("value", it) }; m.row.tag?.let { put("tag", it) }
            put("like", m.like); put("among", Say.inline(m.like)); put("count", m.days.size); if (day == today && a.soFar[key] != null) put("by", Say.clock(a.hour * 60))
            put("weekdays", buildJsonArray { Perspective.byWeekday(table, key, whole).forEach { add(Show.group(it)) } })
            put("months", buildJsonArray { Perspective.byMonth(table, key, whole).forEach { add(Show.group(it)) } })
            // Days like this one, hour by hour, one under the other.
            put("days", buildJsonArray { near.map { it to hoursOf(it) }.filter { (_, h) -> h.any { it != null } }.forEach { (d, h) -> addJsonObject { put("date", DayNames.date(d, today)); put("own", d == day); put("hours", Show.numbers(h)); table.days(key)[d]?.let { put("text", say(key, it)) } } } })
            val from = day.minusDays(83); val own = table.days(key)
            put("strip", Show.numbers((0..83).map { i -> own[from.plusDays(i)]?.takeIf { from.plusDays(i) <= whole } }))
            normal?.let { n -> put("normal", buildJsonObject { put("low", n.low); put("high", n.high); put("n", n.n); put("ready", n.status.name == "OK"); m.usual?.let { put("text", it) } }) }
            put("changes", buildJsonArray { m.changes.take(4).forEach { add(change(it)) } })
            put("sources", buildJsonArray { a.sources.behind(key).forEach { e -> addJsonObject { put("id", e.from); put("name", device(e.from)); put("kind", kind(e.from)); put("led", e.led ?: 0.0); put("days", e.days) } } })
            put("settles", Resolver.settles(key)); put("shifts", buildJsonArray { a.days.shifts[key].orEmpty().forEach { s -> addJsonObject { put("day", DayNames.date(s.date, today)); put("from", device(s.from)); put("to", device(s.to)) } } })
            put("links", buildJsonArray { found().filter { it.a == key || it.b == key }.forEach { add(link(it)) } })
        }
    }

    private fun change(c: ChangeMark) = buildJsonObject { put("key", c.key); put("label", c.label); put("up", c.up); put("text", c.text); put("dates", c.dates); c.reason?.let { put("reason", it) } }

    /** Twelve weeks of the main signals over the usual range of the time, with the stretches that moved away from it. */
    fun weeks(): JsonElement = buildJsonObject {
        val w = views.weeks()
        put("signals", buildJsonArray { w.traces.filter { t -> t.days.count { it != null } >= 3 }.forEach { t -> addJsonObject {
            put("key", t.key); put("label", t.label); put("text", t.text); put("aloud", t.aloud); put("strip", Show.numbers(t.days)); put("low", Show.numbers(t.low)); put("high", Show.numbers(t.high))
            put("changes", buildJsonArray { t.changes.forEach { c -> add(JsonObject(change(c) + mapOf("at" to JsonPrimitive((c.from - w.from).coerceAtLeast(0)), "to" to JsonPrimitive(minOf(c.until, w.until) - w.from)))) } })
        } } })
        put("marks", buildJsonArray { w.marks.forEach { m -> addJsonObject { put("label", m.label); put("at", (m.from - w.from).coerceAtLeast(0)); put("to", minOf(m.until, w.until) - w.from) } } })
        put("from", DayNames.date(dayOf(w.from), today))
    }

    /** A year of one signal, a column a week, Monday on top. */
    fun year(asked: String?): JsonElement = buildJsonObject {
        val main = views.main().filterNot(::app); val keys = (main + habits.filter { it.active && it.key in a.selected && it.key !in mine.hidden && it.key in a.days.keys }.map { it.key }).distinct().filterNot(::app); val key = asked?.takeIf { it in keys } ?: keys.firstOrNull { a.days.days(it).isNotEmpty() } ?: return JsonObject(emptyMap())
        val first = today.minusDays((today.toEpochDays() + 3).mod(7)).minusWeeks(52); val days = a.days.days(key)
        val held = days.subMap(first, today.plusDays(1))
        put("key", key); put("label", label(key)); put("keys", buildJsonArray { (main.take(6) + keys.filter { it !in main } + key).distinct().forEach { addJsonObject { put("id", it); put("label", label(it)) } } })
        put("days", Show.numbers((0..370).map { i -> first.plusDays(i).let { if (it > today) null else days[it] } })); put("first", first.toString())
        val v = held.values.sorted(); if (v.isNotEmpty()) { put("low", v[(v.size * 0.05).toInt()]); put("high", v[((v.size - 1) * 0.95).toInt()]); put("lowText", say(key, v.first())); put("highText", say(key, v.last())); put("middle", say(key, ai.ebbflow.rhythm.Stats.median(v))) }
        put("months", buildJsonArray { (0..52).forEach { w -> val d = first.plusDays(w * 7L + 6); if (d.dayOfMonth <= 7) add(JsonArray(listOf(JsonPrimitive(w), JsonPrimitive(DayNames.month(d.monthNumber))))) } })
        put("marks", buildJsonArray { mine.marks.filter { (it.last ?: today) >= first }.forEach { m -> addJsonObject { put("label", mine.kind(m.kind).label); put("from", (maxOf(m.first, first).toEpochDay() - first.toEpochDay()).toInt()); put("to", ((m.last ?: today).toEpochDay() - first.toEpochDay()).toInt()); put("when", DayNames.date(m.first, today)) } } })
        put("count", held.size)
    }

    // Habits.

    /** One that is joined to another has its days there. */
    private fun daysOf(h: Habit): Map<LocalDate, Double> {
        if (h.how != HabitHow.AUTOMATIC) return a.days.days(mine.joins[h.key] ?: h.key)
        // A walk at half past seven is not any step of the day.
        return (a.days.days(h.key).keys + a.hits[h.id].orEmpty().keys).mapNotNull { d -> Habits.happened(h, a, d)?.let { d to if (it) 1.0 else 0.0 } }.toMap()
    }
    private fun habit(h: Habit, day: LocalDate): JsonObject {
        val days = daysOf(h); val v = days[day]; val one = with(Core) { mine.own(h.key) }
        val logged = ledger.store.ofSource(Mine.ME, day.toEpochDay(), day.toEpochDay()).filter { it.key in one && it.isActive }.maxByOrNull { it.atMs }
        return buildJsonObject {
            put("id", h.id); put("key", h.key); put("label", with(Core) { mine.called(h) }); put("how", h.how.name.lowercase()); put("step", h.step); h.daysAWeek?.let { put("daysAWeek", it) }
            put("value", v ?: 0.0); put("known", v != null); put("text", if (v == null || h.how == HabitHow.AUTOMATIC) "" else if (h.how == HabitHow.SCALE) Habits.scale(h.key).getOrNull(Math.round(v).toInt() - Habits.lowest(h.key)) ?: "" else say(h.key, v)); put("stepText", say(h.key, h.step))
            if (h.how == HabitHow.SCALE) { put("scale", JsonArray(Habits.scale(h.key).map(::JsonPrimitive))); put("lowest", Habits.lowest(h.key)) }
            logged?.let { put("last", it.id) }
        }
    }

    fun habitOn(id: String, day: LocalDate): JsonObject? = mine.habits.firstOrNull { it.id == id }?.let { h -> JsonObject(habit(h, day) + mapOf("date" to JsonPrimitive(Say.near(day, today)))) }
    /** The last four weeks of one habit, the newest first. */
    fun habitDays(id: String): JsonElement? = mine.habits.firstOrNull { it.id == id }?.let { buildJsonObject { put("days", buildJsonArray { (0..27).forEach { i -> val d = today.minusDays(i); add(JsonObject(habitOn(id, d)!! + mapOf("day" to JsonPrimitive(d.toString())))) } }) } }

    fun habits(): JsonElement = buildJsonObject {
        val monday = today.minusDays((today.toEpochDays() + 3).mod(7))
        put("habits", buildJsonArray { habits.filter { it.active }.forEach { h ->
            val days = daysOf(h); val first = monday.minusDays(77)
            add(JsonObject(habit(h, today) + buildJsonObject {
                // Twelve weeks, Monday first. Null: nobody was looking.
                put("grid", Show.numbers((0..83).map { i -> first.plusDays(i).let { d -> if (d > today) null else if (!h.keptOn(d) && d != today) days[d]?.takeIf { it > 0 } else days[d] } }))
                put("todayAt", (today.toEpochDay() - first.toEpochDay()).toInt())
                put("week", (0..6).count { (days[monday.plusDays(it)] ?: 0.0) > 0 })
                val seen = (1..28).mapNotNull { days[today.minusDays(it)] }
                put("of28", seen.count { it > 0 }); put("seen28", seen.size)
                val before = (29..56).mapNotNull { days[today.minusDays(it)] }; put("before28", before.count { it > 0 }); put("seenBefore", before.size)
            }.toMap()))
        } })
        val all = ledger.habits(a)
        put("found", buildJsonArray { all.found.filter { f -> habits.none { it.active && it.key == f.key && it.how != HabitHow.AUTOMATIC } }.forEach { f -> addJsonObject { put("id", f.id); put("label", f.label); put("days", Say.weekdays(f.days)); put("seen", f.seen); put("of", f.of) } } })
        put("tests", buildJsonArray { all.tests.forEach { add(test(it)) } })
        put("ready", buildJsonArray { Habits.IDEAS.filter { r -> habits.none { it.active && it.key == r.key } }.forEach { i -> addJsonObject { put("key", i.key); put("label", i.label); put("how", i.how.name.lowercase()); put("step", i.step); put("sensitive", i.key in Signals.SENSITIVE) } } })
        put("ended", buildJsonArray { habits.filter { h -> !h.active && mine.habits.none { it.active && it.key == h.key && (h.how != HabitHow.AUTOMATIC || it.id == h.id) } }.forEach { addJsonObject { put("id", it.id); put("label", with(Core) { mine.called(it) }) } } })
    }

    // Tests: one change, on days picked at random.

    private fun test(t: TestView) = buildJsonObject {
        put("id", t.id); put("title", t.title); put("result", t.result); put("verdict", t.verdict.name.lowercase()); put("plan", t.plan); put("at", t.dayNumber); put("days", t.days); put("word", t.word); put("aloud", t.aloud)
        t.today?.let { put("today", it) }; late(t)?.let { put("late", it); put("lateDay", today.minusDays(1).toString()) }; t.ready?.let { put("ready", it) }; t.did[t.dayNumber]?.let { put("did", it) }; t.effect?.let { put("effect", it) }; t.range?.let { put("range", it) }; t.kept?.let { put("kept", it) }
        if (t.with.isNotEmpty()) { val side = { l: List<ai.ebbflow.rhythm.Dot> -> Show.group(DayGroup("", l.map { dayOf(it.day) to it.v })) }; put("with", side(t.with)); put("without", side(t.without)) }
    }
    /** Yesterday, while nobody said what was done: an evening is known the next morning. */
    private fun late(t: TestView): Boolean? = (t.dayNumber - 1).takeIf { it in t.plan.indices && it !in t.did && t.verdict != ai.ebbflow.rhythm.Verdict.STOPPED }?.let { t.plan[it] == '1' }
    fun test(id: String): JsonElement? = a.testViews.firstOrNull { it.id == id }?.let(::test)

    /** What can be tried, and what it may touch. [from] and [result] come from a link the person wants to test. */
    fun ideas(from: String?, result: String?): JsonElement = buildJsonObject {
        fun named(k: String) = buildJsonObject { put("id", k); put("label", label(k)) }
        val ideas = SelfTests.ideas(a)
        put("ideas", buildJsonArray { ideas.forEach { i -> addJsonObject { put("change", i.change); i.from?.let { put("from", it) }; put("results", JsonArray((listOfNotNull(result) + i.results).distinct().filter { it != i.from }.take(7).map(::named))) } } })
        put("results", JsonArray((listOfNotNull(result) + ideas.flatMap { it.results }).distinct().filter { it != from }.take(9).map(::named))); put("lengths", JsonArray(SelfTests.LENGTHS.map(::JsonPrimitive)))
    }
    fun least(result: String, days: Int): JsonElement = buildJsonObject { SelfTests.couldNotice(a.days, result, days, today.minusDays(1))?.let { put("text", Say.size(result, it, unit(result)).drop(1)) } }

    // Links and the graph.

    /** The links that are still open: not explained by something else, and not set aside by the person. */
    private fun found(): List<LinkView> = a.linkViews.filter { it.explainedBy == null && !it.aside && shown(it.a) && shown(it.b) && it.a !in mine.hidden && it.b !in mine.hidden }

    private fun link(l: LinkView) = buildJsonObject {
        put("a", l.a); put("b", l.b); put("lag", l.lag); put("title", l.title); put("word", l.word); put("step", l.climbs.count { it.passed } - 1); put("aloud", l.aloud); l.effect?.let { put("effect", it) }; l.per?.let { put("per", it) }; l.explainedBy?.let { put("explained", it) }
    }

    fun links(): JsonObject = buildJsonObject {
        put("links", buildJsonArray { found().forEach { add(link(it)) } })
        put("explained", buildJsonArray { a.linkViews.filter { it.explainedBy != null && !it.aside && shown(it.a) && shown(it.b) }.take(4).forEach { add(link(it)) } })
        put("aside", buildJsonArray { mine.words.filter { it.say != LinkWord.Say.REASON && shown(it.a) && shown(it.b) && it.a in a.days.keys && it.b in a.days.keys }.forEach { w -> addJsonObject { put("a", w.a); put("b", w.b); put("aLabel", label(w.a)); put("bLabel", label(w.b)); put("say", w.say.name.lowercase()) } } })
        put("days", a.days.keys.maxOfOrNull { a.days.days(it).size } ?: 0); put("needs", 28)
    }

    /** A link: how big, how sure, and what the second did on days with less, a middling amount and more of the first. */
    fun link(x: String, y: String, lag: Int): JsonElement {
        val from = today.minusDays(120)
        val xs = a.days.comparable(x, today).subMap(from, today); val ys = a.days.comparable(y, today)
        val pairs = xs.entries.mapNotNull { (d, v) -> ys[d.plusDays(lag)]?.takeIf { d.plusDays(lag) < today }?.let { Triple(d, v, it) } }.sortedBy { it.second }
        val third = pairs.size / 3
        fun group(name: String, some: List<Triple<LocalDate, Double, Double>>) = JsonObject(Show.group(DayGroup(name, some.map { it.first to it.third })) + buildJsonObject {
            if (some.isNotEmpty()) { put("of", Show.range(x, some.first().second, some.last().second, unit(x))); Spread.of(some.map { it.third }, 1)?.let { put("middle", Show.fine(y, it.median, unit(y))) } } }.toMap())
        val l = a.linkViews.firstOrNull { it.a == x && it.b == y && it.lag == lag }
        return buildJsonObject {
            put("a", x); put("b", y); put("lag", lag); put("aLabel", label(x)); put("bLabel", label(y)); put("title", l?.title ?: if (lag == 0) "${label(x)} · ${label(y)}" else "${label(x)} > ${label(y)}")
            l?.let { v ->
                put("days", v.days); put("dates", v.dates); v.effect?.let { put("effect", it) }; v.per?.let { put("per", it) }; v.range?.let { put("range", it) }; v.explainedBy?.let { put("explained", it) }; v.say?.let { put("say", it.name.lowercase()) }; v.reason?.let { put("reason", it) }; v.test?.let { put("test", it) }
                put("climbs", buildJsonArray { v.climbs.forEach { c -> addJsonObject { put("label", c.label); put("passed", c.passed); put("info", c.info) } } }); put("accounted", JsonArray(v.accounted.map(::JsonPrimitive)))
            }
            put("groups", buildJsonArray { if (pairs.size >= 9) { add(group("less", pairs.take(third))); add(group("middle", pairs.subList(third, pairs.size - third))); add(group("more", pairs.takeLast(third))) } })
            put("reasons", buildJsonArray { mine.allKinds().filter { k -> mine.marks.any { it.kind == k.id } || k.id == DayKind.TRAINING.id }.forEach { addJsonObject { put("id", "kind:" + it.id); put("label", it.label) } }
                views.main().filter { it != x && it != y && !app(it) }.take(12).forEach { addJsonObject { put("id", it); put("label", label(it)) } } })
        }
    }

    /** One thing as a river: what comes first runs in, what follows runs out. The person's life, one frame a month, or where the numbers come from. */
    fun graph(withSources: Boolean, month: String?, asked: String? = null, open: Boolean = false, type: Float = 1f, page: Map<Run, Int> = emptyMap()): JsonElement {
        val g = maps.getOrPut(withSources) { if (withSources) LifeGraph.sources(a) { device(it) } else LifeGraph.of(a) }
        val frame = g.frames.firstOrNull { it.until.toString() == month } ?: g.frames.last(); val now = frame === g.frames.last()
        val first = Rivers.mains(g); val main = asked?.takeIf { g.node(it) != null } ?: first.firstOrNull(); val lit = open && main == asked
        val all = Rivers.joins(g, frame); val found = found()
        fun name(id: String) = g.node(id)?.label ?: id
        fun view(e: LifeEdge) = if (e.relation == Relation.LINK && now) found.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag } else null
        fun measures(j: Join) = j.of.first().relation == Relation.MEASURES
        return buildJsonObject {
            put("nodes", buildJsonArray { g.nodes.filter { it.kind != Thing.RULE }.forEach { n -> addJsonObject { put("id", n.id); put("label", n.label); put("kind", n.kind.name.lowercase()) } } })
            put("names", buildJsonArray { (if (main in first) first else listOfNotNull(main) + first).forEach { addJsonObject { put("id", it); put("label", name(it)) } } })
            put("months", if (withSources) JsonArray(emptyList()) else buildJsonArray { g.frames.reversed().forEach { f -> addJsonObject { put("id", if (f === g.frames.last()) "" else f.until.toString()); put("label", if (f === g.frames.last()) "Now" else f.label) } } })
            put("hasSources", a.sources.nodes.any { it.kind == SourceGraph.Kind.DEVICE }); put("anyLinks", frame.links.isNotEmpty())
            if (main == null) return@buildJsonObject
            val near = Rivers.joins(g, frame, main).filter { it.a == main || it.b == main }; val ruled = g.edges.filter { it.relation == Relation.SETTLES }.map { it.b }.toSet()
            put("main", buildJsonObject { val n = g.node(main)!!; put("id", main); put("label", n.label); put("kind", n.kind.name.lowercase()); put("ruled", main in ruled) })
            put("river", river(g, Rivers.of(g, main, frame, type, page), near, now, ruled))
            // What is joined to it, each thing once; a night's parts say the same as the night, so they wait.
            fun joined(j: Join, e: LifeEdge = j.of.first()) = view(e)?.let { buildJsonObject { put("link", link(it)) } } ?: buildJsonObject { put("label", name(j.other(main)))
                put("word", when { e.relation == Relation.LINK -> if (now) relation(e, true) else "Together in those three months"; measures(j) && withSources -> if (j.b in ruled) lead(e) else ""; else -> relation(e, e.a == main) }) }
            put("joined", buildJsonArray { if (lit || withSources) near.forEach { add(joined(it)) } }); put("parts", buildJsonArray { if (lit) near.flatMap { it.of.drop(1) }.mapNotNull(::view).forEach { add(link(it)) } })
            if (withSources) put("others", buildJsonArray { first.filter { it != main }.forEach { id -> val told = all.filter(::measures); addJsonObject { put("id", id); put("label", name(id))
                put("word", if (g.node(id)!!.kind == Thing.SOURCE) Say.count(told.count { it.a == id }, "measure") else Say.count(told.count { it.b == id }, "source")) } } })
            else if (now) { links().forEach { (k, v) -> put(k, v) }
                // Everything else, each link once: not what is listed with the main thing, nor what hangs on it.
                val told = if (lit) near.flatMap { it.of }.mapNotNull(::view).toSet() else emptySet(); fun apart(l: LinkView) = l !in told && (!lit || (l.a != main && l.b != main))
                val sure = all.mapNotNull { j -> j.of.firstNotNullOfOrNull(::view) }.filter(::apart)
                put("links", buildJsonArray { (sure + found.filter { it !in sure && apart(it) }).forEach { add(link(it)) } }); put("sure", sure.size) }
        }
    }
    private fun lead(e: LifeEdge) = if (e.effect >= .005f) "Leads ${(e.effect * 100).toInt()}% of days" else "Compared"
    /** The drawing in numbers, and what stands in it: a number only where it was found between the two themselves, and only for now. */
    private fun river(g: LifeGraph, r: River, near: List<Join>, now: Boolean, ruled: Set<String>) = buildJsonObject {
        fun banks(l: List<Float>) = JsonArray(l.map { JsonPrimitive(Math.round(it * 1e4) / 1e4) })
        val label = g.node(r.main)!!.label
        val before = near.count { it.directed && it.b == r.main }; val after = near.count { it.directed && it.a == r.main }; val along = near.size - before - after
        put("id", r.main); put("label", label); put("aloud", listOfNotNull(label, "$before before".takeIf { before > 0 }, "$after after".takeIf { after > 0 }, "$along beside".takeIf { along > 0 }).joinToString(", "))
        put("tall", r.tall); put("top", r.top); put("bottom", r.bottom); put("left", banks(r.left)); put("right", banks(r.right))
        put("streams", buildJsonArray { r.streams.forEach { s -> addJsonObject {
            put("id", s.id); put("run", s.run.name.lowercase()); put("grain", s.grain.name.lowercase()); put("strength", s.strength); put("more", s.more); put("from", s.from); put("to", s.to); put("reach", s.reach); put("left", banks(s.left)); put("right", banks(s.right))
            val j = s.join; if (j == null) { put("aloud", "${s.more} more"); return@addJsonObject }
            val e = j.of.first().takeIf { it.relation != Relation.LINK || (j.own != null && now) }; val name = g.node(s.id)?.label ?: s.id; put("label", name)
            val does = when { e == null -> null; e.relation == Relation.LINK -> a.linkViews.firstOrNull { it.a == e.a && it.b == e.b && it.lag == e.lag }?.effect; e.relation == Relation.MEASURES && e.effect > 0 && j.b in ruled -> "${(e.effect * 100).toInt()}% of days"; else -> null }
            does?.let { put("does", it) }
            put("aloud", listOfNotNull(name, if (!j.directed) "same day as $label" else if (j.b == r.main) "before $label" else "after $label", does, e?.takeIf { it.relation == Relation.LINK }?.let { Say.step(it.step ?: Step.E1) }).joinToString(", "))
        } } })
    }
    /** What joins two things, read from the first or from the second. */
    private fun relation(e: LifeEdge, first: Boolean) = when (e.relation) {
        Relation.LINK -> Say.step(e.step ?: Step.E1); Relation.MEASURED_BY -> if (first) "Measured by" else "Measures"; Relation.DELIVERS -> if (first) "Passes on" else "Comes through"
        Relation.SETTLES -> if (first) "Settles" else "Settled by"; Relation.EXPLAINS -> if (first) "Covers a change" else "May explain a change"; Relation.TRUE_ON -> "Differs at weekends"
        Relation.CHANGES -> if (first) "Changes" else "Changed by"; Relation.MEASURES -> if (first) "Watches" else "Watched by"; Relation.PART_OF -> "Part of"
    }

    // Choices.

    /** The person made something about it: a habit, a test, a word on a link. */
    private fun about(k: String) = mine.habits.any { it.key == k } || mine.tests.any { it.from == k || it.result == k } || mine.words.any { it.a == k || it.b == k }
    fun signals(): JsonElement = buildJsonObject {
        val every = (a.available + mine.open).distinct().filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) || Resolver.isRaw(it) }
        put("signals", buildJsonArray { ordered(every.filter { it !in Signals.SENSITIVE }).forEach { k -> addJsonObject { put("key", k); put("label", label(k)); put("on", k in a.selected && k !in mine.hidden); put("days", a.days.days(k).size) } } })
        put("sensitive", buildJsonArray { Signals.SENSITIVE.sorted().forEach { k -> addJsonObject { put("key", k); put("label", label(k)); put("on", k in mine.open); if (mine.off(k) && (k in a.kept || about(k))) put("kept", a.kept[k] ?: 0) } } })
    }

    /** A tick and an amount can't be one: taking the tick back would take the amount along. */
    private fun alike(a: String, b: String): Boolean { fun single(k: String) = mine.habits.firstOrNull { it.key == k && it.how != HabitHow.AUTOMATIC }?.let(Habits::single)
        val x = single(a); val y = single(b); return x == null || y == null || x == y }
    /** One signal as the person wants it: its name, what it is joined with, and whether it shows. */
    fun thing(key: String): JsonElement = buildJsonObject {
        put("key", key); put("label", label(key)); put("hidden", key in mine.hidden)
        put("same", buildJsonArray { if (!Resolver.settles(key)) a.available.filter { it != key && it !in mine.hidden && !app(it) && !Resolver.settles(it) && unit(it) == unit(key) && (it in Signals.SENSITIVE) == (key in Signals.SENSITIVE) && alike(it, key) }.sortedBy(::label).forEach { addJsonObject { put("id", it); put("label", label(it)) } } })
        put("joined", buildJsonArray { mine.merged.filterValues { it == key }.keys.filterNot(mine::off).forEach { addJsonObject { put("id", it); put("label", label(it)) } } })
    }

    fun sources(): JsonElement = buildJsonObject {
        val own = a.sources.nodes.filter { it.kind == SourceGraph.Kind.DEVICE }
        put("rules", Core.JSON.encodeToJsonElement(SourceRules.serializer(), a.rules)); put("defaults", Core.JSON.encodeToJsonElement(SourceRules.serializer(), SourceRules()))
        put("devices", buildJsonArray { (own.map { it.id } + kinds.keys).distinct().sortedBy { a.rules.order.indexOf(kinds[it] ?: DeviceKind.UNKNOWN) }.forEach { d -> addJsonObject {
            put("id", d); put("name", device(d)); put("kind", kind(d))
            put("measures", buildJsonArray { a.sources.edges.filter { it.from == d && it.to.startsWith("decider:") }.sortedByDescending { it.led ?: 0.0 }.forEach { e -> addJsonObject { val k = e.to.removePrefix("decider:"); put("key", k); put("label", label(k)); put("led", e.led ?: 0.0) } } })
        } } })
        // Signals that more than one device records: the ones a rule changes.
        // And those with a rule of their own: what was left out by it can be used again.
        fun outBy(k: String) = a.rules.measure(k).leftOut.filter { it in kinds }
        val many = own.flatMap { d -> a.sources.edges.filter { it.from == d.id && it.to.startsWith("decider:") }.map { it.to.removePrefix("decider:") } }.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
        put("shared", buildJsonArray { ordered(many + a.rules.measures.keys.filter { outBy(it).isNotEmpty() }).distinctBy(Resolver::groupKey).forEach { k -> addJsonObject {
            put("key", Resolver.groupKey(k)); put("label", label(Resolver.groupKey(k))); put("level", Signals.kindOf(k).rollup != DailyRollup.SUM && Resolver.ruleOf(k).let { it == ai.ebbflow.rhythm.Rule.ONE_SENSOR || it == ai.ebbflow.rhythm.Rule.WHOLE_DAY })
            put("devices", buildJsonArray { (a.sources.behind(k).map { it.from } + outBy(k)).distinct().forEach { add(JsonPrimitive(it)) } })
        } } })
        put("files", buildJsonArray { a.counts.filterKeys { it != Mine.ME }.entries.sortedByDescending { it.value }.forEach { (src, n) -> addJsonObject { put("src", src); put("n", n) } } })
        put("out", buildJsonArray { (store.takenOut().let { if (store.text(Core.NO_STEPS) == null || Core.STEPS_SRC in it) it else it + (Core.STEPS_SRC to 0L) }).forEach { (src, n) -> addJsonObject { put("src", src); put("n", n) } } })
    }

    fun preview(rules: SourceRules): JsonElement = buildJsonObject {
        put("changes", buildJsonArray { ledger.preview(rules).filter { it.changed > 0 && shown(it.key) }.sortedByDescending { it.changed }.forEach { p -> addJsonObject { put("label", label(p.key)); put("days", p.changed); put("of", p.days); put("before", say(p.key, p.before)); put("after", say(p.key, p.after)) } } })
    }

    private companion object {
        val THROUGH = mapOf(Mine.ME to "By hand", "sample:ebbflow" to "Sample", "sample.app" to "Sample app", "import:table" to "CSV", "import:phone-steps" to "Step counter", "import:phone" to "Phone", "import:phone-looks" to "Phone", "import:usage" to "App use",
            "import:healthconnect" to "Health Connect", "import:healthkit" to "Apple Health", "import:samsunghealth" to "Samsung Health")
    }
}
