package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.Why
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipFile

/**
 * The whole beta journey on an emulator, in order, with a screenshot at each step: first launch with
 * nothing allowed, the permission screens and saying no, a few real readings, export, withdrawing a
 * source, sparse and months of sample data, every view, restarts, and the EEG recorder.
 *
 * Screenshots and notes go to the app's files/screens folder; CI pulls them with run-as. Steps that
 * depend on the emulator image (Health Connect grants, system screens) write a note when they cannot
 * run, so one missing system piece does not hide the rest. The checks that guard the person's record
 * (sample data never mixes with it, export works and is refused for samples) are hard assertions.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class JourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private val pkg = ctx.packageName
    private val out = File(ctx.filesDir, "screens").apply { deleteRecursively(); mkdirs() }
    private val notes = File(out, "notes.txt")
    private var n = 0
    private val repo get() = RhythmRepository.get(ctx)

    private fun note(line: String) = notes.appendText(line + "\n")

    private fun shot(name: String) {
        runCatching { compose.waitForIdle() }
        Thread.sleep(900)
        val bmp = inst.uiAutomation.takeScreenshot()
        if (bmp == null) { note("screenshot failed: $name"); return }
        FileOutputStream(File(out, "%02d-%s.png".format(++n, name))).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shell(cmd: String): String {
        val fd = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }.trim()
    }

    private fun waitText(text: String, ms: Long = 15_000) = runCatching {
        compose.waitUntil(ms) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }.onFailure { note("did not see '$text' within ${ms}ms") }

    /** Leaves a system screen (Health Connect, Settings, the file picker) and comes back to Ebbflow. */
    private fun backToApp() {
        dismissSystemDialogs()
        repeat(4) {
            if (device.currentPackageName == pkg) return@repeat
            device.pressBack(); Thread.sleep(1200); dismissSystemDialogs()
        }
        if (device.currentPackageName != pkg) {
            note("system screen did not return to Ebbflow; bringing it to the front")
            ctx.startActivity(
                android.content.Intent(ctx, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
            Thread.sleep(2000)
        }
    }

    /** The emulator's own apps sometimes stall ("Pixel Launcher isn't responding"); wait for them. */
    private fun dismissSystemDialogs() {
        device.findObject(androidx.test.uiautomator.By.text("Wait"))?.let {
            note("dismissed a system 'not responding' dialog"); it.click(); Thread.sleep(800)
        }
    }

    private fun tab(label: String) {
        compose.onAllNodesWithText(label).onLast().performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String, substring: Boolean = false) {
        compose.onAllNodesWithText(text, substring = substring).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun scrollTo(text: String) = runCatching {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = true))
    }.onFailure { note("could not scroll to '$text'") }

    private fun scrollTop() = runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0) }

    private fun everyView(prefix: String) {
        tab("Rhythm"); scrollTop(); shot("$prefix-rhythm")
        if (repo.state.value.resolved.isNotEmpty()) {
            tap("See the day across time >"); Thread.sleep(1200); shot("$prefix-day-today")
            tap("<"); Thread.sleep(1200); shot("$prefix-day-before")
            runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(1); shot("$prefix-day-before-lower") }
            scrollTop()
            tap("< Back")
            val key = "steps"
            scrollTo(repo.state.value.labelOf(key)); tap(repo.state.value.labelOf(key)); Thread.sleep(800)
            shot("$prefix-steps")
            runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(2); shot("$prefix-steps-sources") }
            scrollTop()
            tap("< Back")
        }
        tab("Changes"); shot("$prefix-changes")
        tab("Graph"); shot("$prefix-constellation")
        runCatching {
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Your ontology"))
            shot("$prefix-constellation-links")
        }
        if (repo.state.value.resolved.isNotEmpty()) {
            scrollTop(); tap("Where it comes from"); shot("$prefix-constellation-sources"); tap("What moves together")
        }
        tab("Normal"); scrollTop(); shot("$prefix-normal")
        scrollTo("Baseline files"); shot("$prefix-normal-files")
        tab("Sources"); scrollTop(); shot("$prefix-sources")
        scrollTo("Your record"); shot("$prefix-sources-record")
    }

    @Test fun journey() {
        shell("cmd uimode night yes")
        shell("settings put global hide_error_dialogs 1")
        note("device: ${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT}")
        note("health connect: ${HealthConnectSource(ctx).status()}")

        // 1. First launch: nothing allowed, nothing recorded.
        var scenario = ActivityScenario.launch(MainActivity::class.java)
        waitText("Your rhythm")
        shot("first-launch")
        everyView("empty")

        // 2. Permission screens, and saying no.
        scrollTop()
        runCatching {
            tap("Connect")
            Thread.sleep(3500)
            dismissSystemDialogs()
            shot("health-connect-asks")
            backToApp()
            waitText("Sources")
            shot("health-connect-declined")
        }.onFailure { note("health connect permission screen: ${it.message}") }
        runCatching {
            tap("Turn on Usage Access")
            Thread.sleep(2500)
            dismissSystemDialogs()
            shot("usage-access-settings")
            backToApp()
            waitText("Sources")
        }.onFailure { note("usage access screen: ${it.message}") }
        scrollTo("Your other apps"); shot("other-apps-not-installed")

        // 3. Allowed: grant what the person would grant, put a few days into Health Connect, read.
        val grants = HealthConnectSource.PERMISSIONS + listOf(
            "android.permission.health.WRITE_STEPS", "android.permission.health.WRITE_SLEEP",
            "android.permission.health.WRITE_RESTING_HEART_RATE", "android.permission.health.WRITE_HEART_RATE", "android.permission.health.WRITE_EXERCISE",
            HealthConnectSource.IN_BACKGROUND, HealthConnectSource.HISTORY,
        )
        grants.forEach { p -> shell("pm grant $pkg $p").takeIf { it.isNotBlank() }?.let { note("pm grant $p: $it") } }
        shell("appops set $pkg GET_USAGE_STATS allow")
        backToApp()
        val zone = ZoneId.systemDefault()
        runCatching { runBlocking { seedHealthConnect(zone) } }
            .onSuccess { note("health connect: seeded 10 days") }
            .onFailure { note("health connect seed failed: ${it.javaClass.simpleName}: ${it.message}") }
            .also { if (HealthConnectSource(ctx).status() == HealthConnectSource.Status.AVAILABLE) assertTrue("test readings went into Health Connect: ${it.exceptionOrNull()}", it.isSuccess) }
        runBlocking { repo.sync() }
        val realAfterSync = realCount()
        note("real record after first read: $realAfterSync readings, sources ${repo.state.value.sources.counts}")
        scenario.recreate()
        waitText("Sources")
        everyView("real-sparse")

        // 3a. Two watches, a ring and the phone recorded the same days: check what was settled, and why.
        checkSettled(zone)
        // 3b. The phone's own state: silence it, and see whether Ebbflow was woken by the change.
        runCatching {
            val before = runBlocking { AppDatabase.get(ctx).rhythmDao().looks(0).size }
            shell("cmd notification set_dnd priority"); Thread.sleep(25_000)
            val looks = runBlocking { AppDatabase.get(ctx).rhythmDao().looks(0) }
            note("phone state: $before looks, then ${looks.size} after Do Not Disturb was turned on; last ${looks.lastOrNull()}; woken by the change: ${looks.any { it.seen }}")
            shell("cmd notification set_dnd off")
        }.onFailure { note("phone state: ${it.message}") }

        // 4. Export the real record: the same call the button makes, then the button itself.
        val zip = File(ctx.cacheDir, "export-test.zip")
        runBlocking { FileOutputStream(zip).use { repo.export(it) } }
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            note("export: ${names.size} files, ${zip.length()} bytes: ${names.take(12)}")
            assertTrue("export has a manifest", "manifest.json" in names)
            assertTrue("export has the graph", names.any { it.startsWith("derived/ebbflow/") })
            assertTrue("export has its state", "local/ebbflow/state.json" in names)
            if (realAfterSync > 0) assertTrue("export has the settled days", names.any { it.startsWith("derived/ebbflow/resolved/") })
            if (realAfterSync > 0) assertTrue("export has streams", names.any { it.startsWith("local/streams/") })
        }
        // 4a. The same record locked with a passphrase, opened and restored: nothing lost, nothing doubled.
        run {
            val pass = "four plain test words".toCharArray(); val locked = File(ctx.cacheDir, "backup-test.age")
            runBlocking {
                ai.ebbflow.rhythm.Age.encrypt(FileOutputStream(locked), pass).use { repo.writeRecord(it) }
                val started = System.currentTimeMillis()
                val holds = repo.check({ locked.inputStream() }, pass)
                val wrong = runCatching { repo.check({ locked.inputStream() }, "not the words".toCharArray()) }.exceptionOrNull()
                assertTrue("a wrong passphrase is told apart", wrong is ai.ebbflow.rhythm.Age.WrongPassphrase)
                val before = realCount(); val steps = repo.state.value.days.days("steps").toMap()
                AppDatabase.get(ctx).clearAllTables()
                repo.restore({ locked.inputStream() }, pass)
                repo.restore({ locked.inputStream() }, pass)
                note("backup: ${locked.length()} bytes, ${holds.readings} readings, checked and restored twice in ${System.currentTimeMillis() - started} ms")
                assertEquals("every reading came back once", before, realCount())
                assertEquals("the settled days are the same", steps, repo.state.value.days.days("steps").toMap())
            }
        }
        runCatching {
            tab("Sources"); scrollTo("Set up a backup"); shot("backup-panel"); tap("Set up a backup >"); shot("backup-passphrase"); tap("Cancel")
        }.onFailure { note("backup panel: ${it.message}") }
        runCatching {
            tab("Sources"); scrollTo("Export my record")
            tap("Export my record")
            Thread.sleep(3000)
            dismissSystemDialogs()
            shot("export-save-dialog")
            backToApp()
        }.onFailure { note("export button: ${it.message}") }

        // 5. Withdraw one source, after the confirmation.
        runCatching {
            tab("Sources"); scrollTop()
            if (compose.onAllNodesWithText("Withdraw its readings").fetchSemanticsNodes().isNotEmpty()) {
                tap("Withdraw its readings")
                shot("withdraw-confirm")
                compose.onAllNodes(
                    hasText("Withdraw ", substring = true) and hasText("reading", substring = true) and
                        !hasText("its readings", substring = true),
                ).onFirst().performClick()
                waitText("Withdrew")
                shot("withdrawn")
                note("after withdraw: ${repo.state.value.sources.counts} off=${repo.state.value.sources.off}")
                tap("OK")
            } else note("no source had readings to withdraw")
        }.onFailure { note("withdraw: ${it.message}") }
        val realBeforeSamples = realCount()

        // 6. Sparse sample data: two weeks with gaps.
        runBlocking { repo.enterSample(days = 14, density = 0.6) }
        waitText("Made-up data")
        everyView("sample-sparse")

        // 7. Months of sample data.
        runBlocking { repo.enterSample(days = 120) }
        waitText("Made-up data")
        everyView("sample-months")
        val sampleExport = runCatching { runBlocking { repo.export(java.io.ByteArrayOutputStream()) } }
        assertTrue("export refused for samples", sampleExport.isFailure)

        // 8. Restart while samples are shown: the banner comes back with them.
        scenario.recreate(); waitText("Made-up data"); shot("sample-after-recreate")
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitText("Made-up data"); shot("sample-after-relaunch")

        // 9. Samples never reach the person's record.
        val realRows = runBlocking { AppDatabase.get(ctx).rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE) }
        assertTrue("no sample row in the real record", realRows.none { it.src == SampleRecord.SRC })
        val realNow = realRows.count { it.retractedAtMs == null }.toLong()
        note("real record: $realBeforeSamples readings before samples, $realNow while samples were shown")
        // Equal unless the background reader ran in between; samples can only ever add zero real rows.
        assertTrue("real record not reduced by samples", realNow >= realBeforeSamples)

        // 10. Leave samples from the banner: the sample file is deleted, the real record is back.
        tap("Leave sample data")
        compose.waitUntil(10_000) { !repo.sampleMode }
        Thread.sleep(1500)
        assertTrue("sample file deleted", !ctx.getDatabasePath(AppDatabase.SAMPLE_NAME).exists())
        tab("Rhythm"); scrollTop(); shot("left-samples")

        // 11. The EEG recorder, with no headset.
        tab("Sources"); scrollTop()
        tap("Open recorder")
        waitText("EEG recorder")
        shot("eeg-recorder")
        tap("Back to sources")

        // 12. A cold restart of the activity, then light mode.
        scenario.close()
        shell("cmd uimode night no")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitText("Your rhythm")
        shot("light-rhythm")
        runBlocking { repo.enterSample(days = 120) }
        waitText("Made-up data")
        tab("Rhythm"); shot("light-sample-rhythm")
        tab("Graph"); shot("light-sample-constellation")
        runBlocking { repo.leaveSample() }
        scenario.close()
        note("done: $n screenshots")
    }

    private fun realCount(): Long = runBlocking {
        AppDatabase.get(ctx).rhythmDao().activeCount()
    }

    /** The day before yesterday, as seeded below: both devices on one walk, the phone alone on another, and a run. */
    private fun checkSettled(zone: ZoneId) {
        val day = LocalDate.now(zone).minusDays(2)
        val s = repo.state.value.resolved
        val steps = s["steps"]?.get(day)
        note("steps on $day: ${steps?.value} from ${steps?.parts}; others ${steps?.others}; stretches ${steps?.stretches?.map { it.device to it.why }}")
        if (steps == null) { note("steps were not settled: Health Connect was not seeded"); return }
        assertEquals("the walk counts once, the phone fills in, the run is the running watch's", 3000.0 + 1500.0 + 4800.0, steps.value, 1.0)
        assertEquals("the running watch leads the run", Why.ACTIVITY, steps.stretches.last().why)
        val sleep = s["sleep.minutes"]?.get(day)
        note("sleep on $day: ${sleep?.value}, ${sleep?.certainty}, ${sleep?.others}")
        assertEquals("one night, and not two added up", 450.0, sleep!!.value, 1.0)
        note("sources: ${repo.state.value.sourceGraph.nodes.map { it.id }}")
        val hc = runBlocking { repo.healthConnectSteps(day) }
        note("Health Connect's own total for the same day: $hc")
        // A deletion and an edit at the source are followed.
        runBlocking {
            val client = HealthConnectClient.getOrCreate(ctx)
            val from = day.atStartOfDay(zone).toInstant()
            val mark = client.getChangesToken(androidx.health.connect.client.request.ChangesTokenRequest(setOf(StepsRecord::class)))
            client.deleteRecords(StepsRecord::class, androidx.health.connect.client.time.TimeRangeFilter.between(from.plusSeconds(17 * 3600), from.plusSeconds(20 * 3600)))
            note("changes Health Connect told of after the deletion: ${client.getChanges(mark).changes.map { it::class.simpleName }}; its own total now: ${repo.healthConnectSteps(day)}")
            repo.sync()
        }
        val after = repo.state.value.resolved["steps"]?.get(day)?.value
        note("steps on $day after the run was deleted in Health Connect: $after")
        assertEquals("a deletion is followed", 4500.0, after!!, 1.0)
    }

    /**
     * Ten days as a daily watch, a running watch, a ring and the phone would write them, all through this
     * test app: a morning walk both the watch and the phone counted, an errand with the watch on its
     * charger, a run on the running watch with the daily watch on the other wrist, and a night on ring and phone.
     */
    private suspend fun seedHealthConnect(zone: ZoneId) {
        val client = HealthConnectClient.getOrCreate(ctx)
        val today = LocalDate.now(zone)
        val watch = Device(type = Device.TYPE_WATCH, manufacturer = "Google", model = "Pixel Watch 3")
        val runner = Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Forerunner 265")
        val ring = Device(type = Device.TYPE_RING, manufacturer = "Oura", model = "Ring 4")
        val phone = Device(type = Device.TYPE_PHONE, manufacturer = "Google", model = "Pixel 9")
        val records = (1..10).flatMap { back ->
            val day = today.minusDays(back.toLong())
            fun at(h: Int, m: Int = 0): Instant = day.atTime(h, m).atZone(zone).toInstant()
            fun off(t: Instant) = zone.rules.getOffset(t)
            fun steps(d: Device, h: Int, m: Int, minutes: Int, n: Long) = StepsRecord(startTime = at(h, m), startZoneOffset = off(at(h, m)),
                endTime = at(h, m).plusSeconds(minutes * 60L), endZoneOffset = off(at(h, m)), count = n, metadata = Metadata.autoRecorded(d))
            fun beats(d: Device, h: Int, bpm: Long) = HeartRateRecord(startTime = at(h), startZoneOffset = off(at(h)), endTime = at(h, 59), endZoneOffset = off(at(h)),
                samples = (0 until 59 step 5).map { HeartRateRecord.Sample(at(h, it), bpm + it % 4) }, metadata = Metadata.autoRecorded(d))
            fun night(d: Device, early: Long, stages: Boolean) = at(0, 0).minusSeconds(1800).let { from -> SleepSessionRecord(
                startTime = from.minusSeconds(early), startZoneOffset = off(from), endTime = at(7, 30).plusSeconds(early), endZoneOffset = off(from), metadata = Metadata.autoRecorded(d),
                stages = if (!stages) emptyList() else listOf(SleepSessionRecord.Stage(at(1), at(2), SleepSessionRecord.STAGE_TYPE_DEEP), SleepSessionRecord.Stage(at(3), at(3, 30), SleepSessionRecord.STAGE_TYPE_AWAKE))) }
            // Day to day the walk changes a little, except on the day the test checks.
            val more = if (back == 2) 0L else (back * 37L) % 400
            listOf(
                steps(watch, 8, 0, 30, 3000L + more), steps(phone, 8, 0, 30, 2800L + more),
                steps(phone, 13, 10, 15, 1500L),
                steps(watch, 18, 0, 30, 4500L), steps(runner, 18, 0, 30, 4800L), steps(phone, 18, 0, 30, 4400L),
                ExerciseSessionRecord(startTime = at(18), startZoneOffset = off(at(18)), endTime = at(18, 30), endZoneOffset = off(at(18)),
                    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, metadata = Metadata.activelyRecorded(runner)),
                night(ring, 0, true), night(phone, 600, false),
                RestingHeartRateRecord(time = at(8, 5), zoneOffset = off(at(8, 5)), beatsPerMinute = 58L + back % 5, metadata = Metadata.autoRecorded(ring)),
            ) + (8..12).map { beats(watch, it, 72) } + (14..20).map { beats(watch, it, 78) } + (0..9).map { beats(ring, it, 58) } + beats(runner, 18, 150)
        }
        records.chunked(500).forEach { client.insertRecords(it) }
    }
}
