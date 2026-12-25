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

    companion object { const val SRC = "import:healthkit" }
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
        return ledger.analyse().also { held = hour to it }
    }
    private fun touched() { held = null }

    internal fun fill() {
        val a = ms(); val s = SampleRecord.generate(160, ledger.today(), zone(), until = a); val b = ms()
        // An iPhone shows no app what the phone itself was used for, so the made-up person has none of it here.
        ledger.mine = s.mine; ledger.add(s.observations.filter { o -> FOREIGN.none { o.key.startsWith(it) } }, s.labels + mapOf(SourceGraph.appNode("sample.app") to "Sample app", SourceGraph.appNode(SampleRecord.SRC) to "By hand")); val c = ms(); ledger.settleChanged()
        took = "made in ${b - a} ms, kept in ${c - b}, settled in ${ms() - c}"
    }

    // Coming in.

    /** All Health has between [from] and [until] of the keys [owns] names: a whole key, or the start of one that ends in a dot. */
    fun follow(batch: Batch, from: Long, until: Long, owns: String) {
        batch.end()
        ledger.follow(Batch.SRC, from, until, batch.rows) { if (owns.endsWith(".")) it.startsWith(owns) else it == owns }
        ledger.add(emptyList(), batch.names)
        touched()
    }

    /** Stretches with a Focus on, whole hours only: the hour that is going on is written once it is over. */
    fun focus(batch: Batch, from: Long) {
        val to = ms() / HOUR * HOUR; if (to <= from) return
        val z = zone(); val key = Signals.PHONE_DND.key
        ledger.follow(PhoneStates.SRC, from, to, PhoneStates.spans(Signals.PHONE_DND, batch.spans, from, to, z.id)) { it == key }
        ledger.add(emptyList(), mapOf(key to "Focus"))
        ledger.cover(PhoneStates.SRC, localDay(from, z), localDay(to - 1, z)); touched()
    }

    fun settle() { ledger.settleChanged(); touched() }

    /** Small notes the app keeps with the record, such as how far each kind of Health reading was read. */
    fun note(name: String): String? = store.text("ios.$name")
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
    fun habits(): String = json(HabitsView.serializer(), ledger.habits(a()))
    fun graph(): String = json(LifeGraph.serializer(), LifeGraph.of(a()))
    fun sourceGraph(): String = json(LifeGraph.serializer(), LifeGraph.sources(a(), ::nameOf))
    fun links(): String = json(kotlinx.serialization.builtins.ListSerializer(LinkView.serializer()), a().linkViews.filter { it.say != LinkWord.Say.NO })
    fun mainKeys(): String = json(kotlinx.serialization.builtins.ListSerializer(Name.serializer()), a().views.main().map { Name(it, a().labelOf(it)) })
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

    fun settings(): String {
        val a = a(); val r = a.rules; val measures = a.selected.filter { Resolver.settles(it) && (!it.startsWith("sleep.") || it == "sleep.minutes") && a.sources.behind(it).size > 1 }.sorted()
        val base = a.snapshot?.baseline
        return json(SettingsPicture.serializer(), SettingsPicture(
            devices(null), r.main, r.order.map { Name(it.name.lowercase(), Say.kind(it)) }.distinctBy { it.label }, r.activities, measures.map { Name(it, a.labelOf(it)) }, measures.filterNot(r::isDefaultFor),
            (a.available + Signals.SENSITIVE.filter { it !in a.available && it != "smoking.count" }).distinct().filterNot { it.startsWith(Signals.APP_MINUTES_PREFIX) }
                .map { SignalRow(it, a.labelOf(it), Signals.kindOf(it).category.name.lowercase(), it in a.selected, it in Signals.SENSITIVE, it in a.mine.hidden) }.sortedBy { it.label },
            base?.let { b -> NormalPicture(Say.days(LocalDate.parse(b.window.from), LocalDate.parse(b.window.until), a.today),
                b.signals.filter { it.status == NormalStatus.OK }.map { NormalRow(it.key, a.labelOf(it.key), "${Say.value(it.key, it.low, it.unit)} to ${Say.value(it.key, it.high, it.unit)}") }) },
            a.readings, store.span()?.let { Say.day(dayOf(it.first), a.today) }, a.mine.latitude, a.mine.checkin.on, a.mine.checkin.at,
        ))
    }

    /** The devices, those of one signal in the order they are believed when [key] is set. */
    private fun devices(key: String?): List<DeviceRow> {
        val a = a(); val nodes = deviceNodes()
        fun row(id: String, used: Int, of: Int) = nodes.indexOfFirst { it.first == id }.let { i ->
            DeviceRow(id, nameOf(id), Say.kind(nodes.getOrNull(i)?.second ?: DeviceKind.UNKNOWN), i.coerceAtLeast(0), used, of, a.rules.main == id, id in a.rules.leftOut || (key != null && id in a.rules.measure(key).leftOut)) }
        if (key == null) return nodes.map { (id, _) -> row(id, a.sources.edges.filter { it.from == id }.maxOfOrNull { it.used ?: it.days } ?: 0, 90) }
        val days = a.sources.edges.firstOrNull { it.from == SourceGraph.deciderOf(key) }?.days ?: 0
        val edges = a.sources.behind(key).associateBy { it.from }; val rule = a.rules.measure(key)
        fun at(i: Int) = if (i < 0) Int.MAX_VALUE else i
        return nodes.filter { it.first in edges }.sortedWith(compareBy({ (id, kind) -> at(rule.first.indexOfFirst { it == id || it == kind.name.lowercase() }) }, { a.rules.order.indexOf(it.second) }, { if (it.first == a.rules.main) 0 else 1 }, { -(edges[it.first]?.days ?: 0) }))
            .map { (id, _) -> row(id, edges.getValue(id).days, days) }
    }

    fun rule(key: String): String {
        val a = a(); val r = a.resolved[key]?.values?.lastOrNull()?.rule
        return json(RulePicture.serializer(), RulePicture(key, a.labelOf(key), devices(key), a.rules.measure(key).overlap.name.lowercase(), Signals.kindOf(key).rollup == DailyRollup.MEAN, !a.rules.isDefaultFor(key), r?.let(Say::rule).orEmpty()))
    }

    fun plan(): String {
        val a = a()
        return json(TestPlan.serializer(), TestPlan(SelfTests.ideas(a).map { i -> Idea(i.change, i.from, i.lag, results(i.results)) } , SelfTests.LENGTHS))
    }
    /** Results a change of the person's own can be tested on. */
    fun resultsFor(key: String): String = json(kotlinx.serialization.builtins.ListSerializer(Result.serializer()), results(if (key.isEmpty()) a().views.main().filter { a().days.days(it).size >= 14 } else listOf(key)))
    private fun results(keys: List<String>) = keys.map { k -> Result(k, a().labelOf(k), SelfTests.LENGTHS.map { n -> SelfTests.couldNotice(a().days, k, n, a().today.minusDays(1))?.let { Say.size(k, it).drop(1) } }) }
    fun refuses(change: String): Boolean = SelfTests.refuses(change)

    /** The next two weeks of reminders, so the phone can hold them while the app is closed. */
    fun reminders(): String {
        val m = ledger.mine; if (!m.checkin.on && m.habits.none { it.remind } && m.tests.none { it.remind != null }) return "[]"
        val a = a(); return json(kotlinx.serialization.builtins.ListSerializer(Reminder.serializer()), Nudges.ahead(m, ms(), zone(), 14) { h, d -> Habits.happened(h, a, dayOf(d)) == true }.map { Reminder(it.key, it.title, it.atMs) })
    }

    // The person's say. Each can be undone once, until the next one.

    fun undo() { back?.invoke(); back = null; touched() }
    private fun change(by: (Mine) -> Mine) { val was = ledger.change(by); back = { ledger.mine = was }; touched() }
    private fun rules(by: (SourceRules) -> SourceRules) { val was = ledger.rules; ledger.rules = by(was); back = { ledger.rules = was }; touched() }
    private fun id() = hex(randomId(), 6)

    /** A tap, also one that waited in a widget: it keeps the moment it was made. */
    fun log(key: String, value: Double, at: Long) {
        val h = ledger.mine.habits.lastOrNull { it.key == key && it.active } ?: Habits.IDEAS.firstOrNull { it.key == key }?.let { Habit(id(), it.key, it.label, it.how, it.step, since = localDay(at, zone()).toString()) } ?: return
        Habits.declare(ledger.mine)
        val z = zone(); val o = Habits.reading(h, localDay(at, z), value, at, z); val d = localDay(at, z).toEpochDay()
        val was = store.ofSource(Mine.ME, d, d).filter { it.id == o.id && it.isActive }
        store.replace(listOf(o)); back = { if (was.isEmpty()) store.withdraw(listOf(o.id), ms(), Reconcile.BY_PERSON) else store.replace(was) }; touched()
    }
    /** Takes back everything written for a habit on a day. */
    fun unlog(id: String, day: Long) { val h = habit(id) ?: return; val rows = ledger.unlog(h, dayOf(day)); back = { ledger.unretract(rows) }; touched() }

    private fun habit(id: String) = ledger.mine.habits.firstOrNull { it.id == id }
    fun keepIdea(key: String) { val i = Habits.IDEAS.firstOrNull { it.key == key } ?: return; change { m -> m.copy(habits = m.habits + Habit(id(), i.key, i.label, i.how, i.step, since = ledger.today().toString())) } }
    fun addHabit(label: String) { change { m -> val l = label.trim().take(40); m.copy(habits = m.habits + Habit(id(), Habits.keyFor(l, m.habits.map { it.key }.toSet()), l, HabitHow.DONE, since = ledger.today().toString())) } }
    fun keepFound(id: String) { val f = ledger.findHabits(a()).firstOrNull { it.id == id } ?: return; change { m -> m.copy(habits = m.habits + Habit(id(), f.key, f.label, HabitHow.AUTOMATIC, daysAWeek = f.days.size, at = f.at, found = true, since = ledger.today().toString())) } }
    fun notHabit(id: String) = change { it.copy(notHabits = it.notHabits + id) }
    /** [goal] 0 and [at] -1 mean none. */
    fun editHabit(id: String, label: String, goal: Int, at: Int, remind: Boolean, step: Double) = change { m -> m.copy(habits = m.habits.map { h -> if (h.id != id) h else h.copy(label = label.trim().ifEmpty { h.label }, daysAWeek = goal.takeIf { it > 0 }, at = at.takeIf { it >= 0 }, remind = remind && at >= 0, step = if (step > 0) step else h.step) }) }
    fun endHabit(id: String) = change { m -> m.copy(habits = m.habits.map { if (it.id == id) it.copy(ended = ledger.today().toString()) else it }) }
    fun checkin(on: Boolean, at: Int) = change { it.copy(checkin = Checkin(on, at)) }

    /** Marks [day] as a [kind] of day, or takes that mark away again. A mark that spans more days is only cut short. */
    fun mark(day: Long, kind: String) = change { m ->
        val d = dayOf(day); val here = m.marks.filter { it.kind == kind && it.covers(d) }
        if (here.isEmpty()) m.copy(marks = m.marks + Mark(id(), kind, d.toString(), d.toString()))
        else m.copy(marks = m.marks - here.toSet() + here.flatMap { k -> listOfNotNull(k.takeIf { it.first < d }?.copy(until = d.minusDays(1).toString()), k.takeIf { it.last == null || it.last!! > d }?.copy(id = id(), from = d.plusDays(1).toString())) })
    }
    fun span(kind: String, from: Long, until: Long, note: String) = change { it.copy(marks = it.marks + Mark(id(), kind, dayOf(from).toString(), dayOf(until).toString(), note.trim().ifEmpty { null })) }

    /** [say]: `no`, `reason`, `forget`, or empty to take the word back. [reason]: a signal key or `kind:<id>`. */
    fun word(x: String, y: String, say: String, reason: String?) = change { m ->
        val rest = m.words.filterNot { it.about(x, y) && (say != "reason" || it.reason == reason) }
        m.copy(words = when (say) { "no" -> rest + LinkWord(x, y, LinkWord.Say.NO); "forget" -> rest + LinkWord(x, y, LinkWord.Say.FORGET); "reason" -> rest + LinkWord(x, y, LinkWord.Say.REASON, reason); else -> rest })
    }
    fun rename(id: String, name: String) = change { m -> m.copy(names = if (name.isBlank()) m.names - id else m.names + (id to name.trim().take(60))) }
    fun hide(key: String, on: Boolean) = change { m -> m.copy(hidden = if (on) m.hidden + key else m.hidden - key) }
    fun merge(gone: String, stays: String) = change { m -> m.copy(merged = m.merged + (gone to stays)) }

    /** A sensitive signal is opened and followed in one go. */
    fun choose(key: String, on: Boolean) {
        val was = ledger.chosen; val mine = ledger.mine
        if (key in Signals.SENSITIVE) ledger.change { it.copy(open = if (on) it.open + key else it.open - key) }
        if (was != null || key !in Signals.SENSITIVE) ledger.select(key, on)
        back = { ledger.mine = mine; ledger.chosen = was }; touched()
    }

    fun trust(device: String, from: Long, until: Long, key: String) = rules { it.copy(stretches = it.stretches.filterNot { s -> s.key == key && s.from < until && from < s.until } + StretchChoice(from, until, device, key)) }
    fun main(device: String?) = rules { it.copy(main = device) }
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
    fun did(id: String, yes: Boolean) = change { m -> m.copy(tests = m.tests.map { t -> t.number(ledger.today())?.takeIf { _ -> t.id == id }?.let { t.copy(did = t.did + (it to yes)) } ?: t }) }
    fun stopTest(id: String) = change { m -> m.copy(tests = m.tests.map { if (it.id == id) it.copy(stopped = ledger.today().toString()) else it }) }

    // Taking it along, and taking it away.

    /** Sensitive signals that are off here. */
    private fun off() = Signals.SENSITIVE - ledger.mine.open

    /** An export that is not locked leaves out sensitive signals that are off. A locked backup keeps what the person wrote down. */
    @Throws(Exception::class)
    fun export(path: String, pass: String?) {
        val out = fileOut(path)
        val sink = ZipSink(if (pass == null) out else Age.encrypt(out, pass.toCharArray()))
        (if (pass == null) Ledger(Without(store, off()), version, zone, clock) else ledger).export(sink); sink.close()
    }

    fun check(path: String, pass: String?): String = json(Found.serializer(), try {
        val s = open(path, pass) { Ledger.check(it) }; val z = zone(); val today = ledger.today()
        Found("ok", s.readings, if (s.firstMs == null) "" else Say.days(localDay(s.firstMs!!, z), localDay(s.lastMs!!, z), today))
    } catch (e: Locked) { Found("locked") } catch (e: Age.WrongPassphrase) { Found("wrong") } catch (e: Exception) { Found("bad") })

    @Throws(Exception::class)
    fun restore(path: String, pass: String?) {
        open(path, pass) { ledger.restore(it) }
        off().forEach { store.erase(Batch.SRC, it) }
        back = null; touched()
    }

    private class Locked : Exception()
    private fun <T> open(path: String, pass: String?, use: (ByteSource) -> T): T {
        val head = ByteArray(64); val n = fileIn(path).use { it.read(head) }
        val locked = Age.looksLike(head.copyOf(maxOf(n, 0)))
        if (locked && pass == null) throw Locked()
        return fileIn(path).use { f -> if (locked) Age.decrypt(f, pass!!.toCharArray()).use(use) else use(f) }
    }

    /**
     * Everything Ebbflow read from Health goes, or one kind of it ([key] as in [follow]). It is deleted, not marked: Health
     * still has it, so no export may carry it on, and reading Health again brings all of it back.
     */
    fun forgetHealth(key: String?) {
        store.erase(Batch.SRC, key)
        if (key == null || key.endsWith(".") || Resolver.isBody(key)) ledger.settleAll()
        back = null; touched()
    }
    fun deleteEverything() { store.clear(); ledger = Ledger(store, version, zone, clock); back = null; touched() }

    companion object {
        private const val HOUR = 3_600_000L
        private val FOREIGN = listOf("screen.", "app.", "phone.screen", "phone.unlocks", "phone.rest", "phone.dark", "phone.vibrate", "phone.first", "phone.last", "liftoff.", "runout.", "bocal.", "eeg.")
        private val DAY_KEYS = listOf("steps", "hr", "sleep.minutes", "exercise.minutes", "energy.active", "distance")
        private val JSON = Json { encodeDefaults = true; explicitNulls = false; allowSpecialFloatingPointValues = false }
        private fun <T> json(of: KSerializer<T>, v: T): String = JSON.encodeToString(of, v)

        @Throws(Exception::class)
        fun open(path: String, version: String): Desk = of(SqlStore(sqlAt(path)), false, version)

        /** Made-up days to look around in. Kept in memory only. */
        fun sample(): Desk = of(SqlStore(sqlAt(":memory:")), true).also { it.fill() }

        /** The clock's style, once at the start. */
        fun clock24(on: Boolean) { Say.h24 = on }

        internal fun of(store: SqlStore, sample: Boolean, version: String = "ios", zone: () -> TimeZone = { TimeZone.currentSystemDefault() }, clock: () -> Instant = { Clock.System.now() }) = Desk(store, sample, version, zone, clock)
    }
}

private fun randomId(): ByteArray = kotlin.random.Random.nextBytes(6)
