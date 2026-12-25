package ai.ebbflow.touch

import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.DayKind
import ai.ebbflow.rhythm.DayNames
import ai.ebbflow.rhythm.dayOf
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.EbbflowState
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.LinkWord
import ai.ebbflow.rhythm.Mark
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.NotARecord
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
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
        if (own.text(SAMPLE) != null) toSample(true)
        declareHabits()
    }

    /** The analysis is worked out once and again only after something changed or the hour did. */
    private fun view(): Views {
        val a = worked?.takeIf { it.today == ledger.today() && it.hour == hour() } ?: ledger.run { settleChanged(); analyse() }.also { worked = it }
        return Views(ledger, a, store, zone())
    }
    private fun hour() = java.time.Instant.ofEpochMilli(now()).atZone(ZoneId.of(zone().id)).hour
    private fun now() = clock().toEpochMilliseconds()
    private fun changed(): JsonElement { worked = null; return DONE }

    fun ask(op: String, a: JsonObject): JsonElement = when (op) {
        "hello" -> hello(a)
        "day" -> view().day(a.day("day"), a.maybe("like"))
        "signal" -> view().signal(a.text("key"), a.day("day"), a.maybe("like"))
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
        "select" -> { ledger.analyseFirst(); select(a.text("key"), a.flag("on")); changed() }
        "remove" -> { ledger.withdraw(listOf(a.text("src"))); changed() }
        "putback" -> { store.putBack(a.text("src")); ledger.settleAll(); changed() }
        "forget" -> { store.forget(a.text("src")); changed() }

        "log" -> log(a)
        "unlog" -> { store.withdraw(listOf(a.text("id")), now(), Reconcile.BY_PERSON); changed() }
        "habit" -> habit(a)
        "habit.end" -> { mine { m -> m.copy(habits = m.habits.map { if (it.id == a.text("id")) it.copy(ended = ledger.today().toString()) else it }) } }
        "mark" -> mark(a)
        "unmark" -> mine { m -> m.copy(marks = m.marks.filter { it.id != a.text("id") }) }
        "rename" -> mine { m -> a.maybe("name")?.trim()?.take(60).let { n -> m.copy(names = if (n.isNullOrEmpty()) m.names - a.text("key") else m.names + (a.text("key") to n)) } }
        "word" -> word(a)
        "hide" -> mine { m -> m.copy(hidden = if (a.flag("on")) m.hidden + a.text("key") else m.hidden - a.text("key")) }
        "join" -> { val key = a.text("key"); val to = a.maybe("to"); if (key == to) throw CannotRead("order"); mine { m -> m.copy(merged = if (to == null) m.merged - key else m.merged.mapValues { if (it.value == key) to else it.value } + (key to to)) } }
        "found" -> found(a)
        "test" -> view().test(a.text("id")) ?: throw CannotRead("gone")
        "test.ideas" -> view().ideas(a.maybe("from"), a.maybe("result"))
        "test.least" -> view().least(a.text("result"), a.number("days")?.toInt() ?: SelfTests.DAYS)
        "test.new" -> test(a)
        "test.did" -> tests(a) { t -> t.number(ledger.today())?.let { t.copy(did = t.did + (it to a.flag("did"))) } ?: t }
        "test.stop" -> tests(a) { it.copy(stopped = ledger.today().toString()) }
        "test.remove" -> { val id = a.text("id"); mine { m -> m.copy(tests = m.tests.filterNot { it.id == id }) } }

        "steps" -> steps(a)
        "look" -> look(File(a.text("file")))
        "bring" -> bring(File(a.text("file")), a.maybe("pass"))
        "backup" -> write(a.text("pass"))
        "export" -> write(null)
        "backed" -> { own.putText(BACKED, now().toString()); DONE }
        "sample" -> { if (a.flag("on")) own.putText(SAMPLE, "1") else own.putText(SAMPLE, null); toSample(a.flag("on")); changed() }
        "erase" -> { store.clear(); cache.listFiles()?.forEach { it.deleteRecursively() }; ledger = Ledger(store, "ebbflow-touch $version", zone, clock); changed() }
        else -> throw CannotRead("unknown")
    }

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
        sample?.close(); sample = null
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

    private fun Ledger.analyseFirst() { if (chosen == null) chosen = view().analysis.selected }

    private fun select(key: String, on: Boolean) {
        ledger.select(key, on)
        if (key !in Signals.SENSITIVE) return
        if (on) { ledger.change { it.copy(open = it.open + key) }; return }
        // Off is not kept either: what was there goes, and a habit kept in it ends.
        store.together {
            ledger.change { m -> m.copy(open = m.open - key, habits = m.habits.map { if (it.key == key && it.active) it.copy(ended = ledger.today().toString()) else it }) }
            store.drop(key)
        }
    }
    private fun off(open: Set<String>) = Signals.SENSITIVE - open

    private fun mine(change: (Mine) -> Mine): JsonElement { ledger.mine = change(ledger.mine); declareHabits(); return changed() }

    /** The engine learns a person's own habits as signals: counted by the day, and nothing means it did not happen. */
    private fun declareHabits() = Habits.declare(ledger.mine)

    /** A habit the engine saw in the days: kept, or not one. */
    private fun found(a: JsonObject): JsonElement {
        val id = a.text("id"); if (!a.flag("keep")) return mine { m -> m.copy(notHabits = m.notHabits + id) }
        val f = ledger.findHabits(view().analysis).firstOrNull { it.id == id } ?: throw CannotRead("gone")
        return mine { m -> m.copy(habits = m.habits + Habit("found-" + f.id.filter { it.isLetterOrDigit() }, f.key, f.label.substringBefore(" around"), HabitHow.AUTOMATIC, daysAWeek = f.days.size, at = f.at, found = true, since = ledger.today().toString())) }
    }

    /** The days are drawn here, once, before anything has happened. */
    private fun test(a: JsonObject): JsonElement {
        val change = a.text("change").trim().take(48).ifEmpty { throw CannotRead("empty") }; if (SelfTests.refuses(change)) throw CannotRead("refused")
        val days = a.number("days")?.toInt()?.takeIf { it in SelfTests.LENGTHS } ?: SelfTests.DAYS; val today = ledger.today()
        val t = SelfTest("t${today.toEpochDays()}-${UUID.randomUUID().toString().take(4)}", change, a.maybe("from"), a.text("result"), a.number("lag")?.toInt()?.coerceIn(0, 1) ?: 1, today.plusDays(1).toString(), SelfTests.plan(days, SecureRandom().asKotlinRandom()))
        mine { m -> m.copy(tests = m.tests + t) }
        return buildJsonObject { put("id", t.id) }
    }
    private fun tests(a: JsonObject, by: (SelfTest) -> SelfTest): JsonElement { val id = a.text("id"); return mine { m -> m.copy(tests = m.tests.map { if (it.id == id) by(it) else it }) } }

    private fun habit(a: JsonObject): JsonElement {
        val label = a.text("label").trim().take(40).ifEmpty { throw CannotRead("empty") }
        val old = a.maybe("id")?.let { id -> ledger.mine.habits.firstOrNull { it.id == id } }
        val how = a.maybe("how")?.let { HabitHow.valueOf(it.uppercase()) } ?: old?.how ?: HabitHow.DONE
        val key = old?.key ?: a.maybe("key") ?: Habits.keyFor(label, ledger.mine.habits.map { it.key }.toSet())
        val id = old?.id ?: ("h-" + key.removePrefix(Habits.PREFIX).filter { it.isLetterOrDigit() || it == '-' }).let { i -> if (ledger.mine.habits.none { it.id == i }) i else i + "-" + UUID.randomUUID().toString().take(4) }
        if (key in Signals.SENSITIVE && key !in ledger.mine.open) select(key, true)
        val h = Habit(id, key, label, how, step = a.number("step") ?: old?.step ?: 1.0, daysAWeek = a.number("daysAWeek")?.toInt()?.takeIf { it in 1..7 }, at = old?.at, within = old?.within ?: 60,
            since = old?.since ?: ledger.today().toString())
        mine { m -> m.copy(habits = m.habits.filter { it.id != id }.let { l -> val at = m.habits.indexOfFirst { it.id == id }; if (at < 0) l + h else l.toMutableList().apply { add(at, h) } }) }
        if (ledger.chosen != null) ledger.select(key, true)
        return changed()
    }

    private fun log(a: JsonObject): JsonElement {
        val key = a.text("key"); val day = a.day("day") ?: ledger.today(); val today = day == ledger.today()
        if (day > ledger.today()) throw CannotRead("future")
        if (key in off(ledger.mine.open)) throw CannotRead("off")
        val value = a.number("value") ?: 1.0
        val at = if (today) now() else day.atMs(12, 0, zone())
        // Two taps in one moment on a past day are two readings, so a counter moves the second.
        val before = store.ofSource(Mine.ME, day.toEpochDays().toLong(), day.toEpochDays().toLong()).filter { it.key == key && it.isActive }
        val o = Observation.of(key, at + if (today) 0 else before.size * 60_000L, value, Signals.kindOf(key).unit, Resolution.SAMPLE, Mine.ME, zone().id, algo = "me/1")
        val replaces = a.flag("instead")
        if (replaces) store.withdraw(before.map { it.id }, now(), Reconcile.BY_PERSON)
        ledger.addNewest(listOf(if (before.any { it.id == o.id } || o.id in store.withdrawnAmong(listOf(o.id))) o.copy(id = UUID.randomUUID().toString().take(20)) else o))
        changed()
        return buildJsonObject { put("id", store.ofSource(Mine.ME, day.toEpochDays().toLong(), day.toEpochDays().toLong()).last { it.key == key && it.isActive }.id) }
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
        return mine { it.copy(marks = (it.marks + m).sortedBy(Mark::from)) }
    }

    private fun word(a: JsonObject): JsonElement {
        val x = a.text("a"); val y = a.text("b")
        return mine { m ->
            val rest = m.words.filterNot { it.about(x, y) }
            m.copy(words = a.maybe("say")?.let { rest + LinkWord(x, y, LinkWord.Say.valueOf(it.uppercase()), a.maybe("reason")) } ?: rest)
        }
    }

    /** Steps between two looks at the phone's own counter. While the app was asleep that is one long stretch, and the engine says so. */
    private fun steps(a: JsonObject): JsonElement {
        val from = a.getValue("from").jsonPrimitive.longOrNull ?: throw CannotRead("unknown"); val until = a.getValue("until").jsonPrimitive.longOrNull ?: throw CannotRead("unknown")
        val n = a.number("n") ?: 0.0
        if (until <= from || until > now() + 60_000 || n < 0 || n > (until - from) / 1000.0 * 5) throw CannotRead("unlikely")
        val ledger = if (sample == null) ledger else Ledger(own, "ebbflow-touch $version", zone, clock)
        ledger.add(listOf(Observation.of("steps", from, n, "count", Resolution.SAMPLE, STEPS_SRC, zone().id, untilMs = until, algo = "step-counter/1", app = "ubuntu-touch", deviceKind = DeviceKind.PHONE)))
        if (sample != null) { ledger.settleChanged(); return DONE }
        return changed()
    }

    // Files.

    private fun look(file: File): JsonElement = buildJsonObject { put("kind", Files.recognise(file).name.lowercase()) }

    private fun bring(file: File, pass: String?): JsonElement {
        if (sample != null) throw CannotRead("sample")
        val kind = Files.recognise(file)
        val before = own.counts().values.sum()
        var skipped = 0; var left = emptySet<String>()
        when (kind) {
            FileKind.EBBFLOW -> left = restore { file.inputStream().buffered() }
            FileKind.LOCKED -> {
                val word = pass ?: throw CannotRead("locked")
                left = restore { Age.decrypt(file.inputStream().buffered(), word.toCharArray()) }
            }
            else -> {
                val read = Files.read(file, ZoneId.of(zone().id), cache, now())
                if (read.readings.isEmpty()) throw CannotRead("empty")
                skipped = read.skipped
                val names = read.readings.mapNotNull { o -> o.device?.let { SourceRef.of(o).deviceId to it } }.toMap()
                // Bringing a file in again is a yes to what was taken out before.
                own.putBack(read.readings.first().src)
                own.together { ledger.addNewest(read.readings, names) }
                ledger.settleChanged()
            }
        }
        declareHabits(); changed()
        val span = own.span()
        return buildJsonObject {
            put("kind", kind.name.lowercase()); put("added", own.counts().values.sum() - before); put("skipped", skipped); put("left", JsonArray(left.map { JsonPrimitive(Signals.kindOf(it).label) }))
            span?.let { put("from", DayNames.date(dayOf(it.first), ledger.today())); put("until", DayNames.date(dayOf(it.last), ledger.today())) }
        }
    }

    /**
     * Reads an export or an opened backup through once, and then keeps it. A sensitive signal that is off stays out: by the choices
     * made here, or by the file's own on a phone where nothing was chosen yet. Which ones were left out.
     */
    private fun restore(open: () -> InputStream): Set<String> {
        var theirs = emptySet<String>()
        open().use { RepoImport().read(it.asByteSource(), object : RepoImport.Keeper { override fun state(state: EbbflowState) { theirs = state.mine?.open.orEmpty() } }) }
        val into = Without(own, off(if (own.text(Ledger.MINE) != null) ledger.mine.open else theirs))
        open().use { Ledger(into, "ebbflow-touch $version", zone, clock).restore(it.asByteSource()) }
        ledger = Ledger(own, "ebbflow-touch $version", zone, clock)
        return into.left.keys
    }

    /** The whole record as one file for the window to hand on: locked with [pass], or open. */
    private fun write(pass: String?): JsonElement {
        if (sample != null) throw CannotRead("sample") // the engine takes no made-up readings back
        if (pass != null && pass.length < MIN_PASS) throw CannotRead("short")
        val folder = File(cache, "out").apply { deleteRecursively(); mkdirs() }
        val file = File(folder, "ebbflow-${ledger.today()}.repo.zip" + if (pass != null) ".age" else "")
        val out = file.outputStream().buffered().let { if (pass == null) it else Age.encrypt(it, pass.toCharArray()) }
        ZipSink(out).use { Ledger(Without(own, off(ledger.mine.open)), "ebbflow-touch $version", zone, clock).export(it, off(ledger.mine.open)) }
        // A backup that was never opened is a hope. Open it the way a restore would.
        val sum = file.inputStream().buffered().let { if (pass == null) it else Age.decrypt(it, pass.toCharArray()) }.use { RepoImport().read(it) }
        return buildJsonObject { put("file", file.path); put("readings", sum.readings); put("bytes", file.length()) }
    }

    override fun close() { sample?.close(); own.close() }

    companion object {
        private const val SAMPLE = "touch.sample"; private const val BACKED = "touch.backed"; private const val OPENED = "touch.opened"; private const val MADE = "touch.made"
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
            is java.sql.SQLException -> if (e.errorCode == 13) "full" else "broken"
            is java.io.IOException -> if (e.message?.contains("No space") == true) "full" else "damaged"
            else -> "broken"
        }

        internal fun JsonObject.maybe(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
        internal fun JsonObject.text(name: String): String = maybe(name) ?: throw CannotRead("unknown", name)
        internal fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.doubleOrNull
        internal fun JsonObject.flag(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull ?: false
        internal fun JsonObject.day(name: String): LocalDate? = maybe(name)?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    }
}
