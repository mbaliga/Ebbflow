package ai.ebbflow.touch

import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.DailyRollup
import ai.ebbflow.rhythm.DayGroup
import ai.ebbflow.rhythm.DayInPerspective
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Direction
import ai.ebbflow.rhythm.GraphEdge
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Perspective
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.Series
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceGraph
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.Span
import ai.ebbflow.rhythm.Spread
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.minusWeeks
import ai.ebbflow.rhythm.plusDays
import ai.ebbflow.rhythm.toEpochDay
import kotlin.math.abs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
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

/** Each screen as numbers, codes and names, worked out from one [Analysis]. Words are the window's. */
internal class Views(private val ledger: Ledger, val analysis: Analysis, devices: List<SourceRef>, private val zone: TimeZone) {
    private val a = analysis
    private val today = a.today
    private val mine: Mine = a.mine
    private val kinds: Map<String, DeviceKind> = devices.associate { it.deviceId to it.kind }
    private val told: Map<String, String> = devices.mapNotNull { r -> r.device?.let { r.deviceId to it } }.toMap()

    private fun shown(key: String) = (key !in Signals.SENSITIVE || key in mine.open) && !Resolver.isRaw(key)
    private fun label(key: String) = a.labelOf(key)
    private fun unit(key: String): String = Signals.kindOf(key, a.days.unit(key)).unit
    private fun say(key: String, v: Double) = Show.value(v, unit(key))

    /** `phone` stands for this phone; the window has the word. */
    private fun device(id: String): String = mine.names[id] ?: a.labels[id] ?: told[id] ?: id.substringAfter(':').replace('-', ' ').replaceFirstChar(Char::uppercase)
    private fun kind(id: String) = (kinds[id] ?: DeviceKind.UNKNOWN).name.lowercase()

    private fun ordered(keys: Collection<String>) = keys.filter(::shown).sortedWith(compareBy({ FIRST.indexOf(it).let { i -> if (i < 0) FIRST.size else i } }, { Signals.kindOf(it).category }, { label(it) }))

    private fun perspective(key: String, day: LocalDate): DayInPerspective? =
        if (day == today) a.perspectives[key] else Perspective.of(a.days, key, day)

    // The day.

