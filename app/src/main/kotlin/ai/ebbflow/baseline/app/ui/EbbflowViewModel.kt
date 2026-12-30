package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ingest.FeedSource
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.now.NowStore
import ai.ebbflow.baseline.app.service.Mw75StreamingService
import ai.ebbflow.baseline.app.rhythm.Backup
import ai.ebbflow.baseline.app.rhythm.Reminders
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.rhythm.Shared
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Habits
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.NotARecord
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.Signals
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.localTime
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.database.sqlite.SQLiteFullException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** A few words after something was done, and how to take it back. */
class Told(val text: String, val undo: (suspend () -> Unit)? = null, /** Done to the samples: it can't be taken back in the person's own record. */ val sample: Boolean = false)

/** Holds where the person is and turns the repository's state into what the screens read. */
class EbbflowViewModel(app: Application) : AndroidViewModel(app) {
    val repo = RhythmRepository.get(app)
    private val backups = Backup(app)
    private val now = NowStore.get(app)

    val room = MutableStateFlow(Room.TODAY)
    val pages = MutableStateFlow<List<Place>>(emptyList())
    val evening = MutableStateFlow(false)
    /** The day the evening's questions are about, when a reminder asked them: after midnight that is yesterday. */
    var eveningDay: Long? = null
    val told = MutableStateFlow<Told?>(null)
    /** Counts the taps from outside that ask for today. */
    val toToday = MutableStateFlow(0)

    private val busy = MutableStateFlow(false)
    private val incoming = MutableStateFlow<Incoming?>(null)
    /** Bumped when something outside the record changed: a permission, a backup, an app that was installed. */
    private val turn = MutableStateFlow(0)
    private var picked: Pair<Uri, CharArray?>? = null

    val scene: StateFlow<Scene> = combine(repo.state, busy, incoming, turn, now.kept) { s, b, i, _, _ -> scene(s, b, i) }.stateIn(viewModelScope, SharingStarted.Eagerly, scene(repo.state.value, false, null))

    private var opened = false
    // Above init, which already uses it.
    /** A full phone must not close the app: what is there can still be read and exported. */
    private val full = CoroutineExceptionHandler { _, e -> if (isFull(e) || generateSequence(e) { it.cause }.any { it is java.io.IOException }) say("This phone is full. Not saved.") else throw e }

    init { run { repo.redraw(); opened = true; repo.sync() } }

    /** Not in this screen's own scope: a habit tapped just before Ebbflow is swiped away is still written. */
    private fun run(what: suspend CoroutineScope.() -> Unit) { repo.scope.launch(full, block = what) }
    fun say(text: String?, undo: (suspend () -> Unit)? = null) { told.value = text?.let { Told(it, undo, repo.sampleMode) } }
    fun undo() { val t = told.value; told.value = null; t?.undo?.let { u -> run { if (repo.sampleMode == t.sample) u() } } }

    fun go(to: Place) { told.value = null; pages.value += to }
    fun back() { pages.value = pages.value.dropLast(1) }
    fun home(to: Room = Room.TODAY) { pages.value = emptyList(); room.value = to }

    fun start() = run { repo.start() }
    fun refresh() = run { repo.refreshSources(); turn.value++ }
    /** Every time the app is looked at, and now and then while it stays open. */
    fun catchUp() = run { if (opened) repo.catchUp(); turn.value++ }
    fun sync() = run { repo.sync(); turn.value++ }
    fun samples(on: Boolean) = run { told.value = null; if (on) repo.enterSample() else { repo.leaveSample(); home(); repo.sync(); return@run }; home() }

    fun leaveSamplesFor(then: () -> Unit) = run { told.value = null; repo.leaveSample(); then(); repo.sync() }

