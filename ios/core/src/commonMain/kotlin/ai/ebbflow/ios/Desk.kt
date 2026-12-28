package ai.ebbflow.ios

import ai.ebbflow.rhythm.*
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** Readings on their way from Apple Health into the record. */
class Batch {
    internal val rows = ArrayList<Observation>()
    internal val names = HashMap<String, String>()
    internal val spans = ArrayList<Span>()
    private var night: SleepSession? = null
    /** Also closes the night that is still being filled. */
    val size: Int get() { end(); return rows.size }

    /** [until] is 0 for a moment. [device] is empty when Health does not say. [span]: `sample`, `session` or `day`. */
    fun reading(key: String, at: Long, until: Long, value: Double, unit: String, span: String, app: String, appName: String, device: String, kind: String, zone: String, algo: String) {
        val ref = ref(app, appName, device, kind)
        rows += Observation.of(key, at, value, unit, Resolution.valueOf(span.uppercase()), SRC, zone, untilMs = until.takeIf { it > 0 }, device = ref.device,
            privacy = if (key in Signals.SENSITIVE) PrivacyClass.MEDICAL else PrivacyClass.PRIVATE, algo = algo, app = app, deviceKind = ref.kind)
    }

    /** Begins a night; the stages that follow belong to it. */
    fun night(from: Long, until: Long, app: String, appName: String, device: String, kind: String, zone: String) { end(); night = SleepSession(Span(from, until), ref(app, appName, device, kind), zone) }
    fun stage(from: Long, until: Long, stage: String) { night = night?.let { it.copy(stages = it.stages + (Span(from, until) to SleepStage.valueOf(stage.uppercase()))) } }
    internal fun end() { night?.let { rows += Nights.rows(it, SRC, "hk-sleep/1") }; night = null }

    fun span(from: Long, until: Long) { if (until > from) spans += Span(from, until) }

    private fun ref(app: String, appName: String, device: String, kind: String): SourceRef {
        val ref = SourceRef(app, device.ifEmpty { null }, DeviceKind.entries.firstOrNull { it.name.equals(kind, ignoreCase = true) } ?: DeviceKind.UNKNOWN)
        if (device.isNotEmpty()) names[ref.deviceId] = device
        if (appName.isNotEmpty()) names[SourceGraph.appNode(app)] = appName
        return ref
    }

    companion object {
        const val SRC = "import:healthkit"
        internal const val QUARTER = "hk-15min"
    }
}

/**
 * The shared engine as the iPhone app uses it: one record, plain calls, and answers as JSON that Swift reads
 * into its own values. Nothing is worked out here that the engine works out. Calls block and come one at a time.
 */
class Desk internal constructor(private val store: SqlStore, val sample: Boolean, private val version: String, private val zone: () -> TimeZone, private val clock: () -> Instant) {
    private var ledger = Ledger(store, version, zone, clock)
    private var held: Pair<String, Analysis>? = null
    private var back: (() -> Unit)? = null

    /** How long the made-up days took, for the tests. */
    var took = ""; private set

    private fun ms() = clock().toEpochMilliseconds()
    private fun a(): Analysis {
        val hour = localTime(ms(), zone()).let { "${it.date} ${it.hour}" }
        held?.let { if (it.first == hour) return it.second }
        return ledger.analyse(keep = !halfway).also { held = hour to it }
    }
    private fun touched() { held = null; graphs = null }

    /** True halfway through a first import: what is worked out then is shown, but no normal made of two days is put on record. */
    var halfway = false
        set(value) { field = value; touched() }

    internal fun fill() {
        val a = ms(); val s = SampleRecord.generate(160, ledger.today(), zone(), until = a); val b = ms()
        // An iPhone shows no app what the phone itself was used for, so the made-up person has none of it here.
        ledger.mine = s.mine; ledger.add(s.observations.filter { o -> FOREIGN.none { o.key.startsWith(it) } }, s.labels + mapOf(SourceGraph.appNode("sample.app") to "Sample app", SourceGraph.appNode(SampleRecord.SRC) to "By hand")); val c = ms(); ledger.settleChanged()
        took = "made in ${b - a} ms, kept in ${c - b}, settled in ${ms() - c}"
    }

    /** Something the person did could not be written down, most likely because the phone is full. */
    private var missed = false
    fun takeMissed(): Boolean = missed.also { missed = false }
    /** An exception that leaves for Swift ends the app, so what the person asks for either happens or is [missed]. */
    private inline fun safely(crossinline work: () -> Unit) { try { whole { work() } } catch (e: Exception) { missed = true } }
    /** All of it or nothing, also of what the engine remembers: after a failure it is asked of the file again. */
    private inline fun <T> whole(crossinline work: () -> T): T = try { store.together { work() } } catch (e: Exception) { ledger = Ledger(store, version, zone, clock); back = null; touched(); throw e }

