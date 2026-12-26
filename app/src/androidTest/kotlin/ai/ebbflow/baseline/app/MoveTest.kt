package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Checkin
import ai.ebbflow.rhythm.DayKind
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.HabitHow
import ai.ebbflow.rhythm.Mark
import ai.ebbflow.rhythm.SelfTest
import ai.ebbflow.rhythm.SelfTests
import ai.ebbflow.rhythm.encrypt
import ai.ebbflow.rhythm.plusDays
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a person does to get a new test build: back up, uninstall, install, restore. `scripts/emulator-journey.sh` runs [pack],
 * takes the files out, uninstalls the app, installs it again, puts the files back and runs [unpack]. Nothing may be missing.
 */
@RunWith(AndroidJUnit4::class)
class MoveTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dir = File(ctx.filesDir, "move"); private val phrase get() = "four plain words here".toCharArray()
    private val repo get() = RhythmRepository.get(ctx)
    private fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    private fun allow() = (HealthConnectSource.PERMISSIONS + HealthConnectSource.HISTORY + HealthConnectSource.IN_BACKGROUND).forEach { shell("pm grant ${ctx.packageName} $it") }

    /** Health Connect is read only while Ebbflow is on screen, unless the person allowed more. */
    private fun open() { ctx.startActivity(android.content.Intent(ctx, ai.ebbflow.baseline.app.ui.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); Thread.sleep(6000) }

    /** The record as the screens see it: every day of every signal, and every choice. Phone use is left out: it is still being written. */
    private fun told(a: Analysis): String = buildString {
        a.days.keys.filter { !it.startsWith("phone.") && !it.startsWith("screen.") && !it.startsWith("app.") }.sorted().forEach { k -> appendLine("$k " + a.days.days(k).entries.filter { it.key < a.today }.joinToString(" ") { "${it.key}=${"%.3f".format(java.util.Locale.ROOT, it.value)}" }) }
        val m = a.mine; m.habits.sortedBy { it.id }.forEach { appendLine(it) }; m.tests.sortedBy { it.id }.forEach { appendLine(it) }; m.marks.sortedBy { it.id }.forEach { appendLine(it) }; appendLine("names ${m.names} kinds ${m.kinds} evening ${m.checkin}")
        appendLine("off ${a.available.filter { it !in a.selected && !it.startsWith("app.") }.sorted()}")
    }

    @Test fun pack() = runBlocking {
        dir.deleteRecursively(); dir.mkdirs(); repo.deleteEverything(); allow(); open(); repo.start(); repo.sync()
        val today = repo.state.value.a!!.today
        val water = Habit("water", "water.ml", "Water", HabitHow.AMOUNT, step = 250.0, since = today.plusDays(-9).toString()); val walk = Habit("walk", "own.walk", "Evening walk", HabitHow.DONE, daysAWeek = 5, at = 1200, remind = true, since = today.plusDays(-9).toString())
        repo.change { it.copy(habits = listOf(water, walk), checkin = Checkin(on = true, at = 21 * 60), marks = listOf(Mark("trip", DayKind.TRAVEL.id, today.plusDays(-6).toString(), today.plusDays(-4).toString(), "Goa")),
            tests = listOf(SelfTest("t1", "Evening walk", "steps", "sleep.minutes", 1, today.plusDays(1).toString(), SelfTests.plan(28)))) }
        (1..9).forEach { d -> repo.log(water, today.plusDays(-d), 250.0 * d); if (d % 2 == 0) repo.log(walk, today.plusDays(-d), 1.0) }
        // Something of phone use has to be there to be stopped with it.
        val at = System.currentTimeMillis() - 26 * 3_600_000L
        ai.ebbflow.baseline.app.data.RoomRecordStore(ai.ebbflow.baseline.app.data.AppDatabase.get(ctx)).insert(listOf(ai.ebbflow.rhythm.Observation.of("phone.unlocks", at, 3.0, "count", ai.ebbflow.rhythm.Resolution.SAMPLE, ai.ebbflow.rhythm.PhoneStates.SRC, java.time.ZoneId.systemDefault().id)))
        repo.withdraw(SourceIds.USAGE)
        val a = repo.state.value.a!!; assertTrue("there is something to move: ${a.days.keys}", a.days.days("steps").size >= 9 && a.days.days("sleep.minutes").size >= 9)
        // Left while it reads: what Health Connect then keeps to itself is not a deletion.
        shell("input keyevent KEYCODE_HOME"); Thread.sleep(3000); repo.sync()
        assertEquals("nothing goes while Ebbflow is not on screen", told(a), told(repo.state.value.a!!))
        File(dir, "told.txt").writeText(told(a))
        Age.encrypt(File(dir, "backup.age").outputStream().buffered(), phrase).use { repo.writeRecord(it, locked = true) }
        File(dir, "open.zip").outputStream().use { repo.writeRecord(it) }
    }

    @Test fun unpack() = runBlocking {
        assertTrue("a new install holds nothing", repo.state.value.a?.readings.let { it == null || it == 0L })
        val was = File(dir, "told.txt").readText(); val backup = File(dir, "backup.age")
        repo.restore({ backup.inputStream() }, phrase)
        assertEquals("the backup brings everything back", was, told(repo.state.value.a!!))
        assertTrue("what was stopped is still stopped, not only ${repo.state.value.sources.off}", SourceIds.USAGE in repo.state.value.sources.off)
        // The new phone asks Health Connect itself. Whatever it answers, nothing that came back may go.
        open(); repo.sync(); allow(); open(); repo.sync()
        val now = repo.state.value.a!!; val before = was.lineSequence().first { it.startsWith("steps ") }
        assertEquals("reading on takes nothing away", before, told(now).lineSequence().first { it.startsWith("steps ") })
        repo.deleteEverything(); repo.restore({ File(dir, "open.zip").inputStream() }, null)
        assertEquals("and so does the open export", was, told(repo.state.value.a!!))
    }
}