    fun day(asked: LocalDate?): JsonElement {
        val day = asked ?: today
        val stands = ordered(a.selected).filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) }.mapNotNull { k -> perspective(k, day)?.let { k to it } }
        return buildJsonObject {
            put("day", day.toString()); put("isToday", day == today)
            put("weekday", DayNames.full(day)); put("date", DayNames.date(day, today))
            put("earlier", ledger.store.span()?.let { it.first < day.toEpochDay() } ?: false)
            put("marks", buildJsonArray { mine.marks.filter { it.covers(day) }.forEach { m -> addJsonObject { put("id", m.id); put("label", mine.kind(m.kind).label); m.note?.let { put("note", it) } } } })
            put("kinds", buildJsonArray { mine.allKinds().forEach { addJsonObject { put("id", it.id); put("label", it.label) } } })
            put("headline", buildJsonArray { headline(stands).forEach { add(it) } })
            put("signals", buildJsonArray { stands.forEach { (k, p) -> add(row(k, p)) } })
            put("lines", lines(day))
            put("habits", buildJsonArray { mine.habits.filter { it.active }.forEach { add(habit(it, day)) } })
        }
    }

    /** At most two things that set the day apart from days like it. */
    private fun headline(stands: List<Pair<String, DayInPerspective>>): List<JsonObject> = stands
        .filter { (k, p) -> p.sameWeekday.days.size >= 4 && k in FIRST && (a.snapshot?.baseline?.signal(k)?.comesAndGoes != true) }
        .map { (k, p) -> Triple(k, p, abs(p.below - p.above).toDouble() / p.sameWeekday.days.size) }
        .filter { (_, p, share) -> share >= 0.75 && !(p.value == 0.0 && p.below == 0 && p.above == 0) }
        .sortedByDescending { it.third }.distinctBy { family(it.first) }.take(2)
        .map { (k, p, _) -> buildJsonObject { put("key", k); put("label", label(k)); put("up", p.below > p.above); put("clock", unit(k) == "min_after_midnight"); put("time", unit(k) == "min") } }

    private fun family(key: String) = when { key.startsWith("sleep.") -> "sleep"; key.startsWith("hr") -> "heart"; Signals.kindOf(key).category == Category.DEVICE -> "phone"; key in setOf("steps", "distance", "energy.active", "flights") -> "walk"; else -> key }

    private fun row(key: String, p: DayInPerspective): JsonObject = buildJsonObject {
        put("key", key); put("label", label(key)); put("value", p.value); put("text", say(key, p.value)); put("main", key in FIRST)
        p.upToHour?.let { put("hour", it) }
        put("stand", Show.stand(p)); put("days", Show.group(p.sameWeekday))
        p.sameWeekday.spread?.let { s -> put("usual", Show.range(s.q1, s.q3, unit(key))) }
        a.resolved[key]?.get(p.day)?.let { r -> put("sure", r.certainty.name.lowercase()) }
    }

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
                    put("from", (maxOf(s.at, l.span.start) - l.span.start) / length); put("to", (minOf(s.until, l.span.end) - l.span.start) / length); put("device", s.device); put("why", s.why.name.lowercase())
                } } })
                put("others", buildJsonArray { r.others.filter { !it.copy }.forEach { o -> addJsonObject { put("device", device(o.device)); put("theirs", say(r.key, o.theirs)); put("ours", say(r.key, o.ours)) } } })
                put("hours", Show.numbers(r.hours))
            } } })
        }
    }

    // One signal.

    fun signal(key: String, asked: LocalDate?): JsonElement {
        val day = asked ?: today
        val table = a.days; val normal = a.snapshot?.baseline?.signal(key)
        val weeks = 11 downTo 0
        val hours = ledger.hours(listOf(key), day.minusWeeks(11), day).filter { it.key == key }.groupBy { Series.localDate(it) }
        val level = Signals.kindOf(key).rollup != DailyRollup.SUM
        fun hoursOf(d: LocalDate): List<Double?> {
            val by = hours[d].orEmpty().filter { it.res != ai.ebbflow.rhythm.Resolution.DAY }.groupBy { Series.localHour(it) }
            return (0..23).map { h -> by[h]?.let { r -> if (level) r.map { it.value }.average() else r.sumOf { it.value } } }
        }
        return buildJsonObject {
            put("key", key); put("label", label(key)); put("unit", unit(key)); put("day", day.toString())
            put("weekday", DayNames.full(day)); put("weekdayIndex", (day.toEpochDays() + 3).mod(7))
            perspective(key, day)?.let { p -> put("text", say(key, p.value)); put("value", p.value); put("stand", Show.stand(p)); p.upToHour?.let { put("hour", it) } }
            put("weekdays", buildJsonArray { Perspective.byWeekday(table, key, day).forEach { add(Show.group(it)) } })
            put("months", buildJsonArray { Perspective.byMonth(table, key, day).forEach { add(Show.group(it)) } })
            // The same weekday, hour by hour, week under week.
            val like = weeks.map { day.minusWeeks(it) }.map { it to hoursOf(it) }.filter { (_, h) -> h.any { it != null } }
            put("like", buildJsonArray { like.forEach { (d, h) -> addJsonObject { put("date", DayNames.date(d, today)); put("hours", Show.numbers(h)); table.days(key)[d]?.let { put("text", say(key, it)) } } } })
            val from = day.minusDays(83)
            put("strip", buildJsonArray { val own = table.days(key); for (i in 0..83) add(own[from.plusDays(i)]?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull) })
            normal?.let { n -> put("normal", buildJsonObject { put("low", n.low); put("center", n.center); put("high", n.high); put("text", Show.range(n.low, n.high, unit(key))); put("n", n.n); put("ready", n.status.name == "OK")
                n.activeDays?.takeIf { n.comesAndGoes }?.let { put("activeDays", it) } }) }
            put("scale", buildJsonObject { val v = table.days(key).subMap(day.minusDays(365), day.plusDays(1)).values; if (v.isNotEmpty()) { put("low", say(key, v.min())); put("high", say(key, v.max())) } })
            put("changes", buildJsonArray { a.snapshot?.changes.orEmpty().filter { it.key == key }.takeLast(4).reversed().forEach { add(change(it)) } })
            put("sources", buildJsonArray { a.sources.behind(key).forEach { e -> addJsonObject { put("id", e.from); put("name", device(e.from)); put("kind", kind(e.from)); put("led", e.led ?: 0.0); put("days", e.days) } } })
            put("settles", Resolver.settles(key)); put("shifts", buildJsonArray { a.days.shifts[key].orEmpty().forEach { s -> addJsonObject { put("day", DayNames.date(s.date, today)); put("from", device(s.from)); put("to", device(s.to)) } } })
            put("links", buildJsonArray { edges().filter { it.a == key || it.b == key }.forEach { add(edge(it)) } })
        }
    }

    private fun change(c: ai.ebbflow.rhythm.ChangeEvent) = buildJsonObject {
        put("key", c.key); put("label", label(c.key)); put("up", c.direction == Direction.UP); put("from", DayNames.date(LocalDate.parse(c.from), today)); put("fromDay", c.from)
        put("going", LocalDate.parse(c.until) >= today.minusDays(2)); put("before", Show.value(c.before, c.unit)); put("after", Show.value(c.after, c.unit))
    }

    // Habits.

    private fun habit(h: Habit, day: LocalDate): JsonObject {
        val days = a.days.days(h.key); val v = days[day]
        val logged = ledger.store.ofSource(Mine.ME, day.toEpochDay(), day.toEpochDay()).filter { it.key == h.key && it.isActive }.maxByOrNull { it.atMs }
        return buildJsonObject {
            put("id", h.id); put("key", h.key); put("label", mine.names[h.key] ?: h.label); put("how", h.how.name.lowercase()); put("step", h.step); h.daysAWeek?.let { put("daysAWeek", it) }
            put("value", v ?: 0.0); put("known", v != null); put("text", if (v == null) "" else if (h.key.startsWith("habit.")) Show.plain(v) else say(h.key, v)); put("stepText", Show.value(h.step, Signals.kindOf(h.key).unit))
            logged?.let { put("last", it.id) }
        }
    }

    fun habits(): JsonElement = buildJsonObject {
        val monday = today.minusDays((today.toEpochDays() + 3).mod(7))
        put("habits", buildJsonArray { mine.habits.filter { it.active }.forEach { h ->
            val days = a.days.days(h.key); val first = monday.minusDays(77)
            add(JsonObject(habit(h, today) + buildJsonObject {
                // Twelve weeks, Monday first. Null: nobody was looking.
                put("grid", Show.numbers((0..83).map { i -> first.plusDays(i).let { d -> if (d > today || d < LocalDate.parse(h.since)) null else days[d] } }))
                put("todayAt", (today.toEpochDay() - first.toEpochDay()).toInt())
                put("week", (0..6).count { (days[monday.plusDays(it)] ?: 0.0) > 0 })
                val seen = (1..28).mapNotNull { days[today.minusDays(it)] }
                put("of28", seen.count { it > 0 }); put("seen28", seen.size)
                val before = (29..56).mapNotNull { days[today.minusDays(it)] }; put("before28", before.count { it > 0 }); put("seenBefore", before.size)
            }.toMap()))
        } })
        // What can be logged without making anything up, and what the devices show already.
        put("ready", buildJsonArray { READY.filter { r -> mine.habits.none { it.active && it.key == r.first.key } }.forEach { (k, how, step) -> addJsonObject { put("key", k.key); put("label", k.label); put("how", how.name.lowercase()); put("step", step); put("sensitive", k.key in Signals.SENSITIVE) } } })
        put("ended", buildJsonArray { mine.habits.filter { !it.active }.forEach { addJsonObject { put("id", it.id); put("label", it.label) } } })
    }

    // Links and the graph.

    private fun edges(): List<GraphEdge> = a.snapshot?.graph?.edges.orEmpty().filter { e -> shown(e.a) && shown(e.b) && mine.words.none { it.about(e.a, e.b) && it.say != LinkWord.Say.REASON } }

    private fun edge(e: GraphEdge) = buildJsonObject {
        put("a", e.a); put("b", e.b); put("aLabel", label(e.a)); put("bLabel", label(e.b)); put("lag", e.lag); put("up", e.effect > 0); put("effect", e.effect); put("n", e.n)
        put("low", e.ci[0]); put("high", e.ci[1]); put("strength", (abs(e.effect) * 5).toInt().coerceIn(1, 5)); put("clock", unit(e.b) == "min_after_midnight")
        mine.words.firstOrNull { it.about(e.a, e.b) }?.reason?.let { put("reason", it.removePrefix("kind:").let { r -> if (it.startsWith("kind:")) mine.kind(r).label else label(r) }) }
    }

    fun links(): JsonElement = buildJsonObject {
        put("changes", buildJsonArray { a.snapshot?.changes.orEmpty().filter { shown(it.key) && LocalDate.parse(it.until) >= today.minusDays(60) }.sortedByDescending { it.from }.distinctBy { it.key }.forEach { add(change(it)) } })
        put("links", buildJsonArray { edges().forEach { add(edge(it)) } })
        put("aside", buildJsonArray { mine.words.forEach { w -> addJsonObject { put("a", w.a); put("b", w.b); put("aLabel", label(w.a)); put("bLabel", label(w.b)); put("say", w.say.name.lowercase()) } } })
        put("tested", a.snapshot?.graph?.tested ?: 0); put("days", a.days.keys.maxOfOrNull { a.days.days(it).size } ?: 0); put("needs", 28)
    }

    /** What the second did on days with less, a middling amount and more of the first. */
    fun link(x: String, y: String, lag: Int): JsonElement {
        val from = today.minusDays(90)
        val xs = a.days.comparable(x, today).subMap(from, today); val ys = a.days.comparable(y, today)
        val pairs = xs.entries.mapNotNull { (d, v) -> ys[d.plusDays(lag)]?.takeIf { d.plusDays(lag) < today }?.let { Triple(d, v, it) } }.sortedBy { it.second }
        val third = pairs.size / 3
        fun group(name: String, some: List<Triple<LocalDate, Double, Double>>) = JsonObject(Show.group(DayGroup(name, some.map { it.first to it.third })) + buildJsonObject {
            if (some.isNotEmpty()) { put("of", Show.range(some.first().second, some.last().second, unit(x))); Spread.of(some.map { it.third }, 1)?.let { put("middle", say(y, it.median)) } } }.toMap())
        val e = edges().firstOrNull { it.a == x && it.b == y && it.lag == lag }
        return buildJsonObject {
            put("a", x); put("b", y); put("lag", lag); put("aLabel", label(x)); put("bLabel", label(y)); e?.let { put("edge", edge(it)) }
            put("groups", buildJsonArray { if (pairs.size >= 9) { add(group("less", pairs.take(third))); add(group("middle", pairs.subList(third, pairs.size - third))); add(group("more", pairs.takeLast(third))) } })
            put("reasons", buildJsonArray { ordered(a.selected).filter { it != x && it != y && !it.startsWith(Signals.APP_MINUTES_PREFIX) }.forEach { addJsonObject { put("id", it); put("label", label(it)) } }
                mine.allKinds().filter { k -> mine.marks.any { it.kind == k.id } }.forEach { addJsonObject { put("id", "kind:" + it.id); put("label", it.label) } } })
        }
    }

    fun graph(withSources: Boolean): JsonElement {
        val g = a.snapshot?.graph
        val nodes = g?.nodes.orEmpty().filter { shown(it.id) && !it.id.startsWith(Signals.APP_MINUTES_PREFIX) }
        val ids = nodes.mapTo(LinkedHashSet()) { it.id }
        val links = edges().filter { it.a in ids && it.b in ids }
        val feeds = if (!withSources) emptyList() else a.sources.edges.filter { it.relation == SourceGraph.Relation.MEASURES }.mapNotNull { e ->
            val to = if (e.to.startsWith("decider:")) e.to.removePrefix("decider:") else e.to
            if (to in ids && e.from.startsWith("device:")) Triple(e.from, to, e.led ?: 0.0) else null
        }
        val all = ids.toList() + feeds.map { it.first }.distinct()
        val at = Layout.place(all, links.map { Triple(it.a, it.b, abs(it.effect)) } + feeds.map { Triple(it.first, it.second, 0.25) })
        return buildJsonObject {
            put("nodes", buildJsonArray {
                nodes.forEach { n -> addJsonObject { put("id", n.id); put("label", label(n.id)); put("category", n.category.name.lowercase()); put("n", n.n); put("links", links.count { it.a == n.id || it.b == n.id }); at(at.getValue(n.id)) } }
                feeds.map { it.first }.distinct().forEach { d -> addJsonObject { put("id", d); put("label", device(d)); put("category", "source"); put("n", 0); put("links", feeds.count { it.first == d }); at(at.getValue(d)) } }
            })
            put("edges", buildJsonArray { links.forEach { add(edge(it)) } })
            put("feeds", buildJsonArray { feeds.forEach { (f, t, led) -> addJsonObject { put("a", f); put("b", t); put("led", led) } } })
            put("hasSources", a.sources.nodes.any { it.kind == SourceGraph.Kind.DEVICE })
        }
    }
    private fun JsonObjectBuilder.at(p: DoubleArray) { put("x", p[0]); put("y", p[1]) }

    // Choices.

    fun signals(): JsonElement = buildJsonObject {
        val every = (a.available + mine.open).distinct().filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) || Resolver.isRaw(it) }
        put("signals", buildJsonArray { ordered(every.filter { it !in Signals.SENSITIVE }).forEach { k -> addJsonObject { put("key", k); put("label", label(k)); put("on", k in a.selected); put("days", a.days.days(k).size) } } })
        put("sensitive", buildJsonArray { Signals.SENSITIVE.sorted().forEach { k -> addJsonObject { put("key", k); put("label", label(k)); put("on", k in mine.open); put("days", a.days.days(k).size) } } })
    }

    fun sources(): JsonElement = buildJsonObject {
        val own = a.sources.nodes.filter { it.kind == SourceGraph.Kind.DEVICE }
        put("rules", Core.JSON.encodeToJsonElement(SourceRules.serializer(), a.rules)); put("defaults", Core.JSON.encodeToJsonElement(SourceRules.serializer(), SourceRules()))
        put("devices", buildJsonArray { (own.map { it.id } + kinds.keys).distinct().sortedBy { a.rules.order.indexOf(kinds[it] ?: DeviceKind.UNKNOWN) }.forEach { d -> addJsonObject {
            put("id", d); put("name", device(d)); put("kind", kind(d))
            put("measures", buildJsonArray { a.sources.edges.filter { it.from == d && it.to.startsWith("decider:") }.sortedByDescending { it.led ?: 0.0 }.forEach { e -> addJsonObject { val k = e.to.removePrefix("decider:"); put("key", k); put("label", label(k)); put("led", e.led ?: 0.0) } } })
        } } })
        // Signals that more than one device records: the ones a rule changes.
        put("shared", buildJsonArray { ordered(own.flatMap { d -> a.sources.edges.filter { it.from == d.id && it.to.startsWith("decider:") }.map { it.to.removePrefix("decider:") } }.groupingBy { it }.eachCount().filter { it.value > 1 }.keys).distinctBy(Resolver::groupKey).forEach { k -> addJsonObject {
            put("key", Resolver.groupKey(k)); put("label", label(Resolver.groupKey(k))); put("level", Signals.kindOf(k).rollup == DailyRollup.MEAN)
            put("devices", buildJsonArray { a.sources.behind(k).forEach { add(JsonPrimitive(it.from)) } })
        } } })
        put("files", buildJsonArray { a.counts.filterKeys { it != Mine.ME }.entries.sortedByDescending { it.value }.forEach { (src, n) -> addJsonObject { put("src", src); put("n", n) } } })
    }

    fun preview(rules: SourceRules): JsonElement = buildJsonObject {
        put("changes", buildJsonArray { ledger.preview(rules).filter { it.changed > 0 && shown(it.key) }.sortedByDescending { it.changed }.forEach { p -> addJsonObject { put("label", label(p.key)); put("days", p.changed); put("of", p.days); put("before", say(p.key, p.before)); put("after", say(p.key, p.after)) } } })
    }

    companion object {
        /** What comes first on the day, best known first. */
        private val FIRST = listOf("sleep.minutes", "steps", "hr.resting", "hrv.rmssd", "hrv.sdnn", "exercise.minutes", "phone.screen.minutes", "screen.minutes", "sleep.midpoint", "mood", "energy.felt")
        private val READY = listOf(Triple(Signals.WATER, HabitHow.AMOUNT, 250.0), Triple(Signals.CAFFEINE, HabitHow.AMOUNT, 80.0), Triple(Signals.READING, HabitHow.AMOUNT, 15.0), Triple(Signals.MINDFUL, HabitHow.AMOUNT, 10.0),
            Triple(Signals.ENERGY, HabitHow.SCALE, 1.0), Triple(Signals.MOOD, HabitHow.SCALE, 1.0), Triple(Signals.STRESS, HabitHow.SCALE, 1.0), Triple(Signals.ALCOHOL, HabitHow.AMOUNT, 1.0), Triple(Signals.SMOKING, HabitHow.AMOUNT, 1.0))
    }
}