    // Coming in. These fail when the phone is full: then nothing is marked as read.

    /**
     * All Health has between [from] and [until] of the keys [owns] names: a whole key, or the start of one that ends in a dot.
     * [coarse] is true for days long ago that are read as quarter hours: a day that has readings one by one keeps those, or it would count twice.
     */
    @Throws(Exception::class)
    fun follow(batch: Batch, from: Long, until: Long, owns: String, coarse: Boolean) {
        batch.end(); val z = zone()
        fun mine(key: String) = if (owns.endsWith(".")) key.startsWith(owns) else key == owns
        val single = if (!coarse) emptyList() else store.ofSource(Batch.SRC, localDay(from, z).toEpochDay(), localDay(until, z).toEpochDay()).filter { it.isActive && mine(it.key) }
            .groupBy { Series.localDate(it) }.filterValues { d -> d.none { it.algo?.startsWith(Batch.QUARTER) == true } }.flatMap { it.value }
        val days = single.mapTo(HashSet()) { Series.localDate(it) }
        ledger.follow(Batch.SRC, from, until, batch.rows.filter { Series.localDate(it) !in days } + single, ::mine)
        ledger.add(emptyList(), batch.names)
        touched()
    }

    /** Stretches with a Focus on, whole hours only: the hour that is going on is written once it is over. */
    @Throws(Exception::class)
    fun focus(batch: Batch, from: Long) {
        if (PhoneStates.SRC in stopped) return
        // The hours of the clock on the wall, which in India begin at half past.
        val z = zone(); val now = ms(); val to = localTime(now, z).let { now - (it.minute * 60 + it.second) * 1000L - now % 1000 }; if (to <= from) return
        val key = Signals.PHONE_DND.key
        ledger.follow(PhoneStates.SRC, from, to, PhoneStates.spans(Signals.PHONE_DND, batch.spans, from, to, z.id)) { it == key }
        ledger.add(emptyList(), mapOf(key to "Focus"))
        ledger.cover(PhoneStates.SRC, localDay(from, z), localDay(to - 1, z)); ledger.readUntil(PhoneStates.SRC, to); touched()
    }

    /** Every kind that is on was read from Health up to now, so what is missing until now is not there. */
    @Throws(Exception::class)
    fun readUntilNow() { whole { ledger.readUntil(Batch.SRC, ms(), body = true) }; touched() }

    @Throws(Exception::class)
    fun settle() { whole { ledger.settleChanged() }; touched(); if (note(WIPE) != null) wipe() }

    /** Small notes the app keeps with the record, such as how far each kind of Health reading was read. */
    fun note(name: String): String? = store.text("ios.$name")
    @Throws(Exception::class)
    fun keep(name: String, text: String?) = store.putText("ios.$name", text)

    // Going out: the engine's own views.

    /** [like] is the place in the list of choices, or -1 for the engine's own pick. */
    fun today(day: Long, like: Int): String {
        val v = a().views; val d = if (day == 0L) a().today else dayOf(day)
        return json(TodayView.serializer(), v.today(d, v.likeness.choices(d).getOrNull(like)).copy(sample = sample))
    }
    fun measure(key: String, day: Long, like: Int): String { val v = a().views; val d = if (day == 0L) a().today else dayOf(day); return json(MeasureView.serializer(), v.measure(key, d, v.likeness.choices(d).getOrNull(like))) }
    fun weeks(): String = json(WeeksView.serializer(), a().views.weeks())
    /** [weekday] 1 to 7 keeps that day of the week only; 0 keeps all. */
    fun year(key: String, weekday: Int): String = json(YearView.serializer(), a().views.year(key, if (weekday in 1..7) DayOfWeek(weekday) else null))
    /** The week [back] weeks ago. */
    fun habits(back: Int): String {
        val a = a(); val v = ledger.habits(a); val monday = dayOf(v.week).plusDays(-7 * back)
        val asks = a.mine.shownTests().filter { it.stopped == null }.flatMap { t -> listOfNotNull(
            t.number(a.today.minusDays(1))?.takeIf { it !in t.did }?.let { Ask(t.id, a.today.toEpochDay() - 1, true, t.plan[it] == '1', null) },
            t.number(a.today)?.let { Ask(t.id, a.today.toEpochDay(), false, t.plan[it] == '1', t.did[it]) }) }
        return json(HabitsPicture.serializer(), HabitsPicture(monday.toEpochDay(), if (back == 0) v.today else -1, Say.days(monday, monday.plusDays(6), a.today),
            if (back == 0) v.rows else HabitsView.week(a, monday), v.found, v.tests, v.ideas, v.checkin, a.mine.habits.filter { it.remind }.map { it.id }, asks))
    }
    /** The graphs of an analysis, so that a tap in the river makes none anew. */
    private var graphs: Pair<Analysis, MutableMap<Boolean, LifeGraph>>? = null
    /** The graph as one river, for the thing [id], or the one joined to most when that is empty or gone. See [RiverReader.picture]. */
    fun river(sources: Boolean, id: String, month: Int, type: Float, up: Int, down: Int, side: Int): String {
        val a = a(); val own = graphs?.takeIf { it.first === a } ?: (a to mutableMapOf<Boolean, LifeGraph>()).also { graphs = it }
        val g = own.second.getOrPut(sources) { if (sources) LifeGraph.sources(a, ::nameOf) else LifeGraph.of(a) }
        return json(RiverPicture.serializer(), RiverReader(a, g, sources).picture(id, month, type, up, down, side))
    }
    fun links(): String = json(kotlinx.serialization.builtins.ListSerializer(LinkView.serializer()), a().linkViews.filter { it.explainedBy == null && !it.aside })
    /** Links the person put away, or gave a reason for: each can come back. */
    fun aside(): String = json(kotlinx.serialization.builtins.ListSerializer(LinkView.serializer()), a().linkViews.filter { it.aside || it.reason != null })
    fun mainKeys(): String = json(kotlinx.serialization.builtins.ListSerializer(Name.serializer()), a().views.main().map { Name(it, a().labelOf(it)) })
    /** Signals that stay out of sight outside the app: the sensitive ones, and what they were joined into. */
    val inside: List<String> get() = (Signals.SENSITIVE + ledger.mine.mixed).toList()
    /** The sensitive signals the person turned on. */
    fun opened(): List<String> = ledger.mine.open.toList()
    val empty: Boolean get() = store.span() == null

