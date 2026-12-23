package ai.ebbflow.rhythm

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HabitsTest {
    private val zone = TimeZone.of("Asia/Kolkata")
    private val today = LocalDate(2026, 12, 23) // a Wednesday
    private fun ledger() = Ledger(MemoryStore(), "test", { zone }, { Instant.fromEpochMilliseconds(today.atMs(20, 0, zone)) })
    private fun walk(d: LocalDate, h: Int, v: Double) = Observation.of("steps", d.atMs(h, 0, zone), v, "count", Resolution.SAMPLE, "import:x", zone.id, untilMs = d.atMs(h, 50, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH)

    @Test fun aWeekdayWalkIsFoundOnceAndCanBeRefused() {
        val l = ledger(); val r = kotlin.random.Random(1)
        l.add((1..56).flatMap { i -> val d = today.minusDays(i); val work = d.dayOfWeek.isoDayNumber <= 5
            listOfNotNull(if (work && r.nextDouble() < 0.85) walk(d, 7, 2600.0) else null, walk(d, 10 + r.nextInt(0, 9), 1700.0), walk(d, 13, 300.0)) }); l.settleChanged()
        val found = l.findHabits(l.analyse())
        val f = found.single(); assertEquals(listOf(1, 2, 3, 4, 5), f.days); assertEquals(7 * 60 + 30, f.at + 0 * f.of); assertEquals("Walk around 07:30", f.label); assertTrue(f.seen in 28..40)
        l.change { it.copy(notHabits = it.notHabits + f.id) }; assertTrue(l.findHabits(l.analyse()).isEmpty())
        l.change { it.copy(notHabits = emptySet(), habits = listOf(Habit("h", "steps", "Morning walk", HabitHow.AUTOMATIC, at = f.at, found = true, since = "2026-12-01"))) }; assertTrue(l.findHabits(l.analyse()).isEmpty())
    }

    @Test fun aTapCountsOnceAnAmountAddsUpAndBothComeBack() {
        val l = ledger()
        val stretch = Habit("s", Habits.keyFor("Stretch!", emptySet()), "Stretch", HabitHow.DONE, daysAWeek = 4, since = today.minusDays(9).toString()); val water = Habit("w", "water.ml", "Water", HabitHow.AMOUNT, 250.0, since = "2026-12-01")
        assertEquals("habit.stretch", stretch.key); assertEquals("habit.stretch-2", Habits.keyFor("stretch", setOf("habit.stretch")))
        l.mine = Mine(habits = listOf(stretch, water))
        l.log(stretch, today); l.log(stretch, today); l.log(stretch, today.minusDays(2)); l.log(stretch, today.minusDays(5)); l.log(water, today)
        var v = l.habits(l.analyse()); val row = v.rows[0]
        assertEquals(listOf(Cell.DONE, Cell.MISSED, Cell.DONE, Cell.AHEAD, Cell.AHEAD, Cell.AHEAD, Cell.AHEAD), row.week); assertEquals("2 of 4", row.text); assertEquals("250 ml", v.rows[1].text)
        // Days without a tap count as none, so its normal is honest.
        assertEquals(6, l.table().days(stretch.key).size); assertEquals(3, l.table().days(stretch.key).values.count { it == 0.0 })
        val gone = l.unlog(stretch, today); assertEquals(1, gone.size)
        v = l.habits(l.analyse()); assertEquals(Cell.UNKNOWN, v.rows[0].week[2]); assertEquals("Stretch", v.evening.first().label)
        l.unretract(gone); assertEquals(Cell.DONE, l.habits(l.analyse()).rows[0].week[2])
        l.log(stretch, today.minusDays(5)); l.unlog(stretch, today); l.log(stretch, today); assertEquals(Cell.DONE, l.habits(l.analyse()).rows[0].week[2], "a tap after an undo counts again")
    }

    @Test fun sensitiveSignalsStayOutUntilTurnedOn() {
        val l = ledger(); val mood = Habit("m", "mood", "Mood", HabitHow.SCALE, since = "2026-12-01"); l.mine = Mine(habits = listOf(mood)); l.log(mood, today, 4.0)
        assertTrue("mood" !in l.analyse().available)
        l.change { it.copy(open = setOf("mood")) }; assertTrue("mood" in l.analyse().available); assertEquals("Good", l.habits(l.analyse()).rows.single().text)
    }

    @Test fun lateUseBelongsToTheEveningItBeganIn() {
        val d = today.minusDays(1)
        val on = listOf(Span(d.atMs(7, 10, zone), d.atMs(7, 20, zone)), Span(d.atMs(21, 50, zone), d.atMs(22, 20, zone)), Span(today.atMs(0, 30, zone), today.atMs(1, 0, zone)), Span(today.atMs(6, 0, zone), today.atMs(6, 5, zone)))
        val rows = Evenings.rows(on, d, zone).associate { it.key to it.value }
        assertEquals(50.0, rows["screen.late.minutes"]); assertEquals(430.0, rows["phone.first"]); assertEquals(1500.0, rows["phone.last"])
    }

    @Test fun aWatchWithoutStagesDoesNotSayNoDeepSleep() {
        val from = today.minusDays(1).atMs(23, 0, zone); val to = today.atMs(7, 0, zone); val watch = SourceRef("a", "W", DeviceKind.WATCH)
        fun night(vararg s: Pair<Span, SleepStage>) = Resolver(SourceOrder(emptyMap())).day(Nights.rows(SleepSession(Span(from, to), watch, zone.id, s.toList()), "import:x", "t"), today).associate { it.resolved.key to it.resolved.value }
        val plain = night(Span(from, to) to SleepStage.ASLEEP); assertTrue("sleep.deep.minutes" !in plain && "sleep.rem.minutes" !in plain && "sleep.awake.minutes" !in plain, plain.toString()); assertEquals(480.0, plain["sleep.minutes"])
        val woke = night(Span(from, from + 3_600_000) to SleepStage.ASLEEP, Span(from + 3_600_000, from + 5_400_000) to SleepStage.AWAKE); assertEquals(30.0, woke["sleep.awake.minutes"]); assertTrue("sleep.deep.minutes" !in woke)
        val staged = night(Span(from, from + 3_600_000) to SleepStage.LIGHT); assertEquals(0.0, staged["sleep.deep.minutes"])
    }
}