    fun change(say: String?, by: (Mine) -> Mine) = run { val was = repo.change(by); if (say != null) say(say) { repo.change { was } } else if (told.value?.undo != null) told.value = null }
    /** What was tapped and isn't on the screen yet: a second tap on the same thing is impatience, not a second glass. */
    private val tapped = HashSet<Triple<String, LocalDate, Double?>>()
    fun log(h: Habit, day: LocalDate, value: Double?) = run {
        val t = Triple(h.id, day, value); if (!tapped.add(t)) return@run
        try { write(h, day, value) } finally { tapped -= t }
    }
    private suspend fun write(h: Habit, day: LocalDate, value: Double?) {
        val d = now(day); val was = if (Habits.single(h)) repo.logged(h, d) else emptyList(); val o = repo.log(h, d, value)
        if (h.how == HabitHow.AMOUNT) say(Say.size(h.key, o.value)) { repo.takeBack(o); if (was.isNotEmpty()) repo.putBack(was) }
    }
    fun unlog(h: Habit, day: LocalDate) = run { val gone = repo.unlog(h, now(day)); if (gone.isEmpty()) say("Not written by you") else if (h.how != HabitHow.DONE) say("Cleared") { repo.putBack(gone) } }
    /** What the screen calls today is today, also when midnight passed while it was open. */
    private fun now(day: LocalDate): LocalDate = if (day == repo.state.value.a?.today && !(evening.value && eveningDay != null)) repo.today() else day
    fun hush(id: String) = run { repo.hush(id) }
    fun drop(key: String) = run { repo.dropKept(key); say("Deleted") }
    fun rules(by: (SourceRules) -> SourceRules) = run { val was = repo.changeRules(by); say("Settled again") { repo.changeRules { was } } }
    fun select(key: String, on: Boolean) = run { repo.select(key, on) }
    fun stop(id: String) = run { repo.withdraw(id); turn.value++; say("Stopped") }
    fun reconnect(id: String) = run { repo.reconnect(id); turn.value++ }
    fun watchPhone() = run { repo.watchPhone(); turn.value++ }

    // Files.

    private val files get() = getApplication<Application>().contentResolver

    /** Over a file that was there already, nothing of the old one may be left at the end. */
    private fun fresh(uri: Uri) = runCatching { files.openOutputStream(uri, "wt") }.getOrNull() ?: files.openOutputStream(uri)!!

    fun export(uri: Uri) = run {
        val ok = runCatching { withContext(Dispatchers.IO) { fresh(uri) }.use { repo.writeRecord(it) } }.isSuccess
        say(if (ok) "Saved" else "Couldn't write there")
    }

    fun saveNormal(uri: Uri) = run {
        if (repo.sampleMode) { say("Samples are never saved"); return@run }
        val text = repo.state.value.a?.snapshot?.baseline?.copy(supersedes = null)?.toJson() ?: return@run
        val ok = runCatching { withContext(Dispatchers.IO) { fresh(uri).use { it.write(text.toByteArray()) } } }.isSuccess
        say(if (ok) "Saved" else "Couldn't write there")
    }

    private fun backing(what: suspend () -> Boolean) = run { busy.value = true; val ok = runCatching { what() }.getOrDefault(false); busy.value = false; turn.value++; say(if (ok) "Backed up" else "Not written") }
    /** Typed before the folder is picked. It waits here, not in what Android keeps on disk while the picker is open. */
    var passphrase: String? = null
    fun backupStart(folder: Uri) { val pass = passphrase; passphrase = null; if (pass == null) say("Type the passphrase again") else backupStart(folder, pass) }
    private fun backupStart(folder: Uri, pass: String) = backing { backups.start(folder, pass.toCharArray()) }
    fun backupNow() = backing { backups.run() }
    fun backupStop() { backups.stop(); turn.value++; say("Off. Your files stay.") }

    /** Samples are made up and go without a word: what comes in belongs to the person's own record. */
    fun restoreFrom(uri: Uri) = run { told.value = null; if (repo.sampleMode) repo.leaveSample(); picked = uri to null; look() }
    fun restoreUnlock(pass: String) { picked = picked?.copy(second = pass.toCharArray()); look() }
    fun restoreCancel() { picked = null; incoming.value = null }

