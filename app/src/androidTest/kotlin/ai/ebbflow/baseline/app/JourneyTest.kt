package ai.ebbflow.baseline.app

import ai.ebbflow.baseline.app.data.AppDatabase
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.ui.MainActivity
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.SampleRecord
import ai.ebbflow.rhythm.encrypt
import ai.ebbflow.rhythm.Why
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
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
 * The whole app on an emulator, in order, with a screenshot at each step: first launch, Android's questions
 * and saying no, real readings from four devices, a habit and its reminder, sharing, export and restore,
 * stopping a source, made-up samples in every room and page, large text, light, three years, and deleting it all.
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

    private val rooms = listOf("Today", "Time", "Habits", "Graph")

    /** Presses the first thing with [text], wherever it is on the page. A touch where the screen shows it, its action where it does not. */
    private fun tap(text: String, substring: Boolean = false) {
        val all = compose.onAllNodes(hasText(text, substring = substring) and hasClickAction()); compose.waitUntil(8_000) { all.fetchSemanticsNodes().isNotEmpty() }
        val one = all.onFirst(); runCatching { one.performScrollTo() }; compose.waitForIdle()
        runCatching { one.performClick() }.onFailure { one.performSemanticsAction(SemanticsActions.OnClick) }; compose.waitForIdle()
    }
    private fun icon(label: String) { compose.onAllNodesWithContentDescription(label, substring = true).onFirst().performClick(); compose.waitForIdle() }
    private fun back() = icon("Back")
    private fun there(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    /** The menu's own word: the last one on the screen, below the room. */
    private fun room(label: String) { compose.onAllNodes(hasText(label) and isSelectable()).onLast().performClick(); compose.waitForIdle() }
    private fun scrollTo(text: String) = runCatching { compose.onAllNodesWithText(text, substring = true).onFirst().performScrollTo(); compose.waitForIdle() }.onFailure { note("could not scroll to '$text'") }
    /** A step that may fail on this emulator without hiding the rest. */
    private fun part(name: String, what: () -> Unit) { runCatching(what).onFailure { note("PROBLEM in $name: ${it.javaClass.simpleName}: ${it.message?.lineSequence()?.first()}"); problems += name; shot("problem-$name"); runCatching { home() } } }
    private val problems = mutableListOf<String>()

    private fun home() { repeat(5) { if (compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty()) return; back() } }

    /** Every button has a name and is big enough to hit. */
    private fun checkTouch(where: String) {
        val d = ctx.resources.displayMetrics.density
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            val name = (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }).joinToString(" ")
            val b = n.touchBoundsInRoot
            if (name.isBlank()) note("TOUCH $where: a button without a name at ${n.boundsInRoot}")
            if (b.height > 0 && b.width > 0 && (b.height / d < 43.5f || b.width / d < 40f)) note("TOUCH $where: '$name' is ${(b.width / d).toInt()} by ${(b.height / d).toInt()} dp")
        }
    }

    private fun everyRoom(prefix: String) = rooms.forEach { r -> part("$prefix-$r") { room(r); if (r == "Graph" && prefix != "empty") { val t = System.currentTimeMillis(); runCatching { compose.waitUntil(10_000) { there("Links") || there("No links yet") || there("Other links") } }; note("$prefix graph drawn after ${System.currentTimeMillis() - t} ms") }; Thread.sleep(600); shot("$prefix-${r.lowercase()}"); checkTouch("$prefix-$r") } }

    /** Every page that can be reached, from a full record. */
    private fun everyPage(prefix: String) {
        room("Today")
        part("$prefix-measure") { compose.onAllNodesWithContentDescription("Sleep, ", substring = true).onFirst().performScrollTo().performClick(); compose.waitForIdle(); shot("$prefix-measure"); checkTouch("measure"); scrollTo("Devices"); shot("$prefix-measure-lower"); back() }
        part("$prefix-weeks") { room("Time"); tap("Weeks"); shot("$prefix-weeks"); tap("Year"); shot("$prefix-year"); tap("Day") }
        part("$prefix-habit") { room("Habits"); tap("Reading"); shot("$prefix-habit"); back(); icon("Add a habit"); shot("$prefix-new-habit"); back() }
        part("$prefix-test") { room("Habits"); tap("No phone after", substring = true); shot("$prefix-test"); back(); scrollTo("Tests"); tap("New"); shot("$prefix-new-test"); back() }
        part("$prefix-link") { room("Graph"); Thread.sleep(1500); scrollTo("Links"); compose.onAllNodes(hasText(" > ", substring = true) and hasClickAction()).onFirst().performScrollTo().performClick(); compose.waitForIdle(); shot("$prefix-link"); checkTouch("link"); scrollTo("You know better"); shot("$prefix-link-lower"); back() }
        part("$prefix-graph-tap") {
            fun river(id: String) = compose.onAllNodesWithContentDescription(id, substring = true).fetchSemanticsNodes().isNotEmpty()
            room("Graph"); compose.onAllNodesWithText("Life").onFirst().performScrollTo(); Thread.sleep(800)
            compose.onAllNodesWithContentDescription("Late phone use, before Sleep", substring = true).onFirst().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, 60f)) }; Thread.sleep(900)
            check(river("Sleep, after Late phone use")) { "a tap on a stream goes there" }; shot("$prefix-graph-stream")
            // What lies beside it depends on the day's samples: one swipe leaves it, and the other way brings it back.
            val main = androidx.compose.ui.test.SemanticsMatcher("the thing in the middle") { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }.any { Regex(", [0-9]+ (before|after|beside)").containsMatchIn(it) } }
            fun swipe(way: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) { compose.onAllNodes(main).onFirst().performTouchInput(way); Thread.sleep(900) }
            swipe { swipeRight() }; check(!river("Sleep, after Late phone use")) { "a swipe goes to the thing before it" }; shot("$prefix-graph-swiped")
            swipe { swipeLeft() }; check(river("Sleep, after Late phone use")) { "a swipe the other way comes back" }; shot("$prefix-graph-tapped"); scrollTo("Other links"); shot("$prefix-graph-other-links")
            compose.onAllNodesWithText("Life").onFirst().performScrollTo(); compose.onAllNodesWithContentDescription("Sleep, ", substring = true).onFirst().performClick(); Thread.sleep(600)
        }
        part("$prefix-sources-map") { room("Graph"); compose.onAllNodesWithText("Life").onFirst().performScrollTo(); tap("Sources"); Thread.sleep(800); shot("$prefix-graph-sources"); tap("Life") }
        part("$prefix-days") { room("Time"); tap("Day"); icon("Day before"); Thread.sleep(800); shot("$prefix-day-before"); tap(java.time.LocalDate.now().minusDays(1).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))); shot("$prefix-name-days"); back(); icon("Day after") }
        room("Today")
    }

    private fun settings(prefix: String) {
        room("Today"); icon("Settings"); shot("$prefix-settings"); checkTouch("settings")
        listOf("Sources" to "sources", "Measures" to "measures", "Sensitive" to "sensitive", "Backup" to "backup", "Privacy" to "privacy", "Delete everything" to "delete").forEach { (word, name) ->
            part("$prefix-$name") { scrollTo(word); tap(word); Thread.sleep(500); shot("$prefix-$name"); checkTouch(name); if (word == "Sources") { scrollTo("Who counts first"); shot("$prefix-$name-lower") }; back() }
        }
        back()
    }

    @Test fun journey() {
        shell("cmd uimode night yes")
        shell("settings put global hide_error_dialogs 1")
        note("device: ${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT}")
        note("health connect: ${HealthConnectSource(ctx).status()}")

        // 1. First launch: one button, and nothing read before it is pressed.
        var scenario = ActivityScenario.launch(MainActivity::class.java)
        waitText("Find your rhythm"); Thread.sleep(4000); dismissSystemDialogs(); shot("welcome"); checkTouch("welcome")
        assertEquals("nothing is read before Start", 0L, realCount())
        tap("Start"); waitText("Nothing recorded yet"); dismissSystemDialogs(); everyRoom("empty")

        // 2. Android's questions, and saying no.
        room("Today")
        part("health-connect-asks") { compose.onAllNodesWithText("Allow").onFirst().performClick(); Thread.sleep(3500); dismissSystemDialogs(); shot("health-connect-asks"); backToApp(); waitText("Nothing recorded yet"); shot("said-no") }
        part("usage-access") { compose.onAllNodesWithText("Allow").onLast().performClick(); Thread.sleep(2500); dismissSystemDialogs(); shot("usage-access"); backToApp() }

        // 3. Allowed: grant what the person would grant, put a few days into Health Connect, read.
        val grants = HealthConnectSource.PERMISSIONS + HealthConnectSource.MORE + listOf(
            "android.permission.health.WRITE_STEPS", "android.permission.health.WRITE_SLEEP", "android.permission.health.WRITE_HYDRATION",
            "android.permission.health.WRITE_RESTING_HEART_RATE", "android.permission.health.WRITE_HEART_RATE", "android.permission.health.WRITE_EXERCISE",
            HealthConnectSource.IN_BACKGROUND, HealthConnectSource.HISTORY,
        )
        grants.forEach { p -> shell("pm grant $pkg $p").takeIf { it.isNotBlank() }?.let { note("pm grant $p: $it") } }
        shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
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
        scenario.recreate(); Thread.sleep(1500)
        everyRoom("sparse"); checkSettled(zone); settings("real")

        // 3b. The phone's own state: silence it, and see whether Ebbflow was woken by the change.
        part("phone-state") {
            val before = AppDatabase.get(ctx).rhythmDao().looks(0).size
            shell("cmd notification set_dnd priority"); Thread.sleep(25_000)
            val looks = AppDatabase.get(ctx).rhythmDao().looks(0)
            note("phone state: $before looks, then ${looks.size} after Do Not Disturb was turned on; last ${looks.lastOrNull()}; woken by the change: ${looks.any { it.seen }}")
            shell("cmd notification set_dnd off")
        }

        // 4. A habit: added, tapped, taken back, and asked about by a reminder that can answer.
        part("habits") {
            room("Habits"); tap("Reading"); Thread.sleep(800); assertTrue("the habit was added", repo.state.value.a!!.mine.habits.any { it.label == "Reading" }); shot("habit-added")
            tap("Undo"); Thread.sleep(800); assertTrue("undo takes it back", repo.state.value.a!!.mine.habits.isEmpty())
            val today = repo.state.value.a!!.today; val at = java.time.LocalTime.now().plusMinutes(2)
            val h = ai.ebbflow.rhythm.Habit("walk", "habit.walk", "Evening walk", ai.ebbflow.rhythm.HabitHow.DONE, daysAWeek = 5, at = at.hour * 60 + at.minute, remind = true, since = today.toString())
            val w = ai.ebbflow.rhythm.Habit("water", "water.ml", "Water", ai.ebbflow.rhythm.HabitHow.AMOUNT, step = 250.0, since = today.toString())
            runBlocking { repo.change { it.copy(habits = listOf(h, w)) } }
            val notes = ctx.getSystemService(android.app.NotificationManager::class.java)
            val until = System.currentTimeMillis() + 240_000
            while (System.currentTimeMillis() < until && notes.activeNotifications.none { it.tag?.contains("walk") == true }) Thread.sleep(2000)
            val n = notes.activeNotifications.firstOrNull { it.tag?.contains("walk") == true }
            note("reminder: ${if (n == null) "did not come in four minutes" else "came"}")
            assertTrue("the reminder came", n != null)
            device.openNotification(); Thread.sleep(1500); shot("reminder"); device.pressBack(); Thread.sleep(800)
            n!!.notification.actions[0].actionIntent.send(); Thread.sleep(4000)
            assertEquals("Done on the reminder writes it down", 1.0, repo.state.value.habits!!.rows.first { it.id == "walk" }.today!!, 0.0)
            assertTrue("and clears the reminder", notes.activeNotifications.none { it.tag?.contains("walk") == true })
            ai.ebbflow.baseline.app.rhythm.Logger.intent(ctx, "water").send(); Thread.sleep(3000)
            assertEquals("one tap adds a glass", 250.0, repo.state.value.habits!!.rows.first { it.id == "water" }.today!!, 0.0)
            // A weight is typed. No tap may ever write one.
            val kg = ai.ebbflow.rhythm.Habit("h-weightkg", "weight.kg", "Weight", ai.ebbflow.rhythm.HabitHow.AMOUNT, step = 0.1, since = today.toString()); runBlocking { repo.change { it.copy(open = it.open + "weight.kg", habits = it.habits + kg) }; assertTrue("no weight from a tap", !repo.tap("h-weightkg")) }
            runBlocking { repo.change { it.copy(open = it.open - "weight.kg", habits = it.habits - kg) } }
            room("Habits"); shot("habits-logged")
            widget()
        }

        // 5. Another app of the person's reads the normal only after they say so.
        part("sharing") {
            fun ask(what: String) = ctx.contentResolver.query(android.net.Uri.parse("content://$pkg.shared/$what"), null, null, null, null)!!.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            assertEquals("nothing without a yes", null, ask("normal"))
            runBlocking { repo.change { it.copy(readers = setOf(pkg)) } }
            note("shared normal: ${ask("normal")?.length} characters, links: ${ask("links")?.length}")
            assertTrue("links come as a list", ask("links")!!.startsWith("["))
            runBlocking { repo.change { it.copy(readers = emptySet()) } }
            assertEquals("and nothing after a no", null, ask("links"))
        }

        // 6. Export the real record: the same call the button makes, then the button itself.
        val zip = File(ctx.cacheDir, "export-test.zip")
        runBlocking { FileOutputStream(zip).use { repo.writeRecord(it) } }
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            note("export: ${names.size} files, ${zip.length()} bytes: ${names.take(12)}")
            assertTrue("export has a manifest", "manifest.json" in names)
            assertTrue("export has its state", "local/ebbflow/state.json" in names)
            if (realAfterSync > 0) assertTrue("export has streams", names.any { it.startsWith("local/streams/") })
        }
        // The same record locked with a passphrase, opened and restored: nothing lost, nothing doubled.
        run {
            val pass = "four plain test words".toCharArray(); val locked = File(ctx.cacheDir, "backup-test.age")
            runBlocking {
                Age.encrypt(FileOutputStream(locked), pass).use { repo.writeRecord(it, locked = true) }
                val started = System.currentTimeMillis(); val holds = repo.check({ locked.inputStream() }, pass)
                val wrong = runCatching { repo.check({ locked.inputStream() }, "not the words".toCharArray()) }.exceptionOrNull()
                assertTrue("a wrong passphrase is told apart", wrong is ai.ebbflow.rhythm.Age.WrongPassphrase)
                val before = realCount(); val steps = repo.state.value.a!!.days.days("steps").toMap(); val habits = repo.state.value.a!!.mine.habits
                AppDatabase.get(ctx).clearAllTables()
                repo.restore({ locked.inputStream() }, pass)
                repo.restore({ locked.inputStream() }, pass)
                note("backup: ${locked.length()} bytes, ${holds.readings} readings, checked and restored twice in ${System.currentTimeMillis() - started} ms")
                assertEquals("every reading came back once", before, realCount())
                assertEquals("the settled days are the same", steps, repo.state.value.a!!.days.days("steps").toMap())
                assertEquals("habits came back", habits, repo.state.value.a!!.mine.habits)
            }
        }
        part("backup-page") { room("Today"); icon("Settings"); tap("Backup"); tap("Back up daily"); shot("backup-setup"); back(); tap("Backup"); tap("Export"); Thread.sleep(3000); dismissSystemDialogs(); shot("export-where"); backToApp(); home() }

        // 7. Stop one source: its readings are taken back.
        part("stop") {
            room("Today"); icon("Settings"); tap("Sources"); tap("Health Connect"); shot("stop-asks"); val held = repo.state.value.sources.counts["health"]; tap("Stop"); Thread.sleep(2000)
            assertTrue("it is off", "health" in repo.state.value.sources.off); assertEquals("its readings are gone", 0L, repo.state.value.sources.counts["health"] ?: 0L); shot("stopped")
            FileOutputStream(zip).use { o -> runBlocking { repo.writeRecord(o) } }
            ZipFile(zip).use { z -> assertTrue("an open export has nothing of a stopped source", z.entries().toList().none { it.name.contains("healthconnect") }) }
            tap("Read again"); Thread.sleep(1500); runBlocking { repo.sync() }
            assertEquals("read again: everything is back", held, repo.state.value.sources.counts["health"]); shot("read-again"); home()
        }

        // 7b. Weight, off: Android would allow it, and Ebbflow does not ask. On: it is read. Off again: hidden, and can be deleted.
        part("sensitive") {
            shell("pm grant $pkg ${HealthConnectSource.READ_WEIGHT}"); shell("pm grant $pkg android.permission.health.WRITE_WEIGHT")
            fun weights() = AppDatabase.get(ctx).rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE).count { it.key == "weight.kg" }
            runBlocking {
                val at = LocalDate.now(zone).minusDays(2).atTime(8, 0).atZone(zone).toInstant()
                HealthConnectClient.getOrCreate(ctx).insertRecords(listOf(androidx.health.connect.client.records.WeightRecord(time = at, zoneOffset = zone.rules.getOffset(at), weight = androidx.health.connect.client.units.Mass.kilograms(70.0), metadata = Metadata.manualEntry())))
                repo.sync(); assertEquals("off: not read", 0, weights())
                repo.change { it.copy(open = it.open + "weight.kg") }; repo.sync(); assertEquals("on: read", 1, weights())
                repo.change { it.copy(open = it.open - "weight.kg") }; repo.sync(); assertEquals("off again: kept, hidden", mapOf("weight.kg" to 1), repo.state.value.a!!.kept)
            }
            FileOutputStream(zip).use { o -> runBlocking { repo.writeRecord(o) } }
            ZipFile(zip).use { z -> assertTrue("off: in no open export", z.entries().toList().none { e -> z.getInputStream(e).readBytes().decodeToString().contains("weight.kg") }) }
            room("Today"); icon("Settings"); tap("Sensitive"); shot("sensitive-kept"); checkTouch("sensitive-kept"); tap("Delete"); shot("sensitive-delete"); tap("Delete"); Thread.sleep(1500)
            assertEquals("deleted for good", 0, weights()); home()
        }
        val realBeforeSamples = realCount()

        // 8. Two thin weeks, then five full months, of made-up samples.
        runBlocking { repo.enterSample(days = 14, density = 0.6) }; waitText("Made-up samples"); everyRoom("thin")
        runBlocking { repo.enterSample() }; waitText("Made-up samples"); everyRoom("full"); everyPage("full"); settings("full")
        run {
            val f = File(ctx.cacheDir, "during-samples.zip"); FileOutputStream(f).use { o -> runBlocking { repo.writeRecord(o, locked = true) } }
            ZipFile(f).use { z -> assertTrue("a backup made while samples show holds the person's own record", z.entries().toList().none { it.name.contains(SampleRecord.SRC.replace(':', '-')) }) }
            part("sample-widget") { widget() }
        }
        part("evening") { scenario.onActivity { inst.callActivityOnNewIntent(it, android.content.Intent(ctx, MainActivity::class.java).putExtra(MainActivity.OPEN, MainActivity.EVENING)) }; waitText("Today?"); shot("evening"); checkTouch("evening"); tap("Done") }
        // The evening is about the person's own day, so it left the samples. The rest looks at a full record again.
        assertTrue("a reminder never leads into samples", !repo.sampleMode); runBlocking { repo.enterSample() }

        // 9. Restart while samples are shown, larger text, and light.
        scenario.close()
        shell("settings put system font_scale 2.0"); scenario = ActivityScenario.launch(MainActivity::class.java); waitText("Made-up samples"); everyRoom("large"); part("large-settings") { room("Today"); icon("Settings"); shot("large-settings"); back() }
        scenario.close(); shell("settings put system font_scale 1.0"); shell("cmd uimode night no")
        scenario = ActivityScenario.launch(MainActivity::class.java); waitText("Made-up samples"); everyRoom("light"); everyPage("light")
        shell("cmd uimode night yes")

        // 10. Samples never reach the person's record, and leave without a trace.
        val realRows = AppDatabase.get(ctx).rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE)
        assertTrue("no sample row in the real record", realRows.none { it.src == SampleRecord.SRC })
        assertTrue("real record not reduced by samples", realRows.count { it.retractedAtMs == null }.toLong() >= realBeforeSamples)
        part("three-years") {
            val made = System.currentTimeMillis(); runBlocking { repo.enterSample(days = 1095) }; val rows = AppDatabase.sample(ctx).rhythmDao().activeCount()
            val st = ai.ebbflow.baseline.app.data.RoomRecordStore(AppDatabase.sample(ctx)); fun took(what: () -> Any?): Long { val x = System.currentTimeMillis(); what(); return System.currentTimeMillis() - x }
            note("three years, by part: settled ${took { st.settled() }} ms, plain days ${took { st.plainDays() }} ms, plain sources ${took { st.plainSources() }} ms, seen ${took { st.bodySeen(0, Long.MAX_VALUE) }} ms, body days ${took { st.bodyDays() }} ms, counts ${took { st.counts() }} ms, span ${took { st.span() }} ms")
            val t = System.currentTimeMillis(); val a = ai.ebbflow.rhythm.Ledger(ai.ebbflow.baseline.app.data.RoomRecordStore(AppDatabase.sample(ctx)), "t").analyse(); val opened = System.currentTimeMillis() - t
            val v = System.currentTimeMillis(); a.views.today(); val drawn = System.currentTimeMillis() - v; val g = System.currentTimeMillis(); ai.ebbflow.rhythm.LifeGraph.of(a)
            note("three years: $rows readings, made in ${t - made} ms, opened cold in $opened ms, Today in $drawn ms, links and graph in ${System.currentTimeMillis() - g} ms")
            Thread.sleep(1500); room("Graph"); Thread.sleep(3000); shot("three-years-graph"); room("Time"); tap("Year"); shot("three-years-year")
        }
        tap("Leave"); compose.waitUntil(20_000) { !repo.sampleMode }; Thread.sleep(1500)
        assertTrue("sample file deleted", !ctx.getDatabasePath(AppDatabase.SAMPLE_NAME).exists())

        // 11. The headset page, with no headset.
        part("headset") { room("Today"); icon("Settings"); tap("Sources"); scrollTo("EEG headset"); tap("EEG headset"); shot("eeg-headset"); home() }

        // 12. Delete everything, and mean it.
        room("Today"); icon("Settings"); scrollTo("Delete everything"); tap("Delete everything"); tap("I can't get this back"); tap("Delete"); waitText("Find your rhythm"); shot("deleted")
        assertEquals("no reading is left", 0, AppDatabase.get(ctx).rhythmDao().between(Long.MIN_VALUE, Long.MAX_VALUE).size)
        assertEquals("no habit is left", null, AppDatabase.get(ctx).rhythmDao().text("mine"))
        scenario.close()
        note("done: $n screenshots, problems: $problems")
        assertTrue("every step ran: $problems", problems.isEmpty())
    }

    /** The widget as the home screen would draw it. */
    private fun widget() {
        val bmp = arrayOfNulls<Bitmap>(1)
        inst.runOnMainSync {
            val v = ai.ebbflow.baseline.app.rhythm.LogWidget.draw(ctx).apply(ctx, android.widget.FrameLayout(ctx)); val d = ctx.resources.displayMetrics.density
            v.measure(android.view.View.MeasureSpec.makeMeasureSpec((280 * d).toInt(), android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec((200 * d).toInt(), android.view.View.MeasureSpec.EXACTLY)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            bmp[0] = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        }
        FileOutputStream(File(out, "%02d-widget.png".format(++n))).use { bmp[0]!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun healthConnectSteps(day: LocalDate): Long? = runBlocking {
        val zone = ZoneId.systemDefault()
        HealthConnectClient.getOrCreate(ctx).aggregate(androidx.health.connect.client.request.AggregateRequest(setOf(StepsRecord.COUNT_TOTAL),
            androidx.health.connect.client.time.TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant())))[StepsRecord.COUNT_TOTAL]
    }

    private fun realCount(): Long = AppDatabase.get(ctx).rhythmDao().activeCount()

    /** The day before yesterday, as seeded below: both devices on one walk, the phone alone on another, and a run. */
    private fun checkSettled(zone: ZoneId) {
        val day = LocalDate.now(zone).minusDays(2)
        val s = repo.state.value.a!!.resolved; val on = kotlinx.datetime.LocalDate(day.year, day.monthValue, day.dayOfMonth)
        val steps = s["steps"]?.get(on)
        note("steps on $day: ${steps?.value} from ${steps?.parts}; others ${steps?.others}; stretches ${steps?.stretches?.map { it.device to it.why }}")
        if (steps == null) { note("steps were not settled: Health Connect was not seeded"); return }
        assertEquals("the walk counts once, the phone fills in, the run is the running watch's", 3000.0 + 1500.0 + 4800.0, steps.value, 1.0)
        assertEquals("the running watch leads the run", Why.ACTIVITY, steps.stretches.last().why)
        val sleep = s["sleep.minutes"]?.get(on)
        note("sleep on $day: ${sleep?.value}, ${sleep?.certainty}, ${sleep?.others}")
        assertEquals("one night, and not two added up", 450.0, sleep!!.value, 1.0)
        note("sources: ${ai.ebbflow.rhythm.LifeGraph.sources(repo.state.value.a!!, repo.state.value.names::of).nodes.map { it.id }}")
        val hc = healthConnectSteps(day)
        note("Health Connect's own total for the same day: $hc")
        // A deletion and an edit at the source are followed.
        runBlocking {
            val client = HealthConnectClient.getOrCreate(ctx)
            val from = day.atStartOfDay(zone).toInstant()
            val mark = client.getChangesToken(androidx.health.connect.client.request.ChangesTokenRequest(setOf(StepsRecord::class)))
            client.deleteRecords(StepsRecord::class, androidx.health.connect.client.time.TimeRangeFilter.between(from.plusSeconds(17 * 3600), from.plusSeconds(20 * 3600)))
            note("changes Health Connect told of after the deletion: ${client.getChanges(mark).changes.map { it::class.simpleName }}; its own total now: ${healthConnectSteps(day)}")
            repo.sync()
        }
        val after = repo.state.value.a!!.resolved["steps"]?.get(on)?.value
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