    // What only the iPhone's screens need.

    private fun nameOf(id: String): String = a().mine.names[id] ?: a().labels[id] ?: id.substringAfter(':').substringAfterLast('.').replace('-', ' ').replaceFirstChar(Char::uppercase)
    private fun deviceNodes() = a().sources.nodes.filter { it.kind == SourceGraph.Kind.DEVICE }
        .sortedWith(compareBy({ SourceRules.DEFAULT_ORDER.indexOf(it.deviceKind ?: DeviceKind.UNKNOWN) }, { it.id })).map { it.id to (it.deviceKind ?: DeviceKind.UNKNOWN) }
    private fun texture(id: String?) = deviceNodes().indexOfFirst { it.first == id }.coerceAtLeast(0)

    /** The day as lines: who was recording, who was believed for [key], and what the phone was doing. */
    fun day(day: Long, key: String): String {
        val a = a(); val d = if (day == 0L) a.today else dayOf(day); val z = zone(); val span = d.span(z)
        val told = ledger.settledOn(d).map { it.key }.filter { it in a.available && Resolver.settles(it) && !it.startsWith("sleep.") || it == "sleep.minutes" }.distinct()
        val k = key.takeIf { it in a.available } ?: DAY_KEYS.firstOrNull { it in told } ?: told.firstOrNull() ?: key
        val keys = DAY_KEYS.filter { it in told || it == k } + (told + k).distinct().filter { it !in DAY_KEYS }.sorted()
        val lines = ledger.lines(d, k); val r = lines.settled[k]; val sum = Signals.kindOf(k).rollup == DailyRollup.SUM
        fun hours(ms: Long) = (ms - span.start) / HOUR.toDouble()
        val devices = lines.devices.map { l -> texture(l.device).let { t -> Lane(l.device, nameOf(l.device), t, l.spans.map { Piece(hours(it.start), hours(it.end), t) }) } }
        val settled = r?.takeIf { it.stretches.isNotEmpty() }?.let { v ->
            Lane(k, a.labelOf(k), 0, v.stretches.filter { it.until > span.start && it.at < span.end }.map { s ->
                val f = maxOf(s.at, span.start); val u = minOf(s.until, span.end); Piece(hours(f), hours(u), texture(s.device), nameOf(s.device), Say.why(s.why), s.at, s.until) })
        }
        val phone = lines.phone.map { l -> Lane(l.key, a.labelOf(l.key), 4, l.spans.map { Piece(hours(it.start), hours(it.end), 4) }, l.looked) }
        val h = a.hoursOf(k, d).let { own -> if (own.any { it != null }) own else r?.hours.orEmpty() }; val top = h.filterNotNull().maxOrNull() ?: 0.0
        val low = if (sum) 0.0 else (h.filterNotNull().minOrNull() ?: 0.0).let { it - (top - it) * 0.2 }
        val parts = r?.let { v -> v.parts.map { Part(nameOf(it.device), texture(it.device), Say.value(k, it.value, v.unit), true) } +
            v.others.map { Part(nameOf(it.device), texture(it.device), Say.value(k, it.theirs, v.unit), false, it.copy) } }.orEmpty()
        val text = r?.let { Say.value(k, it.value, it.unit) } ?: "–"
        return json(DayPicture.serializer(), DayPicture(d.toEpochDay(), Say.near(d, a.today), hours(span.end), if (d == a.today) hours(ms()) else null, k, keys.map { Name(it, a.labelOf(it)) },
            devices, settled, phone, h.map { v -> v?.let { if (top > low) (it - low) / (top - low) else 0.0 } }, text, parts, r?.takeIf { it.others.isNotEmpty() }?.let { Say.certainty(it.certainty) }, lines.overlaps().isNotEmpty(),
            "${a.labelOf(k)}, ${r?.let { Say.aloud(k, it.value, it.unit) } ?: "no reading"}, ${Say.count(devices.size, "device")}"))
    }