    private fun open(uri: Uri) = files.openInputStream(uri) ?: throw NotARecord("Couldn't open that file")

    private fun look() = run {
        val (uri, pass) = picked ?: return@run; incoming.value = Incoming.Working
        val was = picked
        runCatching { repo.check({ open(uri) }, pass) }.onSuccess { s ->
            if (picked !== was) return@run // They went back, or chose another file.
            val zone = TimeZone.currentSystemDefault(); fun day(ms: Long) = localTime(ms, zone).date
            incoming.value = Incoming.Found(s.readings, s.firstMs?.let { f -> s.lastMs?.let { l -> Say.days(day(f), day(l), day(System.currentTimeMillis())) } } ?: "", s.baselines)
        }.onFailure { if (picked === was) trouble(it) }
    }

    fun restoreGo() = run {
        val (uri, pass) = picked ?: return@run; incoming.value = Incoming.Working
        runCatching { repo.restore({ open(uri) }, pass) }.onSuccess { r -> restoreCancel(); home(); say(if (r.leftOut.isEmpty()) "Restored" else "Restored without ${r.leftOut.keys.joinToString(", ") { Signals.kindOf(it).label.lowercase() }}, off here"); repo.sync() }.onFailure(::trouble)
    }

    private fun isFull(e: Throwable) = generateSequence(e) { it.cause }.any { it is SQLiteFullException || it.message.orEmpty().contains("ENOSPC") }

    private fun trouble(e: Throwable) {
        incoming.value = when (e) { is RhythmRepository.Locked -> Incoming.Locked(false); is Age.WrongPassphrase -> Incoming.Locked(true); else -> null }
        if (incoming.value == null) { picked = null; say(if (e is NotARecord || e is Age.Damaged) e.message ?: "Couldn't read it" else if (isFull(e)) "This phone is full. Not restored." else "Couldn't read it") }
    }

    /** Whoever may follow the live reading hears of it at once. */
    fun follow(pkg: String, on: Boolean) = now.share(pkg, on)
    fun deleteAll() = run { told.value = null; Mw75StreamingService.stop(getApplication()); now.clear(); repo.deleteEverything(); turn.value++; home() }

    // What the screens read.

    private fun scene(s: RhythmState, busy: Boolean, incoming: Incoming?): Scene {
        val app = getApplication<Application>(); val src = s.sources; val b = backups.status()
        return Scene(s.a, s.habits, s.firstLook, s.names::of, s.names::kindOf, s.names.devices.sorted(), rows(src), extras(src), s.undecided(),
            BackupRow(b.on, b.folder, b.lastMs?.let { ms -> localTime(ms, TimeZone.currentSystemDefault()).let { t -> Say.near(t.date, s.a?.today ?: t.date) + " " + Say.clock(t.hour * 60 + t.minute) } }, b.problem, busy),
            incoming, s.started, s.sample, s.syncing, Reminders.allowed(app), RhythmRepository.VERSION, Shared.readers(app), followers = now.readers(), following = now.kept.value.apps.keys.filter(now::allowed).toSet(), quiet = src.quiet)
    }

