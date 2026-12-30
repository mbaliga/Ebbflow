package ai.ebbflow.baseline.app.widget

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.rhythm.Say
import ai.ebbflow.rhythm.dayOf

/*
 * What each widget says for each state. Plain values, so every state is tested without a phone; `Widgets.kt` turns them into a picture.
 */

/** Where a press leads. */
sealed interface Press {
    /** Shows what this widget hides, or hides it again. Changes nothing else. */
    data object Switch : Press
    /** Opens a screen: one of [ai.ebbflow.baseline.app.ui.MainActivity]'s own words. */
    data class Open(val to: String) : Press
    /** Writes a habit down for today, as a tap in the app does. */
    data class Log(val habit: String) : Press
}

/** The small pictures. A state is told by shape and by word. */
enum class Mark { CELL, CELL_OPEN, DAY, NIGHT, HEADSET, HEADSET_OPEN, RECORD, EYE, TIME, GO }

data class Line(val title: String, val sub: String, val mark: Mark?, val press: Press?)
data class Key(val mark: Mark, val name: String, val main: Boolean, val press: Press)

data class Words(
    val label: String, val title: String, val body: String = "", val asOf: String = "",
    val lines: List<Line> = emptyList(), val inAll: Int = 0,
    val keys: List<Key> = emptyList(), val mark: Mark, val says: String, val press: Press,
)

/** The app's own words, from its string resources, and its way to write a moment. */
class Voice(val say: (Int, Array<out Any>) -> String, val at: (Long) -> String) {
    operator fun get(id: Int, vararg with: Any): String = say(id, with)
}

object Speak {
    // Where presses lead. The same words as MainActivity's, which ignores any other.
    const val TODAY = "today"; const val EVENING = "evening"; const val HEADSET = "headset"; const val SOURCES = "sources"; const val TIME = "time"; const val HABITS = "habits"

    private fun words(label: String, title: String, mark: Mark, press: Press, body: String = "", asOf: String = "", lines: List<Line> = emptyList(), keys: List<Key> = emptyList(), inAll: Int = lines.size, says: List<String> = emptyList()) =
        Words(label, title, body, asOf, lines, inAll, keys, mark, (listOf(label, title, body, asOf) + lines.map { it.title + if (it.sub.isEmpty()) "" else ", " + it.sub } + says).filter { it.isNotEmpty() }.joinToString(". "), press)

    private fun open(v: Voice, name: Int, mark: Mark, to: String, main: Boolean = false) = Key(mark, v[name], main, Press.Open(to))

    fun trouble(v: Voice) = words(v[R.string.app_name], v[R.string.w_trouble], Mark.CELL_OPEN, Press.Open(TODAY), v[R.string.w_trouble_more])

    /** The states in which there is nothing of the person's to show or to hide. */
    private fun without(v: Voice, label: String, mark: Mark, f: Facts?): Words? = when {
        f == null -> words(label, v[R.string.w_unread], mark, Press.Open(TODAY), v[R.string.w_unread_more])
        !f.started -> words(label, v[R.string.w_unstarted], mark, Press.Open(TODAY), v[R.string.w_unstarted_more])
        f.sample -> words(label, v[R.string.w_samples], mark, Press.Open(TODAY), v[R.string.w_samples_more])
        else -> null
    }

    /** A home screen is seen by whoever holds the phone: nothing of a day or a night until the person presses Show, on this widget. */
    private fun hidden(v: Voice, label: String, mark: Mark, open: Key) =
        words(label, v[R.string.w_hidden], mark, Press.Switch, keys = listOf(Key(Mark.EYE, v[R.string.w_show], true, Press.Switch), open), says = listOf(v[R.string.w_press_show]))

    fun log(v: Voice, f: Facts?, shown: Boolean, day: Long): Words {
        val label = v[R.string.w_log]; without(v, label, Mark.CELL_OPEN, f)?.let { return it }; f!!
        if (f.habits.isEmpty()) return words(label, v[R.string.w_no_habits], Mark.CELL_OPEN, Press.Open(HABITS), v[R.string.w_no_habits_more], keys = listOf(open(v, R.string.w_habits, Mark.CELL, HABITS, true)))
        if (!shown) return hidden(v, label, Mark.CELL_OPEN, open(v, R.string.log, Mark.CELL, EVENING))
        // On a new day nothing is written down yet, whatever the record last left here.
        val rows = if (f.day == day) f.habits else f.habits.map { it.copy(done = false, text = null) }; val n = rows.count { it.done }
        return words(label, v[R.string.w_logged, n], if (n == 0) Mark.CELL_OPEN else Mark.CELL, Press.Switch, asOf = v[R.string.w_hide],
            lines = rows.map { h -> Line(h.label, if (h.done) h.text ?: v[R.string.done] else v[R.string.w_not_yet], if (h.done) Mark.CELL else Mark.CELL_OPEN, if (h.opens) Press.Open(EVENING) else Press.Log(h.id)) },
            says = listOf(v[R.string.w_press_log], v[R.string.w_press_hide]))
    }

    fun today(v: Voice, f: Facts?, shown: Boolean, day: Long): Words {
        val label = v[R.string.w_today]; without(v, label, Mark.DAY, f)?.let { return it }; f!!
        val go = open(v, R.string.w_open, Mark.GO, TODAY)
        if (!shown) return hidden(v, label, Mark.DAY, go)
        if (f.day != day || f.today.isEmpty()) return words(label, v[R.string.w_no_readings], Mark.DAY, Press.Switch, asOf = v.at(f.readMs), keys = listOf(go), says = listOf(v[R.string.w_press_hide]))
        // One of them stands for all where there is room for one line only.
        val first = f.today.firstOrNull { it.key == "steps" } ?: f.today.first(); val rest = f.today - first
        return words(label, "${first.text} ${Say.inline(first.label)}", Mark.DAY, Press.Switch, asOf = v.at(f.readMs), lines = rest.map { Line(it.text, it.label, null, Press.Open(TODAY)) })
            .copy(says = (listOf(label) + f.today.map { it.aloud } + v[R.string.w_as_of, v.at(f.readMs)] + v[R.string.w_press_reading] + v[R.string.w_press_hide]).joinToString(". "))
    }