    fun link(x: String, y: String, lag: Int): String? {
        val a = a(); val v = a.linkViews.firstOrNull { it.a == x && it.b == y && it.lag == lag } ?: return null
        val dx = a.days.comparable(x); val dy = a.days.comparable(y)
        val dots = dx.entries.mapNotNull { (d, p) -> dy[d.plusDays(lag)]?.let { Pair2(p, it) } }.takeLast(LinkStudy.DAYS_E2)
        val idea = SelfTests.ideas(a).firstOrNull { it.from == x && y in it.results }
        return json(LinkPicture.serializer(), LinkPicture(v, dots, a.labelOf(x), a.labelOf(y), v.test == null && v.step >= Step.E1, idea?.change))
    }

    private val stopped: Set<String> get() = store.text(STOPPED)?.split('\n')?.filterTo(HashSet()) { it.isNotEmpty() }.orEmpty()
    private fun stopped(all: Set<String>) = store.putText(STOPPED, all.sorted().joinToString("\n").ifEmpty { null })
    private fun sourceName(src: String) = when (src) {
        Batch.SRC -> "Health"; "import:healthconnect" -> "Health Connect"; PhoneStates.SRC -> if (sample) "Phone" else "Focus"; "import:usage", "import:usage-daily" -> "Phone use"; PhoneStates.SRC_LOOKS -> "Phone state"; SampleRecord.SRC -> "Sample"
        else -> a().labels[SourceGraph.appNode(src.substringAfter(':'))] ?: src.substringAfter(':').substringAfterLast('.').replaceFirstChar(Char::uppercase)
    }
    private fun sources(): List<SourceRow> { val off = stopped; val n = a().counts
        return (n.keys + off).filter { it != Mine.ME }.map { SourceRow(it, sourceName(it), Say.count((n[it] ?: 0L).toInt(), "reading"), it in off) }.sortedBy { it.name } }