    private fun rows(s: RhythmState.Sources): List<SourceRow> = buildList {
        fun state(id: String, allowed: Boolean) = if (id in s.off) SourceRow.State.STOPPED else if (allowed) SourceRow.State.ON else SourceRow.State.OFF
        fun n(id: String) = s.counts[id] ?: 0L
        // Android and the apps keep the days between; what Ebbflow notes itself has none.
        fun String?.or(id: String) = if (id in s.off) (if (id == SourceIds.USAGE) "Reads about the last week too" else "Reads the days between too") else this
        add(SourceRow(SourceIds.HEALTH, "Health Connect", if (s.healthConnect == HealthConnectSource.Status.UNAVAILABLE) SourceRow.State.MISSING else state(SourceIds.HEALTH, s.health.any { it in HealthConnectSource.PERMISSIONS || it in HealthConnectSource.MORE }), n(SourceIds.HEALTH),
            when { s.healthConnect == HealthConnectSource.Status.NEEDS_UPDATE -> "Needs an update"; n(SourceIds.HEALTH) > 0 -> null; s.healthOn && !repo.lookedThrough() -> "Reading"; s.healthOn -> "Nothing in it yet. Switch on Health Connect in your watch's app."; else -> "Sleep, steps, heart, workouts" }.or(SourceIds.HEALTH)))
        add(SourceRow(SourceIds.USAGE, "Phone use", state(SourceIds.USAGE, s.usageAllowed), n(SourceIds.USAGE), "Which app, when".takeIf { n(SourceIds.USAGE) == 0L }.or(SourceIds.USAGE)))
        add(SourceRow(SourceIds.PHONE, "Phone state", state(SourceIds.PHONE, repo.watchesPhone()), n(SourceIds.PHONE), if (SourceIds.PHONE in s.off) "Not noted while stopped" else "Sound, Do Not Disturb, theme".takeIf { n(SourceIds.PHONE) == 0L }))
        if (n(SourceIds.EEG) > 0 || SourceIds.EEG in s.off) add(SourceRow(SourceIds.EEG, "Headset minutes", state(SourceIds.EEG, true), n(SourceIds.EEG)))
        // An app that is gone from this phone, or a source only a backup told of, can still have a past here, to hide and to bring back.
        val gone = (s.off + s.counts.filterValues { it > 0 }.keys).filter { id -> id.startsWith("src:") || (id.startsWith("feed:") && s.feeds.none { it.installedPackage?.let(SourceIds::feed) == id }) }
        gone.forEach { id ->
            val from = id.substringAfter(':'); val label = if (id.endsWith("healthkit")) "Apple Health" else FeedSource.PRODUCERS.firstOrNull { from in it.packages }?.name ?: from.substringAfterLast(':').substringAfterLast('.')
            add(SourceRow(id, label, if (id in s.off) SourceRow.State.STOPPED else SourceRow.State.MISSING, n(id), if (id.startsWith("src:")) "From your backup" else if (id in s.off) "Not on this phone" else null))
        }
        s.feeds.filter { f -> f.installedPackage != null || f.producer.packages.none { SourceIds.feed(it) in gone } }.forEach { f -> val pkg = f.installedPackage; val id = pkg?.let(SourceIds::feed); add(SourceRow(id ?: f.producer.name, f.producer.name, if (id == null || (f.old && id !in s.off)) SourceRow.State.MISSING else state(id, f.granted), id?.let(::n) ?: 0L, if (f.old) SourceRow.UPDATE else null.or(id.orEmpty()))) }
    }

    private fun extras(s: RhythmState.Sources): List<SourceRow> = if (!s.healthOn && !(s.health.isNotEmpty() && SourceIds.HEALTH !in s.off)) emptyList() else buildList {
        fun add(id: String, label: String, on: Boolean, hint: String? = null) { if (!on) add(SourceRow(id, label, SourceRow.State.OFF, hint = hint)) }
        val rest = HealthConnectSource.NAMES.filter { it.first !in s.health }
        add(REST, rest.take(3).joinToString(", ") { it.second } + if (rest.size > 3) " and ${rest.size - 3} more" else "", rest.isEmpty(), "Not allowed yet")
        add(MORE, "Water, breathing, oxygen", repo.healthSource.offered().all { it in s.health || it !in HealthConnectSource.MORE }, "And floors, skin, caffeine, calm")
        if (HealthConnectSource.HISTORY in s.extras) add(HISTORY, "Older than a month", HealthConnectSource.HISTORY in s.health, "Up to two years")
        if (HealthConnectSource.IN_BACKGROUND in s.extras) add(CLOSED, "While Ebbflow is closed", HealthConnectSource.IN_BACKGROUND in s.health)
    }

    companion object { const val REST = "hc:rest"; const val MORE = "hc:more"; const val HISTORY = "hc:history"; const val CLOSED = "hc:closed" }
}
