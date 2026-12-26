package ai.ebbflow.rhythm

import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One quiet reminder: when, about what, and the only words on it. */
@Serializable
data class Nudge(val atMs: Long, val kind: Kind, /** The habit or test; empty for the evening. */ val id: String, val title: String) {
    @Serializable
    enum class Kind { @SerialName("evening") EVENING, @SerialName("habit") HABIT, @SerialName("test") TEST }
    /** Stays the same for the same thing on the same day, so a phone never shows it twice. */
    val key: String get() = "${kind.name.lowercase()}:$id:$atMs"
}

/** What the person asked to be reminded of. Nothing here decides on its own to interrupt. */
object Nudges {
    /** The reminders after [now] for the next [days] days, soonest first. [done] says whether a habit has happened on a day. */
    fun ahead(mine: Mine, now: Long, zone: TimeZone, days: Int = 2, done: (Habit, day: Long) -> Boolean = { _, _ -> false }): List<Nudge> {
        val today = localDay(now, zone); val out = mutableListOf<Nudge>()
        for (i in 0 until days) {
            val day = today.plusDays(i)
            fun add(minute: Int, kind: Nudge.Kind, id: String, title: String) { val at = day.atMs(minute / 60, minute % 60, zone); if (at > now) out += Nudge(at, kind, id, title) }
            for (h in mine.habits) if (h.active && !mine.off(h.key) && h.remind && h.at != null && h.how != HabitHow.AUTOMATIC && !done(h, day.toEpochDay())) add(h.at, Nudge.Kind.HABIT, h.id, h.label)
            for (t in mine.shownTests()) if (t.stopped == null && t.remind != null) t.on(day)?.let { add(t.remind, Nudge.Kind.TEST, t.id, if (it) t.change else "Today as usual") }
            if (mine.checkin.on && (mine.habits.any { it.active && !mine.off(it.key) && it.how != HabitHow.AUTOMATIC && !done(it, day.toEpochDay()) } || mine.shownTests().any { it.stopped == null && it.on(day) != null })) add(mine.checkin.at, Nudge.Kind.EVENING, "", "Today?")
        }
        return out.sortedBy { it.atMs }
    }

    /** Every reminder from [since] to [now], both counted: two may stand at the same minute, and Android can be late with them. */
    fun due(mine: Mine, since: Long, now: Long, zone: TimeZone, done: (Habit, day: Long) -> Boolean): List<Nudge> = ahead(mine, since - 1, zone, 2, done).filter { it.atMs <= now }
}