    fun settings(): String {
        val a = a(); val r = a.rules; val measures = a.selected.filter { Resolver.settles(it) && (!it.startsWith("sleep.") || it == "sleep.minutes") && a.sources.behind(it).size > 1 }.sorted()
        val base = a.snapshot?.baseline
        return json(SettingsPicture.serializer(), SettingsPicture(
            devices(null), r.main, r.order.map { Name(it.name.lowercase(), Say.kind(it)) }.distinctBy { it.label }, r.activities, measures.map { Name(it, a.labelOf(it)) }, measures.filterNot(r::isDefaultFor),
            (a.available + Signals.SENSITIVE).distinct().filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) }
                .map { SignalRow(it, a.labelOf(it), Signals.kindOf(it).category.name.lowercase(), if (it in Signals.SENSITIVE) !a.mine.off(it) else it in a.selected, it in Signals.SENSITIVE, it in a.mine.hidden, a.kept[it]?.let { n -> Say.count(n, "day") }) }.sortedBy { it.label },
            base?.let { b -> NormalPicture(Say.days(LocalDate.parse(b.window.from), LocalDate.parse(b.window.until), a.today),
                b.signals.filter { it.status == NormalStatus.OK }.map { NormalRow(it.key, a.labelOf(it.key), listOf(it.low, it.high).map { v ->
                    // Steps with a name have no name in between.
                    Say.value(it.key, if (Habits.IDEAS.any { i -> i.key == it.key && i.how == HabitHow.SCALE }) kotlin.math.round(v) else v, it.unit)
                }.distinct().joinToString(" to ")) }) },
            a.readings, store.span()?.let { Say.day(dayOf(it.first), a.today) }, a.mine.latitude, a.mine.checkin.on, a.mine.checkin.at, sources(),
        ))
    }

    /** The devices, those of one signal in the order they are believed when [key] is set. */
    private fun devices(key: String?): List<DeviceRow> {
        val a = a(); val nodes = deviceNodes()
        fun row(id: String, used: Int, of: Int) = nodes.indexOfFirst { it.first == id }.let { i ->
            DeviceRow(id, nameOf(id), Say.kind(nodes.getOrNull(i)?.second ?: DeviceKind.UNKNOWN), i.coerceAtLeast(0), used, of, a.rules.isMain(id), id in a.rules.leftOut || (key != null && id in a.rules.measure(key).leftOut)) }
        if (key == null) return nodes.map { (id, _) -> row(id, a.sources.edges.filter { it.from == id }.maxOfOrNull { it.used ?: it.days } ?: 0, 90) }
        val days = a.sources.edges.firstOrNull { it.from == SourceGraph.deciderOf(key) }?.days ?: 0
        val edges = a.sources.behind(key).associateBy { it.from }; val rule = a.rules.measure(key)
        fun at(i: Int) = if (i < 0) Int.MAX_VALUE else i
        return nodes.filter { it.first in edges }.sortedWith(compareBy({ (id, kind) -> at(rule.first.indexOfFirst { it == id || it == kind.name.lowercase() }) }, { a.rules.order.indexOf(it.second) }, { if (a.rules.isMain(it.first)) 0 else 1 }, { -(edges[it.first]?.days ?: 0) }))
            .map { (id, _) -> row(id, edges.getValue(id).days, days) }
    }

    fun rule(key: String): String {
        val a = a(); val r = a.resolved[key]?.values?.lastOrNull()?.rule
        return json(RulePicture.serializer(), RulePicture(key, a.labelOf(key), devices(key), a.rules.measure(key).overlap.name.lowercase(), Signals.kindOf(key).rollup != DailyRollup.SUM && Resolver.ruleOf(key).let { it == Rule.ONE_SENSOR || it == Rule.WHOLE_DAY }, !a.rules.isDefaultFor(key), r?.let(Say::rule).orEmpty()))
    }

    fun plan(): String {
        val a = a()
        return json(TestPlan.serializer(), TestPlan(SelfTests.ideas(a).map { i -> Idea(i.change, i.from, results(i.results)) } , SelfTests.LENGTHS))
    }
    /** Results a change of the person's own can be tested on. */
    fun resultsFor(key: String): String = json(kotlinx.serialization.builtins.ListSerializer(Result.serializer()), results(if (key.isEmpty()) a().views.main().filter { a().days.days(it).size >= 14 } else listOf(key)))
    private fun results(keys: List<String>) = keys.map { k -> Result(k, a().labelOf(k), SelfTests.lag(k), SelfTests.LENGTHS.map { n -> SelfTests.couldNotice(a().days, k, n, a().today.minusDays(1))?.let { Say.size(k, it).drop(1) } }) }
    fun refuses(change: String): Boolean = SelfTests.refuses(change)

    /** The next two weeks of reminders, so the phone can hold them while the app is closed. */
    fun reminders(): String {
        val m = ledger.mine; if (!m.checkin.on && m.habits.none { it.remind } && m.shownTests().none { it.remind != null }) return "[]"
        val a = a(); return json(kotlinx.serialization.builtins.ListSerializer(Reminder.serializer()), Nudges.ahead(m, ms(), zone(), 14) { h, d -> Habits.happened(h, a, dayOf(d)) == true }.map { Reminder(it.key, it.title, it.atMs) })
    }

    // The person's say. Each can be undone once, until the next one.

    fun undo() = safely { back?.invoke(); back = null; touched() }
    private fun change(by: (Mine) -> Mine) = safely { val was = ledger.change(by); back = { ledger.mine = was }; touched() }
    private fun rules(by: (SourceRules) -> SourceRules) = safely { val was = ledger.rules; ledger.rules = by(was); back = { ledger.rules = was }; touched() }
    private fun id() = hex(randomId(), 6)

    /**
     * One tap in a widget, a control or Siri, which may have waited there: it keeps the moment it was made and goes to the day it was then.
     * Nothing is written for a habit that has ended or is off since, nor where a tap says too little.
     */
    @Throws(Exception::class)
    fun tap(key: String, value: Double, at: Long) {
        val h = ledger.mine.habits.lastOrNull { it.key == key && it.active } ?: return; val z = zone(); val day = localDay(at, z)
        if (ledger.mine.off(key) || Habits.typed(key) || h.how != HabitHow.AMOUNT && h.how != HabitHow.DONE || h.how == HabitHow.DONE && ledger.logged(h, day).isNotEmpty()) return
        Habits.declare(ledger.mine); val o = Habits.reading(h, day, value, at, z)
        // Read back from the phone's own folder, the same tap can come twice. A tick that was cleared can be set again.
        if (Habits.single(h)) store.replace(listOf(o)) else store.insert(listOf(o)); touched()
    }

    /** Writes a habit down for the day it was pressed on. */
    fun log(id: String, day: Long, value: Double) = safely {
        val h = habit(id) ?: return@safely; val was = ledger.logged(h, dayOf(day)); val o = ledger.log(h, dayOf(day), value)
        back = { store.withdraw(listOf(o.id), ms(), Reconcile.BY_PERSON); ledger.unretract(if (Habits.single(h)) was else was.filter { it.id == o.id }) }; touched()
    }
    /** Takes back everything written for a habit on a day. */
    fun unlog(id: String, day: Long) = safely { val h = habit(id) ?: return@safely; val rows = ledger.unlog(h, dayOf(day)); back = { ledger.unretract(rows) }; touched() }

    private fun habit(id: String) = ledger.mine.habits.firstOrNull { it.id == id }
    /** The same thing kept on two phones, or taken up again, is one habit: so its id says what it is. */
    fun keepIdea(key: String) { val i = Habits.IDEAS.firstOrNull { it.key == key } ?: return; change { m -> m.adding(Habit("h-" + key.filter(Char::isLetterOrDigit), i.key, i.label, i.how, i.step, since = ledger.today().toString())) } }
    /** [how] is `done`, `amount` or `scale`. One that was ended and is named again goes on with its past. */
    fun addHabit(label: String, how: String) = change { m ->
        val l = label.trim().take(40); val h = HabitHow.valueOf(how.uppercase()); val today = ledger.today().toString()
        val was = m.habits.firstOrNull { !it.active && it.label.equals(l, true) && it.how == h }
        m.adding(was?.copy(ended = null, since = today) ?: Habits.keyFor(l, m.habits.map { it.key }.toSet()).let { k -> Habit("own-" + k.removePrefix(Habits.PREFIX), k, l, h, since = today) })
    }
    fun keepFound(id: String) { val f = ledger.findHabits(a()).firstOrNull { it.id == id } ?: return; change { m -> m.adding(Habit("found-" + f.id.filter(Char::isLetterOrDigit), f.key, f.label, HabitHow.AUTOMATIC, daysAWeek = f.days.size, at = f.at, found = true, since = ledger.today().toString())) } }
    fun notHabit(id: String) = change { it.copy(notHabits = it.notHabits + id) }
    /** [goal] 0 and [at] -1 mean none. */
    fun editHabit(id: String, label: String, goal: Int, at: Int, remind: Boolean, step: Double) = change { m -> m.copy(habits = m.habits.map { h -> if (h.id != id) h else h.copy(label = label.trim().ifEmpty { h.label }, daysAWeek = goal.takeIf { it > 0 }, at = at.takeIf { it >= 0 }, remind = remind && at >= 0, step = if (step > 0) step else h.step) }, names = m.habits.firstOrNull { it.id == id && it.key in m.names && label.isNotBlank() }?.let { m.names + (it.key to label.trim()) } ?: m.names) }
    fun endHabit(id: String) = change { m -> m.copy(habits = m.habits.map { if (it.id == id) it.copy(ended = ledger.today().toString()) else it }) }
    fun checkin(on: Boolean, at: Int) = change { it.copy(checkin = Checkin(on, at)) }

    /** Marks [day] as a [kind] of day, or takes that mark away again. A mark that spans more days is only cut short. */
    fun mark(day: Long, kind: String) = change { m ->
        val d = dayOf(day); val here = m.marks.filter { it.kind == kind && it.covers(d) }
        if (here.isEmpty()) m.copy(marks = m.marks + Mark(id(), kind, d.toString(), d.toString()))
        else m.copy(marks = m.marks - here.toSet() + here.flatMap { k -> listOfNotNull(k.takeIf { it.first < d }?.copy(until = d.minusDays(1).toString()), k.takeIf { it.last == null || it.last!! > d }?.copy(id = id(), from = d.plusDays(1).toString())) })
    }
    fun span(kind: String, from: Long, until: Long, note: String) = change { it.copy(marks = it.marks + Mark(id(), kind, dayOf(from).toString(), dayOf(until).toString(), note.trim().ifEmpty { null })) }

    /** Another word for days that were named, or none any more when [kind] is null. */
    fun remark(mark: String, kind: String?) = change { m -> m.copy(marks = m.marks.mapNotNull { if (it.id != mark) it else kind?.let { k -> it.copy(kind = k) } }) }

    /** [say]: `no`, `reason`, `forget`, or empty to take the word back. [reason]: a signal key or `kind:<id>`. */
    fun word(x: String, y: String, say: String, reason: String?) = change { m ->
        val rest = m.words.filterNot { it.about(x, y) && (say != "reason" || it.reason == reason) }
        m.copy(words = when (say) { "no" -> rest + LinkWord(x, y, LinkWord.Say.NO); "forget" -> rest + LinkWord(x, y, LinkWord.Say.FORGET); "reason" -> rest + LinkWord(x, y, LinkWord.Say.REASON, reason); else -> rest })
    }
    fun rename(id: String, name: String) = change { m -> m.copy(names = if (name.isBlank()) m.names - id else m.names + (id to name.trim().take(60)), habits = m.habits.map { if (it.key == id && name.isNotBlank()) it.copy(label = name.trim().take(40)) else it }) }
    fun hide(key: String, on: Boolean) = change { m -> m.copy(hidden = if (on) m.hidden + key else m.hidden - key) }
    fun merge(gone: String, stays: String) = change { m -> m.copy(merged = m.merged + (gone to stays)) }
    fun split(key: String) = change { m -> m.copy(merged = m.merged - key) }
    /** What [key] can be joined to: the same unit, and nothing that several devices settle or that is a habit of its own. */
    fun joins(key: String): String {
        val a = a(); val free = !Resolver.settles(key) && a.mine.habits.none { it.active && it.key == key }; val unit = Signals.kindOf(key).unit
        return json(Joins.serializer(), Joins(if (!free) emptyList() else a.available.filter { it != key && it !in a.mine.hidden && !it.startsWith(Signals.APP_MINUTES_PREFIX) && !Resolver.settles(it) && Signals.kindOf(it).unit == unit }.map { Name(it, a.labelOf(it)) }.sortedBy { it.label },
            a.mine.joins.filterValues { it == key }.keys.map { Name(it, a.labelOf(it)) }))
    }

    /** Off means not read, not shown and in no open export. What is here of it stays, hidden, until it is on again or [dropKept]. */
    fun choose(key: String, on: Boolean) {
        if (key in Signals.SENSITIVE) return change { it.copy(open = if (on) it.open + key else it.open - key) }
        safely { ledger.select(key, on); back = { ledger.select(key, !on) }; touched() }
    }
    /** Deletes what is kept of a sensitive signal that is off, for good. */
    fun dropKept(key: String) { safely { store.putText("ios.$WIPE", "1"); ledger.dropKept(key); back = null; touched() }; if (note(WIPE) != null) wipe() }
    /** On a full phone this fails, and the next sync tries again. */
    private fun wipe() { runCatching { store.wipe(); store.putText("ios.$WIPE", null) } }

    fun trust(device: String, from: Long, until: Long, key: String) = rules { it.copy(stretches = it.stretches.filterNot { s -> s.key == key && s.from < until && from < s.until } + StretchChoice(from, until, device, key)) }
    /** [device] leads among its own kind, or no longer does. */
    fun main(device: String, on: Boolean) { val nodes = deviceNodes(); val kind = nodes.firstOrNull { it.first == device }?.second; val peers = nodes.filter { it.second == kind }.map { it.first }
        rules { if (on) it.leading(device, peers) else it.copy(main = it.main?.takeIf { m -> m != device }, mains = it.mains - device) } }
    fun leader(activity: String, device: String?) = rules { it.copy(activities = if (device == null) it.activities - activity else it.activities + (activity to device)) }
    private fun ruled(r: SourceRules, key: String, first: List<String>, overlap: String, out: List<String>) = r.copy(measures = r.measures + (Resolver.groupKey(key) to MeasureRule(first, Overlap.valueOf(overlap.uppercase()), out.toSet())))
    fun keepRule(key: String, first: List<String>, overlap: String, out: List<String>) = rules { ruled(it, key, first, overlap, out) }
    fun resetRule(key: String) = rules { it.copy(measures = it.measures - Resolver.groupKey(key)) }
    /** How many of the last 90 days a rule would change, as `12 of 90 days`. Null when none. */
    fun preview(key: String, first: List<String>, overlap: String, out: List<String>): String? {
        val p = ledger.preview(ruled(ledger.rules, key, first, overlap, out)).firstOrNull { it.key == key } ?: return null
        return if (p.changed == 0) "No day changes" else "${p.changed} of ${Say.count(p.days, "day")}"
    }

    fun startTest(change: String, from: String?, result: String, lag: Int, days: Int, remind: Int) = change { m ->
        m.copy(tests = m.tests + SelfTest(id(), change.trim().take(60), from, result, lag, ledger.today().plusDays(1).toString(), SelfTests.plan(days), remind = remind.takeIf { it >= 0 }))
    }
    /** Whether the person did the change on [day], also on a day without it. */
    fun did(id: String, day: Long, yes: Boolean) = change { m -> m.copy(tests = m.tests.map { t -> t.number(dayOf(day))?.takeIf { _ -> t.id == id }?.let { t.copy(did = t.did + (it to yes)) } ?: t }) }
    fun stopTest(id: String) = change { m -> m.copy(tests = m.tests.map { if (it.id == id) it.copy(stopped = ledger.today().toString()) else it }) }
    fun removeTest(id: String) = change { m -> m.copy(tests = m.tests.filterNot { it.id == id }) }

    // Taking it along, and taking it away.

    /** Without a passphrase only what is on goes along. With one, also what is hidden here. */
    @Throws(Exception::class)
    fun export(path: String, pass: String?) {
        val out = fileOut(path)
        val sink = ZipSink(if (pass == null) out else Age.encrypt(out, pass.toCharArray()))
        ledger.export(sink, stopped, locked = pass != null); sink.close()
    }

    fun check(path: String, pass: String?): String = json(Found.serializer(), try {
        val s = open(path, pass) { Ledger.check(it) }; val z = zone(); val today = ledger.today()
        Found("ok", s.readings, if (s.firstMs == null) "" else Say.days(localDay(s.firstMs!!, z), localDay(s.lastMs!!, z), today))
    } catch (e: Locked) { Found("locked") } catch (e: Age.WrongPassphrase) { Found("wrong") } catch (e: Exception) { Found("bad") })

    /** All of it, or nothing. */
    fun restore(path: String, pass: String?): String = json(Restored.serializer(), try {
        // A source that was stopped where the file was made stays so, unless it is being read here.
        val s = whole { val read = store.counts().keys; open(path, pass) { ledger.restore(it, stopped) }.also { r -> stopped(stopped + r.stopped + r.off.filter { (it.startsWith("import:") || it.startsWith("app:")) && it !in read }) } }; back = null; touched()
        Restored(true, s.leftOut.keys.map { a().labelOf(it) }.sorted(), s.stopped.map(::sourceName).sorted())
    } catch (e: Exception) { Restored(false) })

    private class Locked : Exception()
    private fun <T> open(path: String, pass: String?, use: (ByteSource) -> T): T {
        val head = ByteArray(64); val n = fileIn(path).use { it.read(head) }
        val locked = Age.looksLike(head.copyOf(maxOf(n, 0)))
        if (locked && pass == null) throw Locked()
        return fileIn(path).use { f -> if (locked) Age.decrypt(f, pass!!.toCharArray()).use(use) else use(f) }
    }

    /**
     * [src] is not read any more, and what it said is hidden and out of every number, until [resume]. Nothing is deleted: a record that came
     * from another iPhone holds what this one's Health may not have.
     */
    fun stop(src: String) = safely { stopped(stopped + src); ledger.withdraw(listOf(src)); back = null; touched() }
    /** Everything [src] said is back. */
    fun resume(src: String) = safely { if (src !in stopped) return@safely; stopped(stopped - src); ledger.resume(listOf(src)); back = null; touched() }
    val healthStopped: Boolean get() = Batch.SRC in stopped
    val focusStopped: Boolean get() = PhoneStates.SRC in stopped
    /** Lets go of the file, so that it can be deleted: rows that are only deleted inside it can still be found there. */
    fun close() = store.close()

    companion object {
        private const val HOUR = 3_600_000L
        private const val STOPPED = "ios.stopped"
        private const val WIPE = "wipe"
        private val FOREIGN = listOf("screen.", "app.", "phone.screen", "phone.unlocks", "phone.rest", "phone.dark", "phone.vibrate", "phone.first", "phone.last", "liftoff.", "runout.", "bocal.", "eeg.")
        private val DAY_KEYS = listOf("steps", "hr", "sleep.minutes", "exercise.minutes", "energy.active", "distance")
        private val JSON = Json { encodeDefaults = true; explicitNulls = false; allowSpecialFloatingPointValues = false }
        private fun <T> json(of: KSerializer<T>, v: T): String = JSON.encodeToString(of, v)

        @Throws(Exception::class)
        fun open(path: String, version: String): Desk = of(sqlAt(path).let { db -> try { SqlStore(db) } catch (e: Exception) { db.close(); throw e } }, false, version).also { d ->
            // A damaged file is found out here, where the app can say so, and not on the first screen.
            try { d.empty; d.a() } catch (e: Exception) { d.close(); throw e }
        }

        /** Made-up days to look around in. Kept in memory only. */
        fun sample(): Desk = of(SqlStore(sqlAt(":memory:")), true).also { it.fill() }

        /** The clock's style, once at the start. */
        fun clock24(on: Boolean) { Say.h24 = on }

        internal fun of(store: SqlStore, sample: Boolean, version: String = "ios", zone: () -> TimeZone = { TimeZone.currentSystemDefault() }, clock: () -> Instant = { Clock.System.now() }) = Desk(store, sample, version, zone, clock)
    }
}

private fun randomId(): ByteArray = kotlin.random.Random.nextBytes(6)
