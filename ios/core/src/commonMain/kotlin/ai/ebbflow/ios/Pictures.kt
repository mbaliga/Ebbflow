package ai.ebbflow.ios

import ai.ebbflow.rhythm.Checkin
import ai.ebbflow.rhythm.FoundHabit
import ai.ebbflow.rhythm.HabitIdea
import ai.ebbflow.rhythm.HabitRow
import ai.ebbflow.rhythm.LinkView
import ai.ebbflow.rhythm.TestView
import kotlinx.serialization.Serializable

// What the iPhone draws beside the engine's own views. All of it crosses to Swift as JSON.

/** One device in the person's record. [texture] is the same on every screen. */
@Serializable
data class DeviceRow(val id: String, val name: String, val kind: String, val texture: Int, /** Days it was used, of the last ones the signal has. */ val used: Int = 0, val of: Int = 0, val main: Boolean = false, val out: Boolean = false)

@Serializable
data class Piece(/** Hours since the day began. */ val from: Double, val until: Double, val texture: Int = 0, val device: String? = null, val why: String? = null, val at: Long = 0, val end: Long = 0)

@Serializable
data class Lane(val id: String, val name: String, val texture: Int, val pieces: List<Piece>, val roughly: Boolean = false)

/** A device's own count for a day: used, or set beside the one that was. */
@Serializable
data class Part(val name: String, val texture: Int, val text: String, val used: Boolean, val same: Boolean = false)

@Serializable
data class DayPicture(
    val day: Long, val title: String, val length: Double, val now: Double?,
    val key: String, val keys: List<Name>, val devices: List<Lane>, val settled: Lane?, val phone: List<Lane>,
    /** 0 to 1 of the busiest hour. */
    val hours: List<Double?>, val text: String, val parts: List<Part>, val certainty: String?, val overlaps: Boolean,
    val aloud: String,
)

@Serializable
data class Name(val key: String, val label: String)

@Serializable
data class LinkPicture(val view: LinkView, val dots: List<Pair2>, val x: String, val y: String, val testable: Boolean, val idea: String?)
@Serializable
data class Pair2(val x: Double, val y: Double)

@Serializable
data class RulePicture(val key: String, val label: String, val devices: List<DeviceRow>, val overlap: String, val level: Boolean, val own: Boolean, val info: String)

@Serializable
data class SignalRow(val key: String, val label: String, val category: String, val on: Boolean, val sensitive: Boolean, val hidden: Boolean, /** Days that are still here of one that is off, as `12 days`. */ val kept: String? = null)

/** Somewhere readings came from. A stopped one is not read, and what it said is hidden. */
@Serializable
data class SourceRow(val src: String, val name: String, val readings: String, val stopped: Boolean)

@Serializable
data class NormalRow(val key: String, val label: String, val text: String)

@Serializable
data class NormalPicture(val dates: String, val rows: List<NormalRow>)

@Serializable
data class SettingsPicture(
    val devices: List<DeviceRow>, val main: String?, val order: List<Name>, val leaders: Map<String, String>, val measures: List<Name>, val ruled: List<String>,
    val signals: List<SignalRow>, val normal: NormalPicture?, val readings: Long, val since: String?, val latitude: Int?, val checkin: Boolean, val checkinAt: Int,
    val sources: List<SourceRow>,
)

@Serializable
data class TestPlan(val ideas: List<Idea>, val lengths: List<Int>)
@Serializable
data class Idea(val change: String, val from: String?, val results: List<Result>)
@Serializable
data class Result(val key: String, val label: String, /** 1 for a night, which is filed under the day it ends on. */ val lag: Int, /** What a test of each length would notice. */ val notice: List<String?>)

/** What a file holds, before anything of it is kept. */
@Serializable
data class Found(/** `ok`, `locked`, `wrong` or `bad`. */ val state: String, val readings: Int = 0, val dates: String = "")

/** What a restore did not show: names of what stays hidden, and of what stays stopped. */
@Serializable
data class Restored(val ok: Boolean, val hidden: List<String> = emptyList(), val stopped: List<String> = emptyList())

/** A week of habits. [today] is -1 in a week that is over. */
@Serializable
data class HabitsPicture(
    val week: Long, val today: Int, val title: String, val rows: List<HabitRow>, val found: List<FoundHabit>, val tests: List<TestView>, val ideas: List<HabitIdea>, val checkin: Checkin,
    /** Habits with a reminder. */
    val reminding: List<String>, val asks: List<Ask>,
)

/** A day of a test the person can still speak about: today, or yesterday until it is answered. */
@Serializable
data class Ask(val test: String, val day: Long, val yesterday: Boolean, /** Whether the change was due. */ val on: Boolean, val did: Boolean?)

/** Signals [same] as one could be, and those joined to it already. */
@Serializable
data class Joins(val same: List<Name>, val joined: List<Name>)

/** One of the engine's nudges, ready for the phone to hold. */
@Serializable
data class Reminder(val id: String, val text: String, val at: Long)
