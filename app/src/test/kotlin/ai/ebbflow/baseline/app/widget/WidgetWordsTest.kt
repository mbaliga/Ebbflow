package ai.ebbflow.baseline.app.widget

import ai.ebbflow.baseline.app.R
import ai.ebbflow.baseline.app.model.StreamPhase
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.MemoryStore
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.Observation
import ai.ebbflow.rhythm.Resolution
import ai.ebbflow.rhythm.atMs
import ai.ebbflow.rhythm.minusDays
import ai.ebbflow.rhythm.toEpochDay
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What each widget says when there is nothing, something, and something that is hidden. The words are the app's own strings. */
class WidgetWordsTest {
    private val strings = Regex("<string name=\"(\\w+)\">(.*?)</string>").findAll(File("src/main/res/values/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2].replace("&lt;", "<") }
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val v = Voice({ id, with -> strings.getValue(names.getValue(id)).let { if (with.isEmpty()) it else it.format(*with) } }, { "14:05" })

    private val day = 20_817L
    private val full = Facts(
        day, 1, habits = listOf(HabitFact("a", "Water", true, "500 ml", false), HabitFact("b", "Harbour walk", false, null, false), HabitFact("c", "Energy", false, null, true)),
        today = listOf(RowFact("hr.resting", "Resting heart rate", "58 bpm", "Resting heart rate, 58 bpm"), RowFact("steps", "Steps", "6,240", "Steps, 6,240"), RowFact("exercise.minutes", "Exercise", "32 min", "Exercise, 32 minutes")),
        nights = listOf(NightFact(day - 1, 430, 200), NightFact(day, 400, 192)), recording = RecordingFact(0, 42 * 60_000, 91, listOf(90, 92), 9),
    )
    private fun Words.all() = listOf(label, title, body, asOf, says) + lines.flatMap { listOf(it.title, it.sub) } + keys.map { it.name }
    private fun each(f: Facts?, shown: Boolean, d: Long = day) = listOf(Speak.log(v, f, shown, d), Speak.today(v, f, shown, d), Speak.night(v, f, shown, d), Speak.recording(v, f, shown, StreamPhase.IDLE))

    @Test fun nothingOfTheRecordUntilShowIsPressed() = each(full, false).forEach { w ->
        assertEquals("Hidden", w.title); assertEquals(Press.Switch, w.press); assertEquals("Show", w.keys.first().name); assertTrue(w.lines.isEmpty())
        val said = w.all().joinToString(" ")
        assertFalse(said, said.any(Char::isDigit)); listOf("Water", "walk", "Steps", "heart").forEach { assertFalse(said, said.contains(it, true)) }
    }

    @Test fun beforeThereIsAnythingToHide() {
        each(null, true).forEach { assertEquals("Not read", it.title) }
        each(Facts(day, started = false), true).forEach { assertEquals("Off", it.title) }
        each(full.copy(sample = true), true).forEach { w -> assertEquals("Samples", w.title); assertTrue(w.lines.isEmpty()) }
        assertEquals(listOf("None yet", "Hidden", "No data", "None yet"), each(Facts(day), false).map { it.title })
        assertEquals(Press.Open(Speak.SOURCES), Speak.night(v, Facts(day), false, day).press)
        assertEquals("Stopped", Speak.recording(v, full.copy(eegOff = true, recording = null), true, StreamPhase.IDLE).title)
    }

    @Test fun theLogWritesWithOnePress() {
        val w = Speak.log(v, full, true, day)
        assertEquals("1 logged", w.title); assertEquals(listOf("500 ml", "Not yet", "Not yet"), w.lines.map { it.sub }); assertEquals(listOf(Mark.CELL, Mark.CELL_OPEN, Mark.CELL_OPEN), w.lines.map { it.mark })
        // One to five needs a choice, so it opens the page.
        assertEquals(listOf(Press.Log("a"), Press.Log("b"), Press.Open(Speak.EVENING)), w.lines.map { it.press }); assertEquals("press elsewhere", Press.Switch, w.press)
    }

    @Test fun yesterdayNeverStandsForToday() {
        val next = each(full, true, day + 1)
        assertEquals("0 logged", next[0].title); assertTrue(next[0].lines.all { it.sub == "Not yet" && it.mark == Mark.CELL_OPEN })
        assertEquals("No data", next[1].title); assertTrue(next[1].lines.isEmpty())
        assertEquals("No night", next[2].title); assertEquals("Latest: Yesterday, 6 h 40", next[2].body)
        // A recording was when it was.
        assertEquals("42 min", next[3].title)
    }

    @Test fun shown() {
        val (_, today, night, rec) = each(full, true)
        assertEquals("6,240 steps", today.title); assertEquals(listOf("58 bpm", "32 min"), today.lines.map { it.title }); assertEquals("14:05", today.asOf); assertTrue(today.says.contains("Exercise, 32 minutes"))
        assertEquals("6 h 40", night.title); assertEquals("Middle 03:12", night.body); assertTrue(night.says, night.says.contains("6 hours 40 minutes") && night.says.contains("Yesterday 7 hours 10 minutes"))
        assertEquals("42 min", rec.title); assertEquals("91% good signal", rec.body)
        assertEquals("< 1 min", Speak.recording(v, full.copy(recording = full.recording!!.copy(untilMs = 20_000)), true, StreamPhase.IDLE).title)
        assertEquals("Running", Speak.recording(v, full, true, StreamPhase.STREAMING).title)
    }

    @Test fun theHeadsetSaysItsLinkAndBattery() {
        assertEquals(listOf("No link", "Looking", "Linking", "Linking", "Linked", "No link", "Failed"), StreamPhase.entries.map { Speak.headset(v, null, it).title })
        assertEquals("It tells its battery when it links.", Speak.headset(v, null, StreamPhase.IDLE).body)
        assertEquals(listOf(Line("72% left", "14:05", null, null)), Speak.headset(v, LinkFact(battery = 72, readMs = 1), StreamPhase.IDLE).lines); assertEquals("EEG headset. No link. Battery 72%, read 14:05", Speak.headset(v, LinkFact(battery = 72, readMs = 1), StreamPhase.IDLE).says); assertTrue(Speak.headset(v, null, StreamPhase.ERROR).body.contains("why"))
        val l = LinkFact().next(false, true, 80, 100).next(true, false, 80, 200); assertEquals(LinkFact(true, 200, 80, 100), l); assertEquals("since 14:05", Speak.headset(v, l, StreamPhase.STREAMING).asOf)
        assertEquals("the battery is as old as its reading", LinkFact(false, 300, 80, 100), l.next(false, false, 80, 300)); assertEquals("no reading keeps the last one", 80, l.next(true, true, null, 400).battery)
        assertEquals(l, LinkFact.parse(l.toJson())); assertNull(LinkFact.parse("nonsense"))
    }

    @Test fun whatIsLeftForThemComesBackAsItWas() { assertEquals(full, Facts.parse(full.toJson())); assertEquals(Facts(day, started = false), Facts.parse(Facts(day, started = false).toJson())); assertNull(Facts.parse("{}")) }

    @Test fun theLastRecordingEndsAtAGap() {
        fun m(at: Long, until: Long, good: Double) = Recordings.Minute(at * 1000, until * 1000, 240, good)
        assertNull(Recordings.last(emptyList(), 0))
        val r = Recordings.last(listOf(m(0, 59, .1), m(60, 80, .1), m(130, 179, 1.0), m(180, 239, .8)), 7)!!
        assertEquals(130_000L to 239_000L, r.fromMs to r.untilMs); assertEquals(90, r.good); assertEquals(listOf(100, 80), r.slices)
        assertEquals(Recordings.SLICES, Recordings.last((0L until 90).map { m(it * 60, it * 60 + 59, .5) }, 7)!!.slices.size)
    }

    /** From a real record: sensitive things and names of apps never reach the file, whatever is pressed. */
    @Test fun ofARecord() {
        val zone = TimeZone.of("Asia/Kolkata"); val today = LocalDate(2026, 12, 30); val now = today.atMs(20, 0, zone)
        val l = Ledger(MemoryStore(), "test", { zone }, { Instant.fromEpochMilliseconds(now) })
        fun row(key: String, d: LocalDate, hour: Int, v: Double, unit: String) = Observation.of(key, d.atMs(hour, 0, zone), v, unit, Resolution.SAMPLE, "import:x", zone.id, untilMs = d.atMs(hour, 50, zone), device = "W", app = "a", deviceKind = DeviceKind.WATCH)
        val water = Habit("w", "water.ml", "Water", HabitHow.AMOUNT, 250.0, since = "2026-12-01"); val mood = Habit("m", "mood", "Mood", HabitHow.SCALE, since = "2026-12-01"); val steps = Habit("s", "steps", "Walk", HabitHow.AUTOMATIC, since = "2026-12-01")
        l.mine = Mine(habits = listOf(water, mood, steps), open = setOf("mood"))
        l.add((0..9).flatMap { i -> val d = today.minusDays(i); listOf(row("steps", d, 9, 5000.0 + i, "count"), row("app.minutes:org.daryavadi.chat", d, 10, 30.0, "min"), row("eeg.minutes", d, 11, 5.0, "min")) }); l.settleChanged(); l.log(water, today); l.log(mood, today, 4.0)
        val a = l.analyse(); val f = Facts.of(a, l.habits(a), true, false, 5, false, null, 0)
        assertEquals(today.toEpochDay(), f.day); assertEquals(listOf(HabitFact("w", "Water", true, "250 ml", false)), f.habits); assertEquals(listOf("steps"), f.today.map { it.key }); assertEquals("5,000", f.today[0].text)
        assertEquals("samples leave nothing", Facts(today.toEpochDay(), sample = true), Facts.of(a, l.habits(a), true, true, 5, false, full.recording, 0))
        assertEquals(null, Facts.of(a, l.habits(a), true, false, 5, true, full.recording, 0).recording)
        assertEquals(listOf(-10, 192, 700), listOf(1430.0, 192.0, 700.0).map(Facts::fromMidnight))
    }

    /** The headset's signal says nothing about the mind, and no widget scores, praises or urges. */
    @Test fun wordsThatAreNeverUsed() {
        val said = strings.filterKeys { it.startsWith("w_") }.values.joinToString(" ").lowercase()
        listOf("focus", "concentrat", "attention", "calm", "score", "streak", "goal", "should", "keep going", "well done", "usual").forEach { assertFalse(it, it in said) }
    }

    @Test fun everyWidgetHasWhatALauncherAsksFor() {
        val manifest = File("src/main/AndroidManifest.xml").readText(); val infos = Regex("@xml/(widget_\\w+)").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(6, infos.size); assertTrue(manifest.contains("android:name=\".rhythm.LogWidget\""))
        infos.forEach { val x = File("src/main/res/xml/$it.xml").readText()
            listOf("updatePeriodMillis=\"0\"", "resizeMode=\"horizontal|vertical\"", "minResizeWidth=\"110dp\"", "minResizeHeight=\"40dp\"", "home_screen", "@drawable/${it}_preview").forEach { a -> assertTrue("$it $a", a in x) }
            assertTrue(strings.containsKey(Regex("description=\"@string/(\\w+)\"").find(x)!!.groupValues[1])); assertTrue(File("src/main/res/drawable-nodpi/${it}_preview.png").exists()) }
    }
}
