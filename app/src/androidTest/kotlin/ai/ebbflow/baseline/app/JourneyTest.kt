package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.SampleRecord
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
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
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
        tab("Changes"); shot("$prefix-changes")
        tab("Constellation"); shot("$prefix-constellation")
        runCatching {
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Your ontology"))
            shot("$prefix-constellation-links")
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
            "android.permission.health.WRITE_RESTING_HEART_RATE",
        )
        grants.forEach { p -> shell("pm grant $pkg $p").takeIf { it.isNotBlank() }?.let { note("pm grant $p: $it") } }
        shell("appops set $pkg GET_USAGE_STATS allow")
        backToApp()
        val zone = ZoneId.systemDefault()
        runCatching { runBlocking { seedHealthConnect(zone) } }
            .onSuccess { note("health connect: seeded 10 days") }
            .onFailure { note("health connect seed failed: ${it.javaClass.simpleName}: ${it.message}") }
        runBlocking { repo.sync() }
        val realAfterSync = realCount()
        note("real record after first read: $realAfterSync readings, sources ${repo.state.value.sources.counts}")
        scenario.recreate()
        waitText("Sources")
        everyView("real-sparse")

        // 4. Export the real record: the same call the button makes, then the button itself.
        val zip = File(ctx.cacheDir, "export-test.zip")
        runBlocking { FileOutputStream(zip).use { repo.export(it) } }
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            note("export: ${names.size} files, ${zip.length()} bytes: ${names.take(12)}")
            assertTrue("export has a manifest", "manifest.json" in names)
            assertTrue("export has the graph", names.any { it.startsWith("derived/ebbflow/") })
            if (realAfterSync > 0) assertTrue("export has streams", names.any { it.startsWith("local/streams/") })
        }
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
        val realRows = runBlocking { AppDatabase.get(ctx).rhythmDao().all() }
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
        tab("Constellation"); shot("light-sample-constellation")
        runBlocking { repo.leaveSample() }
        scenario.close()
        note("done: $n screenshots")
    }

    private fun realCount(): Long = runBlocking {
        AppDatabase.get(ctx).rhythmDao().all().count { it.retractedAtMs == null }.toLong()
    }

    /** Ten days of steps, sleep and resting heart rate, written as a watch app would. */
    private suspend fun seedHealthConnect(zone: ZoneId) {
        val client = HealthConnectClient.getOrCreate(ctx)
        val today = LocalDate.now(zone)
        val records = (1..10).flatMap { back ->
            val day = today.minusDays(back.toLong())
            val offset = zone.rules.getOffset(day.atStartOfDay(zone).toInstant())
            fun at(h: Int, m: Int = 0): Instant = day.atTime(h, m).atZone(zone).toInstant()
            listOf(
                StepsRecord(startTime = at(8), startZoneOffset = offset, endTime = at(9), endZoneOffset = offset,
                    count = 3000L + back * 137L, metadata = Metadata.manualEntry()),
                StepsRecord(startTime = at(18), startZoneOffset = offset, endTime = at(19), endZoneOffset = offset,
                    count = 4000L - back * 91L, metadata = Metadata.manualEntry()),
                SleepSessionRecord(startTime = at(0, 10).minusSeconds(3600), startZoneOffset = offset,
                    endTime = at(7, back % 4 * 10), endZoneOffset = offset, metadata = Metadata.manualEntry()),
                RestingHeartRateRecord(time = at(8, 5), zoneOffset = offset, beatsPerMinute = 58L + back % 5,
                    metadata = Metadata.manualEntry()),
            )
        }
        client.insertRecords(records)
    }
}