    fun night(v: Voice, f: Facts?, shown: Boolean, day: Long): Words {
        val label = v[R.string.w_night]; without(v, label, Mark.NIGHT, f)?.let { return it }; f!!
        if (f.nights.isEmpty()) return words(label, v[R.string.w_no_sleep], Mark.NIGHT, Press.Open(SOURCES), v[R.string.w_no_sleep_more], keys = listOf(open(v, R.string.w_sources, Mark.GO, SOURCES, true)))
        val time = open(v, R.string.w_time, Mark.TIME, TIME)
        if (!shown) return hidden(v, label, Mark.NIGHT, time)
        val last = f.nights.last(); val mid = last.mid?.let { v[R.string.w_middle, Say.clock(it)] }.orEmpty(); val now = dayOf(day)
        val told = v[R.string.w_press_hide]; val nights = f.nights.dropLast(1).reversed().joinToString(", ") { "${Say.near(dayOf(it.day), now)} ${Say.aloud("sleep.minutes", it.minutes.toDouble())}" }
        return if (last.day == day) words(label, Say.minutes(last.minutes.toDouble()), Mark.NIGHT, Press.Switch, mid, v.at(f.readMs), keys = listOf(time))
            .copy(says = listOf(label, Say.aloud("sleep.minutes", last.minutes.toDouble()), mid, if (nights.isEmpty()) "" else v[R.string.w_nights_before, nights], told).filter { it.isNotEmpty() }.joinToString(". "))
        // An older night never stands under the words "last night" as if it were that one.
        else words(label, v[R.string.w_no_night], Mark.NIGHT, Press.Switch, v[R.string.w_latest, Say.near(dayOf(last.day), now), Say.minutes(last.minutes.toDouble())], v.at(f.readMs), keys = listOf(time), says = listOf(told))
    }

    /** Not hidden: that a headset is on says nothing about the person. Its name, which they may have chosen, is not told. */
    fun headset(v: Voice, l: LinkFact?, phase: StreamPhase): Words {
        val on = phase == StreamPhase.STREAMING
        val title = v[when (phase) { StreamPhase.STREAMING -> R.string.w_linked; StreamPhase.SCANNING -> R.string.w_looking; StreamPhase.ACTIVATING, StreamPhase.CONNECTING_RFCOMM -> R.string.w_connecting; StreamPhase.ERROR -> R.string.w_no_link; StreamPhase.IDLE, StreamPhase.STOPPED -> R.string.w_not_linked }]
        // A battery is as old as its reading, so it never stands without its time.
        val battery = l?.battery?.let { listOf(Line(v[R.string.w_battery, it], v.at(l.readMs), null, null)) }.orEmpty()
        val body = if (phase == StreamPhase.ERROR) v[R.string.w_no_link_more] else if (battery.isEmpty()) v[R.string.w_no_battery] else ""
        val since = if (on && l != null && l.live) v[R.string.w_since, v.at(l.sinceMs)] else ""; val aloud = l?.battery?.let { v[R.string.w_battery_says, it, v.at(l.readMs)] }.orEmpty()
        return words(v[R.string.w_headset_short], title, if (on) Mark.HEADSET else Mark.HEADSET_OPEN, Press.Open(HEADSET), body, since, battery)
            .copy(says = listOf(v[R.string.w_headset], title, since, body, aloud).filter { it.isNotEmpty() }.joinToString(". "))
    }

    /** How long it was and how good the signal, and nothing it could be thought to say about the mind. */
    fun recording(v: Voice, f: Facts?, shown: Boolean, phase: StreamPhase): Words {
        val label = v[R.string.w_last_short]; without(v, label, Mark.RECORD, f)?.let { return it }; f!!; val go = open(v, R.string.w_open, Mark.GO, HEADSET)
        if (phase == StreamPhase.STREAMING) return words(label, v[R.string.w_recording], Mark.RECORD, Press.Open(HEADSET), v[R.string.w_recording_more])
        if (f.eegOff) return words(label, v[R.string.w_stopped], Mark.RECORD, Press.Open(SOURCES), v[R.string.w_stopped_more], keys = listOf(open(v, R.string.w_sources, Mark.GO, SOURCES, true)))
        val r = f.recording ?: return words(label, v[R.string.w_no_recording], Mark.RECORD, Press.Open(HEADSET), v[R.string.w_no_recording_more])
        if (!shown) return hidden(v, label, Mark.RECORD, go)
        val min = (r.untilMs - r.fromMs) / 60_000.0
        return words(label, if (min < 1) v[R.string.w_under_minute] else Say.minutes(min), Mark.RECORD, Press.Switch, v[R.string.w_good_signal, r.good], v.at(r.fromMs), keys = listOf(go), says = listOf(v[R.string.w_press_hide]))
    }

    fun start(v: Voice) = words(v[R.string.app_name], v[R.string.w_today], Mark.CELL, Press.Open(TODAY), keys = listOf(
        open(v, R.string.log, Mark.CELL, EVENING, true), open(v, R.string.w_time, Mark.TIME, TIME), open(v, R.string.w_headset_short, Mark.HEADSET, HEADSET)), says = listOf(v[R.string.w_press_today]))
}
