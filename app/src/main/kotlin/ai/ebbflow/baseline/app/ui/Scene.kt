package ai.ebbflow.baseline.app.ui

import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.DayLines
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitsView
import ai.ebbflow.rhythm.LifeGraph
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.RulesPreview
import ai.ebbflow.rhythm.SourceRules
import ai.ebbflow.rhythm.TodayView
import kotlinx.datetime.LocalDate

/*
 * What the screens read and what they can ask for. Nothing in `ui/kit` and `ui/rooms` knows Android beyond
 * Compose, so every screen can be drawn and looked at without a phone.
 */

/** Where someone is. A room keeps its own place; pages stack on top of it. */
sealed interface Place {
    data class Measure(val key: String, val day: Long) : Place
    data class Link(val a: String, val b: String, val lag: Int) : Place
    data class Test(val id: String) : Place
    data class NewTest(val from: String? = null, val result: String? = null, /** The link's own: 1 when the second thing comes a day later. */ val lag: Int? = null) : Place
    data class EditHabit(val id: String?) : Place
    data class Days(val day: Long, val until: Long? = null, val mark: String? = null) : Place
    data class Thing(val id: String) : Place
    data class Rule(val key: String) : Place
    data object Settings : Place
    data object Sources : Place
    data object Signals : Place
    data object Backup : Place
    data object Restore : Place
    data object Sensitive : Place
    data object Sharing : Place
    data object Privacy : Place
    data object Delete : Place
    data object Recorder : Place
    data object Teach : Place
}

enum class Room(val label: String) { TODAY("Today"), TIME("Time"), HABITS("Habits"), GRAPH("Graph") }

/** A source of readings, as Settings lists it. */
data class SourceRow(val id: String, val label: String, val state: State, val count: Long = 0, /** At most five words. */ val hint: String? = null) {
    enum class State { ON, /** It can be allowed. */ OFF, /** Withdrawn by the person. */ STOPPED, MISSING }
    companion object { const val UPDATE = "Needs an update" }
}

data class BackupRow(val on: Boolean = false, val folder: String? = null, val last: String? = null, val problem: String? = null, val busy: Boolean = false)

/** An export or a backup on its way in. */
sealed interface Incoming {
    data object Working : Incoming
    data class Locked(val wrong: Boolean) : Incoming
    data class Found(val readings: Int, val days: String, val files: Int) : Incoming
}

data class Scene(
    val a: Analysis?, val habits: HabitsView?, val firstLook: TodayView? = null,
    val nameOf: (String) -> String = { it.substringAfter(':') }, val kindOf: (String) -> DeviceKind = { DeviceKind.UNKNOWN }, val devices: List<String> = emptyList(),
    val sources: List<SourceRow> = emptyList(), val extras: List<SourceRow> = emptyList(), val undecided: Pair<String, String>? = null,
    val backup: BackupRow = BackupRow(), val incoming: Incoming? = null,
    val started: Boolean = true, val sample: Boolean = false, val syncing: Boolean = false, val reminders: Boolean = false, val version: String = "",
    /** Apps of A System of Cells on this phone that may read the normal and the links, by package. */
    val readers: List<Pair<String, String>> = emptyList(),
    /** Apps that ask to follow the live reading, and those switched on. */
    val followers: List<Pair<String, String>> = emptyList(), val following: Set<String> = emptySet(),
    /** Sources Today doesn't ask about any more. */
    val quiet: Set<String> = emptySet(),
)

/** Everything a screen can ask for. The preview answers with nothing. */
interface Acts {
    fun go(to: Place) {}
    fun back() {}
    fun start() {}
    fun samples(on: Boolean) {}
    /** Allow, or stop, a source: opens Android's own question or its settings. */
    fun allow(id: String) {}
    fun stop(id: String) {}
    fun refresh() {}

    /** [say] is the few words shown with Undo. */
    fun change(say: String?, by: (Mine) -> Mine) {}
    fun log(h: Habit, day: LocalDate, value: Double?) {}
    fun unlog(h: Habit, day: LocalDate) {}
    /** Worked out from the rules as they are then, not as the screen last saw them. */
    fun rules(by: (SourceRules) -> SourceRules) {}
    fun select(key: String, on: Boolean) {}

    suspend fun lines(day: LocalDate, key: String? = null): DayLines? = null
    suspend fun graph(a: Analysis): LifeGraph = LifeGraph.of(a)
    /** Removes for good what is kept of a sensitive signal that is off. */
    fun drop(key: String) {}
    /** Not now: Today stops asking for this source. */
    fun hush(id: String) {}
    suspend fun preview(r: SourceRules): List<RulesPreview> = emptyList()

    fun export() {}
    fun saveNormal() {}
    fun backupStart(passphrase: String) {}
    fun backupNow() {}
    fun backupStop() {}
    fun restorePick() {}
    fun restoreUnlock(passphrase: String) {}
    fun restoreGo() {}
    fun restoreCancel() {}
    fun remind() {}
    fun deleteAll() {}
    /** Lets an app follow the live reading, or not any more. */
    fun follow(pkg: String, on: Boolean) {}
}
