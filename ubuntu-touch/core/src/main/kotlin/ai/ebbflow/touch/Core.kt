package ai.ebbflow.touch

import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.DayKind
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.EbbflowState
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.Mark
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.NotARecord
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.Resolver
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.SelfTest
import ai.ebbflow.rhythm.SelfTests
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceRef
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.Reconcile
import ai.ebbflow.rhythm.RepoImport
import ai.ebbflow.rhythm.ZipSink
import ai.ebbflow.rhythm.asByteSource
import ai.ebbflow.rhythm.atMs
import ai.ebbflow.rhythm.decrypt
import ai.ebbflow.rhythm.encrypt
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.plusDays
import ai.ebbflow.rhythm.read
import ai.ebbflow.touch.imports.CannotRead
import ai.ebbflow.touch.imports.FileKind
import ai.ebbflow.touch.imports.Files
import java.io.File
import java.io.InputStream
import java.security.SecureRandom
import java.time.ZoneId
import java.util.UUID
import kotlin.random.asKotlinRandom
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What the window can ask for. It keeps one record open, the person's own or the sample. */
class Core(
    private val home: File,
    private val cache: File,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val clock: () -> Instant = { Clock.System.now() },
) : AutoCloseable {
    private val version = Core::class.java.getResource("/ebbflow.version")?.readText()?.trim() ?: "0"
    private val own = SqliteStore(File(home, "record.db"))
    private var sample: SqliteStore? = null
    private var ledger = Ledger(own, "ebbflow-touch $version", zone, clock)
    private var worked: Analysis? = null
    private val store get() = sample ?: own

    init {
        cache.listFiles()?.forEach { it.deleteRecursively() }
        // The sample can always be made again: a broken one is no reason to keep the person from their own record.
        if (own.text(SAMPLE) != null) try { toSample(true) } catch (e: Exception) { leaveSample() }
        declareHabits()
        if (own.text(UNWIPED) != null) runCatching { own.scrub(); own.putText(UNWIPED, null) } // the phone was too full then
    }

    /** The analysis is worked out once and again only after something changed or the hour did. */
    private fun view(): Views {
        val a = worked?.takeIf { it.today == ledger.today() && it.hour == hour() } ?: ledger.run { settleChanged(); analyse().let { if (this@Core.store.lost) { this@Core.store.lost = false; settleAll(); analyse() } else it } }.also { worked = it }
        return Views(ledger, a, store, zone())
    }
    private fun hour() = java.time.Instant.ofEpochMilli(now()).atZone(ZoneId.of(zone().id)).hour
    private fun now() = clock().toEpochMilliseconds()
    private fun changed(): JsonElement { worked = null; return DONE }
    /** What takes the last change back, for the window's "Undo". One step, once. */
    private var back: (() -> Unit)? = null

    fun ask(op: String, a: JsonObject): JsonElement = when (op) {
        "hello" -> hello(a)
        "day" -> view().day(a.day("day"), a.maybe("like"))
        "signal" -> if (ledger.mine.off(a.text("key"))) throw CannotRead("off") else view().signal(a.text("key"), a.day("day"), a.maybe("like"))
        "habits" -> view().habits()
        "links" -> view().links()
        "link" -> view().link(a.text("a"), a.text("b"), (a.number("lag") ?: 0.0).toInt())
        "graph" -> view().graph(a.flag("sources"), a.maybe("month"))
        "weeks" -> view().weeks()
        "year" -> view().year(a.maybe("key"))
        "thing" -> view().thing(a.text("key"))
        "signals" -> view().signals()
        "sources" -> view().sources()
        "preview" -> view().preview(JSON.decodeFromJsonElement<SourceRules>(a.getValue("rules")))
        "rules" -> { ledger.rules = JSON.decodeFromJsonElement<SourceRules>(a.getValue("rules")); changed() }
        "select" -> { select(a.text("key"), a.flag("on")); changed() }
        "drop" -> { dropKept(a.text("key")); changed().also { scrub() } }
        "remove" -> { val src = a.text("src"); ledger.withdraw(listOf(src)); if (src == STEPS_SRC) store.putText(NO_STEPS, "1"); back = { putBack(src) }; changed() }
        "putback" -> { putBack(a.text("src")); changed() }
        "forget" -> { store.together { val gone = store.forget(a.text("src"));
            unnamed(gone); val src = a.text("src"); listOf("until:", "held:").forEach { store.putText(it + src, null) }
            // Since when it was hidden is still needed, and not what it was.
            store.text("normals.hid")?.let { t -> store.putText("normals.hid", t.lines().filterNot { it.endsWith(" $src") || it.endsWith(" ever") }.plus("${now()} ever").joinToString("\n")) } }; back = null; changed().also { scrub() } }
        "undo" -> { (back ?: throw CannotRead("gone"))(); back = null; declareHabits(); changed() }

        "log" -> log(a)
        "unlog" -> { store.withdraw(listOf(a.text("id")), now(), Reconcile.BY_PERSON); changed() }
        "clear" -> clear(a)
        "habit" -> habit(a)
        "habit.on" -> view().habitOn(a.text("id"), a.day("day") ?: ledger.today()) ?: throw CannotRead("gone")
        "habit.days" -> view().habitDays(a.text("id")) ?: throw CannotRead("gone")
        "habit.again" -> mine { m -> m.habits.firstOrNull { it.id == a.text("id") && !it.active }?.let { m.adding(it.copy(since = ledger.today().toString())) } ?: m }
        "habit.forget" -> { forgetHabit(a.text("id")); changed().also { scrub() } }
        "habit.end" -> { mine { m -> m.copy(habits = m.habits.map { if (it.id == a.text("id")) it.copy(ended = ledger.today().toString()) else it }) } }
        "mark" -> mark(a)
        "mark.open" -> mine { m -> m.copy(marks = m.marks.map { if (it.id == a.text("id")) it.copy(until = null) else it }) }
        "unmark" -> { val day = a.day("day") ?: ledger.today(); mine { m -> m.copy(marks = m.marks.flatMap { if (it.id == a.text("id")) without(it, day) else listOf(it) }.sortedBy(Mark::from)) } }
        "rename" -> mine { m -> a.maybe("name")?.trim()?.take(60).let { n -> m.copy(names = if (n.isNullOrEmpty()) m.names - a.text("key") else m.names + (a.text("key") to n)) } }
        "word" -> word(a)
        "hide" -> mine { m -> m.copy(hidden = if (a.flag("on")) m.hidden + a.text("key") else m.hidden - a.text("key")) }
        "join" -> { val key = a.text("key"); val to = a.maybe("to"); if (key == to) throw CannotRead("order"); mine { m -> m.copy(merged = if (to == null) m.merged - key else m.merged.mapValues { if (it.value == key) to else it.value } + (key to to)) } }
        "found" -> found(a)
        "test" -> view().test(a.text("id")) ?: throw CannotRead("gone")
        "test.ideas" -> view().ideas(a.maybe("from"), a.maybe("result"))
        "test.least" -> view().least(a.text("result"), a.number("days")?.toInt() ?: SelfTests.DAYS)
        "test.new" -> test(a)
        "test.did" -> tests(a) { t -> t.number(a.day("day") ?: ledger.today())?.let { t.copy(did = t.did + (it to a.flag("did"))) } ?: t }
        "test.stop" -> tests(a) { it.copy(stopped = ledger.today().toString()) }
        "test.remove" -> { val id = a.text("id"); mine { m -> m.copy(tests = m.tests.filterNot { it.id == id }) } }

        "steps" -> steps(a)
        "look" -> look(File(a.text("file")))
        "bring" -> read(File(a.text("file")), a.maybe("pass"))
        "backup" -> write(a.text("pass"))
        "export" -> write(null)
        "backed" -> { own.putText(BACKED, now().toString()); DONE }
        "sample" -> { if (a.flag("on")) own.putText(SAMPLE, "1") else own.putText(SAMPLE, null); toSample(a.flag("on")); changed() }
        "erase" -> { store.clear(); back = null; cache.listFiles()?.forEach { it.deleteRecursively() }; ledger = Ledger(store, "ebbflow-touch $version", zone, clock); changed() }
        else -> throw CannotRead("unknown")
    }

    /** The sample is what is broken: it goes, and can be made again. False when it is not showing. */
    fun leaveSample(): Boolean { if (sample == null && own.text(SAMPLE) == null) return false; own.putText(SAMPLE, null); toSample(false); worked = null; return true }
    /** Reads the record again: what is in the store counts, and nothing that was only meant to be. */
    fun again() { ledger = Ledger(store, "ebbflow-touch $version", zone, clock); worked = null; back = null; declareHabits() }

    private fun hello(a: JsonObject): JsonElement {
        // Java keeps the zone it started in. The window knows when the phone has moved.
        a.maybe("zone")?.let { z -> if (z in java.util.TimeZone.getAvailableIDs()) java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(z)) }
        a.maybe("h24")?.let { h -> if (Say.h24 != (h == "true")) { Say.h24 = h == "true"; worked = null } }
        opened()
        return buildJsonObject {
            put("version", version); put("sample", sample != null); put("empty", store.span() == null && ledger.mine.habits.isEmpty())
            put("today", ledger.today().toString())
            own.text(BACKED)?.toLongOrNull()?.let { put("backedDays", (now() - it) / DAY_MS) }
        }
    }

    /** On a day the app was opened, a habit nobody ticked did not happen. Today is still open. */
    private fun opened() {
        val today = ledger.today()
        store.text(OPENED)?.let(LocalDate::parse)?.let { if (it < today) { ledger.cover(Mine.ME, it, it); worked = null } }
        store.putText(OPENED, today.toString())
    }

    private fun toSample(on: Boolean) {
        sample?.close(); sample = null; back = null
        val file = File(home, "sample.db")
        if (on) sample = SqliteStore(file).also { s ->
            // Made anew each day, so that its today is today.
            val today = Ledger(s, version, zone, clock).today().toString()
            if (s.text(MADE) != today) {
                s.clear()
                val l = Ledger(s, "ebbflow-touch $version", zone, clock)
                val made = SampleRecord.generate(180, LocalDate.parse(today), zone(), until = now())
                l.add(made.observations, made.labels); l.mine = made.mine; l.settleChanged(); sampleHabits(l); s.putText(MADE, today)
            }
        } else listOf("", "-wal", "-shm").forEach { File(home, "sample.db$it").delete() }
        ledger = Ledger(store, "ebbflow-touch $version", zone, clock)
        declareHabits()
    }

    /** One more made-up habit, of the kind that is only ticked. */
    private fun sampleHabits(l: Ledger) {
        val today = l.today(); val since = today.minusDays(70)
        l.change { it.copy(habits = listOf(Habit("walk", "habit.evening-walk", "Evening walk", HabitHow.DONE, daysAWeek = 5, since = since.toString())) + it.habits) }
        val rnd = kotlin.random.Random(5)
        l.add((70 downTo 0).filter { rnd.nextDouble() < if (it < 40) 0.75 else 0.4 }.map { today.minusDays(it).atMs(19, 0, zone()) }.filter { it <= now() }
            .map { Observation.of("habit.evening-walk", it, 1.0, "count", Resolution.SAMPLE, Mine.ME, zone().id, algo = SampleRecord.ALGO, device = SampleRecord.DEVICE) })
        l.cover(Mine.ME, since, today.minusDays(1))
    }


    private fun select(key: String, on: Boolean) {
        ledger.select(key, on)
        if (on) ledger.change { it.copy(hidden = it.hidden - key) }
        if (key !in Signals.SENSITIVE) return
        back = null
        if (on == key in ledger.mine.open) return
        if (on) { ledger.change { it.opened(key).copy(open = it.open + key) }; return }
        // Off: hidden and out of every number and every open file. What is here stays, and is back when it is on again.
        ledger.change { it.closed(key).copy(open = it.open - key) }; File(cache, "out").deleteRecursively()
    }
    /** The days a signal is off are no days without: its habits' stretch ends when it goes off, and goes on from the day it is on again. */
    private fun Mine.closed(key: String, on: LocalDate = ledger.today(), only: (Habit) -> Boolean = { true }): Mine { val day = on.toString()
        return copy(habits = habits.map { h -> if (h.key != key || !h.active || h.since >= day || !only(h)) h else h.copy(since = day, earlier = h.earlier + "${h.since}/$day") }) }
    private fun Mine.opened(key: String): Mine { val today = ledger.today().toString()
        return copy(habits = habits.map { h -> if (h.key != key || !h.active || h.since >= today) h else h.copy(since = today) }) }
    /** Devices that are gone are in no name and no rule. */
    private fun unnamed(gone: Set<String>) { if (gone.isNotEmpty()) { ledger.change { it.copy(names = it.names - gone) }; ledger.rules = ledger.rules.let { r -> r.only(r.named() - gone) { false } } } }
    /** What is kept of a sensitive signal that is off goes for good, with the habits, tests and words about it. */
    private fun dropKept(key: String) {
        if (!ledger.mine.off(key)) throw CannotRead("gone")
        store.together { ledger.change { it.without(key) }; ledger.dropKept(key); unname(key); unnamed(store.unlabel()) }
        back = null
    }
    private fun Mine.without(key: String) = copy(habits = habits.filterNot { it.key == key }, names = names - key, hidden = hidden - key, merged = merged.filterNot { (k, v) -> k == key || v == key }, notHabits = notHabits.filterNotTo(HashSet()) { it.substringBefore('@') == key },
        tests = tests.filterNot { t -> t.from == key || t.result == key }, words = words.filterNot { w -> w.a == key || w.b == key || w.reason == key })
    /** Every device a rule is about. */
    private fun SourceRules.named() = (listOfNotNull(main) + mains + activities.values + measures.values.flatMap { it.first + it.leftOut } + stretches.map { it.device } + leftOut).toSet()
    private fun putBack(src: String) { ledger.resume(listOf(src)); if (src == STEPS_SRC) store.putText(NO_STEPS, null) }
    /** Not even its name stays among the signals that were switched. */
    private fun unname(key: String) = listOf(Ledger.SELECTED, "unselected").forEach { t -> store.text(t)?.let { store.putText(t, it.split('\n').minus(key).joinToString("\n")) } }
    /** After something was deleted for good: nothing of it is left in the file or beside it. With no room for that now, it is done at the next start. */
    private fun scrub() {
        File(cache, "out").deleteRecursively()
        try { ledger.settleChanged(); store.scrub(); if (own.text(UNWIPED) != null && sample == null) own.putText(UNWIPED, null) }
        catch (e: java.sql.SQLException) { if (codeOf(e) == "damaged") throw e; if (sample == null) { runCatching { own.putText(UNWIPED, "1") }; throw CannotRead("unwiped") } }
    }

    private fun mine(change: (Mine) -> Mine): JsonElement {
        val was = ledger.change(change); val made = ledger.mine; val of = ledger
        back = { if (of !== ledger || ledger.mine != made) throw CannotRead("gone"); ledger.mine = was }
        declareHabits(); return changed()
    }

    /** The mark without one of its days: shorter, in two, or gone. */
    private fun without(m: Mark, day: LocalDate): List<Mark> {
        if (!m.covers(day)) return listOf(m)
        val last = m.last; val goesOn = if (last == null) day < ledger.today() else day < last
        return listOfNotNull(m.takeIf { day > m.first }?.copy(until = day.minusDays(1).toString()), m.takeIf { goesOn }?.copy(id = UUID.randomUUID().toString().take(8), from = day.plusDays(1).toString()))
    }

    /** The engine learns a person's own habits as signals: counted by the day, and nothing means it did not happen. */
    private fun declareHabits() = ledger.mine.let { m -> m.habits.forEach { h -> runCatching { Habits.declare(m.copy(habits = listOf(h))) } } }

    /** A habit the engine saw in the days: kept, or not one. */
    private fun found(a: JsonObject): JsonElement {
        val id = a.text("id"); if (!a.flag("keep")) return mine { m -> m.copy(notHabits = m.notHabits + id) }
        val f = ledger.findHabits(view().analysis).firstOrNull { it.id == id } ?: throw CannotRead("gone")
        return mine { m -> m.adding(Habit("found-" + f.id.filter { it.isLetterOrDigit() }, f.key, f.label, HabitHow.AUTOMATIC, daysAWeek = f.days.size, at = f.at, found = true, since = ledger.today().toString())) }
    }

    /** The days are drawn here, once, before anything has happened. */
    private fun test(a: JsonObject): JsonElement {
        val change = a.text("change").trim().take(48).ifEmpty { throw CannotRead("empty") }; if (SelfTests.refuses(change)) throw CannotRead("refused")
        val days = a.number("days")?.toInt()?.takeIf { it in SelfTests.LENGTHS } ?: SelfTests.DAYS; val today = ledger.today()
        val t = SelfTest("t${today.toEpochDays()}-${UUID.randomUUID().toString().take(4)}", change, a.maybe("from"), a.text("result"), SelfTests.lag(a.text("result")), today.plusDays(1).toString(), SelfTests.plan(days, SecureRandom().asKotlinRandom()))
        mine { m -> m.copy(tests = m.tests + t) }
        return buildJsonObject { put("id", t.id) }
    }
    private fun tests(a: JsonObject, by: (SelfTest) -> SelfTest): JsonElement { val id = a.text("id"); return mine { m -> m.copy(tests = m.tests.map { if (it.id == id) by(it) else it }) } }

    private fun habit(a: JsonObject): JsonElement {
        val label = a.text("label").trim().take(40).ifEmpty { throw CannotRead("empty") }
        // One that was stopped goes on where it was, instead of a second one beside it.
        fun kept() = a.maybe("id")?.let { id -> ledger.mine.habits.firstOrNull { it.id == id } } ?: ledger.mine.habits.firstOrNull { (!it.active || ledger.mine.off(it.key)) && (it.key == a.maybe("key") ||
            // By its name only what counts the same way: a word typed in never turns a sensitive signal on.
            (a.maybe("key") == null && it.key.startsWith(Habits.PREFIX) && (a.maybe("how") ?: it.how.name).equals(it.how.name, ignoreCase = true) && (ledger.mine.names[it.key] ?: it.label).equals(label, ignoreCase = true))) }
        var old = kept()
        val how = a.maybe("how")?.let { HabitHow.valueOf(it.uppercase()) } ?: old?.how ?: HabitHow.DONE
        val key = old?.key ?: a.maybe("key") ?: Habits.keyFor(label, ledger.mine.run { habits.map { it.key }.toSet() + merged.keys + merged.values })
        val id = old?.id ?: ("h-" + key.removePrefix(Habits.PREFIX).filter { it.isLetterOrDigit() || it == '-' }).let { i -> if (ledger.mine.habits.none { it.id == i }) i else i + "-" + UUID.randomUUID().toString().take(4) }
        if (key in Signals.SENSITIVE && key !in ledger.mine.open) { select(key, true); old = old?.let { o -> ledger.mine.habits.first { it.id == o.id } } }
        // Started again: the days it was stopped were not missed, and those before it still count.
        val was = old?.let { o -> if (o.active) o else ledger.mine.adding(o.copy(since = ledger.today().toString())).habits.first { it.id == o.id } } ?: Habit(id, key, label, how, since = ledger.today().toString())
        val h = was.copy(label = label, how = how, step = a.number("step") ?: was.step, daysAWeek = a.number("daysAWeek")?.toInt()?.takeIf { it in 1..7 })
        mine { m -> m.copy(names = m.names - key, habits = m.habits.filter { it.id != id }.let { l -> val at = m.habits.indexOfFirst { it.id == id }; if (at < 0) l + h else l.toMutableList().apply { add(at, h) } }) }
        if (ledger.chosen != null) ledger.select(key, true)
        return changed()
    }

    /** What the person made that names [key] goes on without it, or with [heir] in its place: a test of something else is not lost with a habit. */
    private fun Mine.passedOn(key: String, heir: String?): Mine {
        fun to(k: String?) = if (k == key) heir else k
        return copy(merged = if (heir == null) merged else merged.filterKeys { it != heir }.mapValues { (_, v) -> to(v)!! },
            tests = tests.mapNotNull { t -> to(t.result)?.let { r -> t.copy(result = r, from = to(t.from)?.takeIf { it != r }) } },
            words = words.mapNotNull { w -> val a = to(w.a); val b = to(w.b); if (a == null || b == null || a == b || (w.reason == key && heir == null)) null else w.copy(a = a, b = b, reason = to(w.reason)) })
    }
    /** A stopped habit goes for good, with what the person wrote down for it. What other sources say about the same signal stays. */
    private fun forgetHabit(id: String) {
        val h = ledger.mine.habits.firstOrNull { it.id == id && !it.active } ?: throw CannotRead("gone"); val key = h.key
        val typed = h.how != HabitHow.AUTOMATIC; val own = key.startsWith(Habits.PREFIX); val one = ledger.mine.one(key)
        val others = ledger.mine.habits.filter { it.id != id && it.how != HabitHow.AUTOMATIC && it.key in one }; val same = ledger.mine.habits.any { it.id != id && it.key == key }
        // Joined with another habit, its days are that one's too: they go there, where that one has none.
        val heir = if (same) null else (others.firstOrNull { it.key == ledger.mine.joins[key] } ?: others.firstOrNull())?.key
        store.together {
            if (typed && heir != null) store.handOver(key, heir) else if (typed && others.isEmpty()) (if (same) listOf(key) else one).forEach(store::dropMine)
            ledger.change { m -> m.copy(habits = m.habits - h).let { x -> if (same || !(own || store.held(key) == 0)) x else
                // The days it was kept and not done go along with those it was.
                x.copy(habits = x.habits.map { if (it.key != heir || it.how == HabitHow.AUTOMATIC) it else it.copy(earlier = (it.earlier + h.earlier + "${h.since}/${h.ended}").distinct()) }).passedOn(key, heir).without(key) } }
            if (own && !same) unname(key)
        }
        back = null
    }

    private fun log(a: JsonObject): JsonElement {
        val asked = a.text("key"); val day = a.day("day") ?: ledger.today(); val today = day == ledger.today(); val one = ledger.mine.one(asked)
        if (day > ledger.today()) throw CannotRead("future")
        if (ledger.mine.off(asked)) throw CannotRead("off")
        val single = ledger.mine.single(asked)
        val value = a.number("value") ?: 1.0
        val at = if (today) now() else day.atMs(12, 0, zone())
        // Two taps in one moment on a past day are two readings, so a counter moves the second.
        val before = store.ofSource(Mine.ME, day.toEpochDays().toLong(), day.toEpochDays().toLong()).filter { it.key in one && it.isActive }
        // A tick or a scale is one a day. Amounts add up; of two that are joined only one counts a day, so they go where the day is.
        val key = if (single) asked else ((before.firstOrNull { it.key == (ledger.mine.joins[asked] ?: asked) } ?: before.firstOrNull())?.key ?: asked).takeIf { (it in Signals.SENSITIVE) == (asked in Signals.SENSITIVE) } ?: asked
        val o = Observation.of(key, at + if (today) 0 else before.size * 60_000L, value, Signals.kindOf(key).unit, Resolution.SAMPLE, Mine.ME, zone().id, algo = "me/1")
        val replaces = a.flag("instead") || single
        val old = if (single) before.filter { it.key == asked || ledger.mine.single(it.key) } else before
        if (replaces) store.withdraw(old.map { it.id }, now(), Reconcile.BY_PERSON)
        ledger.addNewest(listOf(if (before.any { it.id == o.id } || o.id in store.withdrawnAmong(listOf(o.id))) o.copy(id = UUID.randomUUID().toString().take(20)) else o))
        changed()
        val id = store.ofSource(Mine.ME, day.toEpochDays().toLong(), day.toEpochDays().toLong()).last { it.key == key && it.isActive }.id
        back = { store.withdraw(listOf(id), now(), Reconcile.BY_PERSON); if (replaces) store.replace(old) }
        return buildJsonObject { put("id", id) }
    }

    /** Takes back all the person wrote for a habit on one day. */
    private fun clear(a: JsonObject): JsonElement {
        val day = (a.day("day") ?: ledger.today()).toEpochDays().toLong()
        val key = a.text("key"); val rows = store.ofSource(Mine.ME, day, day).filter { it.isActive && it.key in ledger.mine.own(key) }
        store.withdraw(rows.map { it.id }, now(), Reconcile.BY_PERSON); back = { store.replace(rows) }
        return changed()
    }

    private fun mark(a: JsonObject): JsonElement {
        val today = ledger.today()
        a.maybe("label")?.trim()?.take(30)?.takeIf { it.isNotEmpty() }?.let { label ->
            val id = "own-" + UUID.randomUUID().toString().take(6)
            ledger.mine = ledger.mine.let { it.copy(kinds = it.kinds + DayKind(id, label)) }
            return mark(JsonObject(a - "label" + ("kind" to JsonPrimitive(id))))
        }
        val from = a.day("from") ?: today; val until = a.day("until") ?: from
        if (until < from) throw CannotRead("order")
        val m = Mark(UUID.randomUUID().toString().take(8), a.text("kind"), from.toString(), if (a.flag("goesOn")) null else until.toString(), a.maybe("note")?.take(200))
        mine { it.copy(marks = (it.marks + m).sortedBy(Mark::from)) }
        return buildJsonObject { put("id", m.id) }
    }

    private fun word(a: JsonObject): JsonElement {
        val x = a.text("a"); val y = a.text("b")
        return mine { m ->
            val rest = m.words.filterNot { it.about(x, y) }
            m.copy(words = a.maybe("say")?.let { rest + LinkWord(x, y, LinkWord.Say.valueOf(it.uppercase()), a.maybe("reason")) } ?: rest)
        }
    }

    /** Steps between two looks at the phone's own counter. Over a midnight they are shared out by time: a reading belongs to one day. */
    private fun steps(a: JsonObject): JsonElement {
        var from = a.getValue("from").jsonPrimitive.longOrNull ?: throw CannotRead("unknown"); val until = a.getValue("until").jsonPrimitive.longOrNull ?: throw CannotRead("unknown")
        var n = a.number("n") ?: 0.0
        if (until <= from || until > now() + 60_000 || n < 0 || n > (until - from) / 1000.0 * 5) throw CannotRead("unlikely")
        // The window can close before it hears that a stretch was kept, and tells the same steps again with the next ones.
        val boot = a.maybe("boot").orEmpty(); val total = a.number("total")?.toLong() ?: 0
        own.text(TOLD)?.split(' ')?.takeIf { boot != "" && it.size == 3 && kotlin.math.abs(it[0].toLong() - boot.toLong()) < 120_000 && total >= it[1].toLong() && total - n < it[1].toLong() }?.let { (_, had, end) ->
            n = (total - had.toLong()).toDouble(); if (n == 0.0) return DONE; if (end.toLong() in from until until) from = end.toLong()
        }
        if (own.text(NO_STEPS) != null || STEPS_SRC in own.takenOut()) return DONE // the person does not want them
        val ledger = if (sample == null) ledger else Ledger(own, "ebbflow-touch $version", zone, clock)
        val z = zone(); var t = from
        val rows = buildList { while (t < until) {
            val end = minOf(until, dayAt(t, z).plusDays(1).atMs(0, 0, z))
            add(Observation.of("steps", t, n * (end - t) / (until - from), "count", Resolution.SAMPLE, STEPS_SRC, z.id, untilMs = end, algo = "step-counter/1", app = "ubuntu-touch", deviceKind = DeviceKind.PHONE)); t = end
        } }
        own.together { ledger.add(rows); if (boot != "") own.putText(TOLD, "$boot $total $until"); ledger.readUntil(STEPS_SRC, until, body = true) }
        ledger.settleChanged() // now: no page may ask for it before the window closes
        if (sample != null) return DONE
        return changed()
    }

    // Files.

    private fun look(file: File): JsonElement = buildJsonObject { put("kind", Files.recognise(file).name.lowercase()) }

    private fun read(file: File, pass: String?): JsonElement {
        if (sample != null) throw CannotRead("sample")
        val kind = Files.recognise(file)
        val before = own.counts().values.sum()
        var skipped = 0; var left = emptySet<String>(); var kept = emptySet<String>(); var stopped = emptySet<String>(); var span: LongRange? = null
        fun restored(open: () -> InputStream) = restore(open).let { (sum, l) -> left = l; kept = sum.leftOut.keys - l; stopped = sum.stopped; sum.firstMs?.let { f -> sum.lastMs?.let { span = f..it } } }
        when (kind) {
            FileKind.EBBFLOW -> restored { file.inputStream().buffered() }
            FileKind.LOCKED -> {
                val word = pass ?: throw CannotRead("locked")
                restored { Age.decrypt(file.inputStream().buffered(), word.toCharArray()) }
            }
            else -> {
                val read = Files.read(file, ZoneId.of(zone().id), cache, now())
                if (read.readings.isEmpty()) throw CannotRead("empty")
                skipped = read.skipped; left = read.readings.map { it.key }.filterTo(HashSet()) { ledger.mine.off(it) }
                val names = read.readings.mapNotNull { o -> o.device?.let { SourceRef.of(o).deviceId to it } }.toMap()
                // Bringing a file in again is a yes to what is in it, and not to all that was ever taken out.
                val src = read.readings.first().src; val again = src in own.takenOut()
                own.together { if (again) own.resume(read.readings.map { it.id }); ledger.addNewest(read.readings, names); ledger.readUntil(src, read.readings.maxOf { it.untilMs ?: it.atMs }, body = true) }
                if (again) ledger.settleAll() else ledger.settleChanged()
                span = read.readings.minOf { it.atMs }..read.readings.maxOf { it.atMs }
            }
        }
        declareHabits(); changed(); back = null
        return buildJsonObject {
            put("kind", kind.name.lowercase()); put("added", own.counts().values.sum() - before); put("skipped", skipped); put("stopped", JsonArray(stopped.map(::JsonPrimitive))); fun named(keys: Set<String>) = JsonArray(keys.sorted().map { JsonPrimitive(Signals.kindOf(it).label) })
            put("left", named(left)); put("kept", named(kept))
            span?.let { put("from", DayNames.date(dayAt(it.first, zone()), ledger.today())); put("until", DayNames.date(dayAt(it.last, zone()), ledger.today())) }
        }
    }

    /** Reads an export or an opened backup through once, and then keeps it. Of sensitive signals that are off here, what the person typed is kept and hidden. What a source said is left out: of which. */
    private fun restore(file: () -> InputStream): Pair<RepoImport.Summary, Set<String>> {
        val told = HashSet<String>(); val apart = HashSet<String>(); var there = Mine(); val here = ledger.mine.habits.map { it.id }.toSet()
        file().use { RepoImport().read(it.asByteSource(), object : RepoImport.Keeper {
            override fun state(s: EbbflowState) { there = s.mine ?: there }
            override fun readings(rows: List<Observation>) { rows.mapTo(told) { it.src }; rows.filter { it.key in Signals.SENSITIVE && it.src != Mine.ME && it.isActive }.mapTo(apart) { it.key } } }) }
        try { return own.together {
            val sum = file().use { ledger.restore(it.asByteSource(), own.takenOut().keys - own.counts().keys + listOfNotNull(own.text(NO_STEPS)?.let { STEPS_SRC })) }
            // Off on one side only: the days nobody could write it down are no days without. A file knows nothing after its last reading.
            val until = minOf(ledger.today(), sum.lastMs?.let { dayAt(it, zone()).plusDays(1) } ?: ledger.today())
            Signals.SENSITIVE.forEach { k -> val m = ledger.mine
                if (m.off(k) && !there.off(k)) ledger.change { x -> x.closed(k, until) { it.id !in here } }
                if (there.off(k)) { val since = there.habits.filter { it.key == k && it.active }.map { it.since + "/" }
                    ledger.change { x -> x.copy(habits = x.habits.map { h -> if (h.key != k) h else if (h.id !in here) (if (m.off(k) || !h.active) h else h.copy(since = maxOf(h.since, ledger.today().toString()))) else h.copy(earlier = h.earlier.filterNot { e -> since.any(e::startsWith) }) }) } } }
            Habits.declare(ledger.mine)
            sum.copy(stopped = (own.takenOut().keys - own.counts().keys).filterTo(HashSet()) { it in told }) to apart.filterTo(HashSet()) { ledger.mine.off(it) }
        }.also { again() } } catch (e: IllegalArgumentException) { again(); throw CannotRead("damaged") }
    }

    /** The whole record as one file for the window to hand on: locked with [pass], or open. */
    private fun write(pass: String?): JsonElement {
        if (sample != null) throw CannotRead("sample") // the engine takes no made-up readings back
        if (pass != null && pass.length < MIN_PASS) throw CannotRead("short")
        val folder = File(cache, "out").apply { deleteRecursively(); mkdirs() }
        val file = File(folder, "ebbflow-${ledger.today()}.repo.zip" + if (pass != null) ".age" else "")
        val out = file.outputStream().buffered().let { if (pass == null) it else Age.encrypt(it, pass.toCharArray()) }
        view(); ZipSink(out).use { ledger.export(it, locked = pass != null) }
        // A backup that was never opened is a hope. Open it the way a restore would.
        val sum = file.inputStream().buffered().let { if (pass == null) it else Age.decrypt(it, pass.toCharArray()) }.use { RepoImport().read(it) }
        // A locked backup has what the person typed for a signal that is off, and never what a source said about it.
        val left = store.told(Signals.SENSITIVE.filter(ledger.mine::off), byMe = pass == null)
        return buildJsonObject { put("file", file.path); put("readings", sum.readings); put("bytes", file.length()); put("left", JsonArray(left.sorted().map { JsonPrimitive(Signals.kindOf(it).label) })) }
    }

    override fun close() { sample?.close(); own.close() }

    companion object {
        private const val SAMPLE = "touch.sample"; private const val UNWIPED = "touch.unwiped"; private const val BACKED = "touch.backed"; private const val OPENED = "touch.opened"; private const val MADE = "touch.made"
        private const val TOLD = "touch.steps.told"; internal const val NO_STEPS = "touch.steps.out"
        /** One answer a day, and not an amount. */
        internal fun Mine.single(key: String) = habits.any { it.key == key && it.active && it.how != HabitHow.AUTOMATIC && Habits.single(it) }
        /** What can be taken back from the row of [key]: a tick takes no amounts along. */
        internal fun Mine.own(key: String): Set<String> = one(key).filterTo(HashSet()) { it == key || !single(key) || single(it) }
        /** Everything that is one with [key], itself among it. */
        internal fun Mine.one(key: String): Set<String> { val stays = joins[key] ?: key; return joins.filterValues { it == stays }.keys + stays + key }
        private const val DAY_MS = 86_400_000L
        const val STEPS_SRC = "import:phone-steps"
        const val MIN_PASS = 12
        private val DONE = JsonObject(emptyMap())
        internal val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun codeOf(e: Exception): String = when (e) {
            is CannotRead -> e.code
            is Age.WrongPassphrase -> "pass"
            is Age.Damaged, is NotARecord -> "damaged"
            is NewerRecord -> "newer"
            is java.io.FileNotFoundException -> "gone"
            is java.sql.SQLException -> when (e.errorCode and 0xff) { 13 -> "full"; 11, 26 -> "damaged"; else -> "broken" }
            is java.io.IOException -> if (e.message?.contains("No space") == true) "full" else "damaged"
            else -> "broken"
        }

        private fun dayAt(ms: Long, z: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(z).date

        internal fun JsonObject.maybe(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
        internal fun JsonObject.text(name: String): String = maybe(name) ?: throw CannotRead("unknown", name)
        internal fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull
        internal fun JsonObject.flag(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull ?: false
        internal fun JsonObject.day(name: String): LocalDate? = maybe(name)?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    }
}
