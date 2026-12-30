package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.bluetooth.BluetoothPermissions
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.now.Bubble
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.baseline.app.ui.kit.UndoBar
import ai.ebbflow.baseline.app.ui.rooms.Shell
import ai.ebbflow.baseline.app.ui.theme.EbbflowTheme
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.SourceRules
import com.asystemofcells.rhythmnow.RhythmNowContract
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import java.time.Duration
import java.time.Instant
import java.time.LocalDate as Day
import java.time.ZoneId

/** The one window: it holds Android's questions and pickers, and hands everything else to the screens. */
class MainActivity : ComponentActivity() {
    private val vm: EbbflowViewModel by viewModels()

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); follow(intent) }

    /** Where a reminder, the widget or the tile leads. */
    private fun follow(intent: Intent?) {
        // Runout or Liftoff asks to be switched on. Which app asked is not taken at its word: the page lists them all, and the person chooses.
        if (intent?.action == RhythmNowContract.ACTION_ALLOW) { intent.action = Intent.ACTION_MAIN; vm.evening.value = false; vm.home(); vm.go(Place.Sharing); return }
        val to = intent?.getStringExtra(OPEN) ?: return; intent.removeExtra(OPEN)
        if (to == HEADSET) { vm.evening.value = false; if (vm.pages.value.lastOrNull().let { it != Place.Recorder && it != Place.Teach }) vm.go(Place.Recorder); return }
        // A reminder and the tile are about the person's own days, never about samples.
        if (vm.repo.sampleMode && (to.startsWith(EVENING) || to.startsWith(TEST))) { vm.leaveSamplesFor { lead(to) }; return }
        lead(to)
    }

    private fun lead(to: String) {
        // Before Start there is no day to answer for.
        if (!vm.repo.state.value.started) return
        when { to.startsWith(EVENING) -> { vm.home(); vm.eveningDay = to.substringAfter(':', "").toLongOrNull(); vm.evening.value = true }; to == TODAY -> { vm.evening.value = false; vm.toToday.value++; vm.home() }; to.startsWith(TEST) -> { vm.evening.value = false; vm.home(Room.HABITS); vm.go(Place.Test(to.removePrefix(TEST))) } }
    }

    override fun onStart() { super.onStart(); Bubble.inApp.value = true }
    override fun onStop() { Bubble.inApp.value = false; super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Back from Recents is no new tap on the reminder that once opened it.
        if (savedInstanceState == null && (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) follow(intent)
        setContent {
            val recorder: StreamViewModel = viewModel()
            val s by vm.scene.collectAsStateWithLifecycle(); val room by vm.room.collectAsStateWithLifecycle(); val pages by vm.pages.collectAsStateWithLifecycle(); val evening by vm.evening.collectAsStateWithLifecycle(); val told by vm.told.collectAsStateWithLifecycle(); val toToday by vm.toToday.collectAsStateWithLifecycle()
            var asked by rememberSaveable { mutableStateOf(false) }

            LifecycleResumeEffect(Unit) { vm.catchUp(); onPauseOrDispose { } }
            // A screen left open turns to the new day by itself, and takes in what came meanwhile.
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { val z = ZoneId.systemDefault(); delay(minOf(15 * 60_000L, Duration.between(Instant.now(), Day.now(z).plusDays(1).atStartOfDay(z).toInstant()).toMillis() + 500)); vm.catchUp() } } }

            var askedAt by remember { mutableStateOf(0L) }
            val health = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
                // After two refusals Android answers for the person without showing anything. Health Connect's own page still can.
                if (got.isEmpty() && SystemClock.elapsedRealtime() - askedAt < 700) runCatching { startActivity(HealthConnectClient.getHealthConnectManageDataIntent(this)) }
                vm.sync()
            }
            fun ask(what: Set<String>) { val left = what - vm.repo.state.value.sources.health; if (left.isEmpty()) vm.sync() else { askedAt = SystemClock.elapsedRealtime(); health.launch(left) } }
            // Refused twice, Android asks no more: its own page for Ebbflow still can.
            fun refused(what: String) { if (SystemClock.elapsedRealtime() - askedAt < 700) runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) } else vm.say(what) }
            val feed = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> if (!yes) refused("Not allowed, so not read"); vm.sync() }
            val notes = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> if (!yes) vm.say("Reminders are off in Android") }
            var madeUp by rememberSaveable { mutableStateOf(false) }
            val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { g -> if (BluetoothPermissions.allGranted(this)) recorder.start(madeUp) else refused("Recording needs Bluetooth") }
            // Android's own page says yes or no to the bubble. Back from it, the switch says what is true.
            val float = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (Bubble.allowed(this)) recorder.bubble(true) else vm.say("No bubble. The notification says the same.") }
            val usage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.sync() }
            val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::export) }
            val normal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::saveNormal) }
            val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { if (vm.pages.value.lastOrNull() != Place.Restore) vm.go(Place.Restore); vm.restoreFrom(u) } }
            val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) vm.backupStart(u) else vm.passphrase = null }

            val act = remember { object : Acts {
                override fun go(to: Place) = vm.go(to)
                override fun back() = vm.back()
                override fun start() = vm.start()
                override fun samples(on: Boolean) = vm.samples(on)
                override fun refresh() = vm.refresh()
                override fun stop(id: String) = vm.stop(id)
                override fun allow(id: String) {
                    val src = vm.repo.state.value.sources
                    if (id in src.off) { vm.reconnect(id); if (id != SourceIds.HEALTH || src.health.isNotEmpty()) return }
                    when {
                        id == SourceIds.HEALTH && src.healthConnect == HealthConnectSource.Status.NEEDS_UPDATE -> view("market://details?id=com.google.android.apps.healthdata")
                        id == SourceIds.HEALTH || id == EbbflowViewModel.REST -> ask(HealthConnectSource.PERMISSIONS)
                        id == SourceIds.USAGE -> runCatching { usage.launch(vm.repo.usageSource.settingsIntent()) }.onFailure { runCatching { usage.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
                        id == SourceIds.PHONE -> vm.watchPhone()
                        id == EbbflowViewModel.MORE -> ask(vm.repo.healthSource.offered())
                        id == EbbflowViewModel.HISTORY -> ask(setOf(HealthConnectSource.HISTORY))
                        id == EbbflowViewModel.CLOSED -> ask(setOf(HealthConnectSource.IN_BACKGROUND))
                        id.startsWith("feed:") -> { askedAt = SystemClock.elapsedRealtime(); feed.launch(vm.repo.feedSource.permissionFor(id.removePrefix("feed:"))) }
                        else -> HealthConnectSource.SENSITIVE[id]?.takeIf { src.healthConnect == HealthConnectSource.Status.AVAILABLE }?.let { if (it !in src.health) ask(setOf(it)) else vm.sync() }
                    }
                }
                override fun change(say: String?, by: (Mine) -> Mine) = vm.change(say, by)
                override fun log(h: Habit, day: LocalDate, value: Double?) = vm.log(h, day, value)
                override fun unlog(h: Habit, day: LocalDate) = vm.unlog(h, day)
                override fun drop(key: String) = vm.drop(key)
                override fun hush(id: String) = vm.hush(id)
                override fun rules(by: (SourceRules) -> SourceRules) = vm.rules(by)
                override fun select(key: String, on: Boolean) = vm.select(key, on)
                override suspend fun lines(day: LocalDate, key: String?) = vm.repo.lines(day, key)
                override suspend fun graph(a: Analysis) = vm.repo.graph(a)
                override suspend fun preview(r: SourceRules) = vm.repo.preview(r)
                /** The person's own record, also while samples show. */
                override fun export() = export.launch("ebbflow-${Day.now()}.repo.zip")
                override fun saveNormal() = normal.launch("baseline-${Day.now()}.json")
                override fun backupStart(passphrase: String) { vm.passphrase = passphrase; folder.launch(null) }
                override fun backupNow() = vm.backupNow()
                override fun backupStop() = vm.backupStop()
                override fun restorePick() = restore.launch(arrayOf("*/*"))
                override fun restoreUnlock(passphrase: String) = vm.restoreUnlock(passphrase)
                override fun restoreGo() = vm.restoreGo()
                override fun restoreCancel() = vm.restoreCancel()
                override fun remind() { if (!vm.scene.value.reminders) { if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED || (asked && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) else { asked = true; notes.launch(Manifest.permission.POST_NOTIFICATIONS) } } }
                override fun deleteAll() = vm.deleteAll()
                override fun follow(pkg: String, on: Boolean) = vm.follow(pkg, on)
            } }

            EbbflowTheme { Ground {
                Shell(s, act, room, { vm.room.value = it }, pages, evening, { vm.evening.value = false }, vm.eveningDay, toToday) { page ->
                    val eeg by recorder.state.collectAsStateWithLifecycle(); val now by recorder.now.collectAsStateWithLifecycle(); val kept by recorder.kept.collectAsStateWithLifecycle()
                    if (page == Place.Teach) TeachPage(eeg, now, recorder::teach) { recorder.stopTeaching(); vm.back() }
                    else RecorderPage(eeg, now, kept, s.following.size.takeIf { s.followers.isNotEmpty() }, floats = Bubble.allowed(this@MainActivity), object : HeadsetActs {
                        override fun start(madeUpOne: Boolean) { madeUp = madeUpOne; if (BluetoothPermissions.allGranted(this@MainActivity)) recorder.start(madeUpOne) else { askedAt = SystemClock.elapsedRealtime(); bluetooth.launch(BluetoothPermissions.required()) } }
                        override fun stop() = recorder.stop()
                        override fun restAgain() = recorder.restAgain()
                        override fun bubble(on: Boolean) { if (!on) recorder.bubble(false) else if (Bubble.allowed(this@MainActivity)) recorder.bubble(true) else runCatching { float.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null))) }.onFailure { vm.say("This phone doesn't allow bubbles") } }
                        override fun go(to: Place) = vm.go(to)
                        override fun back() { vm.back(); vm.sync() }
                    })
                }
                UndoBar(told?.text, told?.undo?.let { { vm.undo() } }, above = if (pages.isEmpty() && !evening) 64.dp else 84.dp) { vm.told.value = null }
            } }
            BackHandler(evening || pages.isNotEmpty() || room != Room.TODAY) { if (evening) vm.evening.value = false else if (pages.isNotEmpty()) { if (pages.last() == Place.Restore) vm.restoreCancel(); vm.back() } else vm.room.value = Room.TODAY }
            LaunchedEffect(told) { val t = told ?: return@LaunchedEffect; delay(getSystemService(android.view.accessibility.AccessibilityManager::class.java).let { m -> val ms = if (t.undo != null) 8_000 else 4_000; if (Build.VERSION.SDK_INT >= 29) m.getRecommendedTimeoutMillis(ms, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT) else ms }.toLong()); if (vm.told.value === t) vm.told.value = null }
        }
    }

    private fun view(to: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(to))) } }

    companion object {
        const val OPEN = "open"
        const val EVENING = "evening"
        const val TODAY = "today"
        const val TEST = "test:"
        const val HEADSET = "headset"
    }
}
