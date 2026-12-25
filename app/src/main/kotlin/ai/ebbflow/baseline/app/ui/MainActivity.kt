package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.bluetooth.BluetoothPermissions
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.baseline.app.ui.kit.UndoBar
import ai.ebbflow.baseline.app.ui.rooms.Shell
import ai.ebbflow.baseline.app.ui.theme.EbbflowTheme
import ai.ebbflow.rhythm.Analysis
import ai.ebbflow.rhythm.Habit
import ai.ebbflow.rhythm.Mine
import ai.ebbflow.rhythm.SourceRules
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import java.time.LocalDate as Day

/** The one window: it holds Android's questions and pickers, and hands everything else to the screens. */
class MainActivity : ComponentActivity() {
    private val vm: EbbflowViewModel by viewModels()

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); follow(intent) }

    /** Where a reminder, the widget or the tile leads. */
    private fun follow(intent: Intent?) {
        val to = intent?.getStringExtra(OPEN) ?: return; intent.removeExtra(OPEN)
        when { to == EVENING -> { vm.home(); vm.evening.value = true }; to == TODAY -> { vm.evening.value = false; vm.home() }; to.startsWith(TEST) -> { vm.evening.value = false; vm.home(Room.HABITS); vm.go(Place.Test(to.removePrefix(TEST))) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        follow(intent)
        setContent {
            val recorder: StreamViewModel = viewModel()
            val s by vm.scene.collectAsStateWithLifecycle(); val room by vm.room.collectAsStateWithLifecycle(); val pages by vm.pages.collectAsStateWithLifecycle(); val evening by vm.evening.collectAsStateWithLifecycle(); val told by vm.told.collectAsStateWithLifecycle()
            var pass by remember { mutableStateOf<String?>(null) }; var asked by rememberSaveable { mutableStateOf(false) }

            LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose { } }

            val health = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.sync() }
            val feed = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.sync() }
            val notes = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> if (!yes) vm.say("Reminders are off in Android") }
            val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { g -> if (g.values.all { it }) recorder.start() }
            val usage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.sync() }
            val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::export) }
            val normal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::saveNormal) }
            val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { if (vm.pages.value.lastOrNull() != Place.Restore) vm.go(Place.Restore); vm.restoreFrom(u) } }
            val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> val p = pass; pass = null; if (u != null && p != null) vm.backupStart(u, p) }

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
                        id == SourceIds.HEALTH -> health.launch(HealthConnectSource.PERMISSIONS)
                        id == SourceIds.USAGE -> runCatching { usage.launch(vm.repo.usageSource.settingsIntent()) }.onFailure { runCatching { usage.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
                        id == SourceIds.PHONE -> vm.watchPhone()
                        id == EbbflowViewModel.MORE -> health.launch(vm.repo.healthSource.offered())
                        id == EbbflowViewModel.HISTORY -> health.launch(setOf(HealthConnectSource.HISTORY))
                        id == EbbflowViewModel.CLOSED -> health.launch(setOf(HealthConnectSource.IN_BACKGROUND))
                        id.startsWith("feed:") -> feed.launch(vm.repo.feedSource.permissionFor(id.removePrefix("feed:")))
                        else -> HealthConnectSource.SENSITIVE[id]?.takeIf { src.healthConnect == HealthConnectSource.Status.AVAILABLE }?.let { health.launch(setOf(it)) }
                    }
                }
                override fun change(say: String?, by: (Mine) -> Mine) = vm.change(say, by)
                override fun log(h: Habit, day: LocalDate, value: Double?) = vm.log(h, day, value)
                override fun unlog(h: Habit, day: LocalDate) = vm.unlog(h, day)
                override fun rules(r: SourceRules) = vm.rules(r)
                override fun select(key: String, on: Boolean) = vm.select(key, on)
                override suspend fun lines(day: LocalDate, key: String?) = vm.repo.lines(day, key)
                override suspend fun graph(a: Analysis, type: Float) = vm.repo.graph(a, type)
                override suspend fun preview(r: SourceRules) = vm.repo.preview(r)
                override fun export() = if (vm.repo.sampleMode) vm.say("Samples are never saved") else export.launch("ebbflow-${Day.now()}.repo.zip")
                override fun saveNormal() = normal.launch("baseline-${Day.now()}.json")
                override fun backupStart(passphrase: String) { pass = passphrase; folder.launch(null) }
                override fun backupNow() = vm.backupNow()
                override fun backupStop() = vm.backupStop()
                override fun restorePick() = restore.launch(arrayOf("*/*"))
                override fun restoreUnlock(passphrase: String) = vm.restoreUnlock(passphrase)
                override fun restoreGo() = vm.restoreGo()
                override fun restoreCancel() = vm.restoreCancel()
                override fun remind() { if (Build.VERSION.SDK_INT >= 33 && !vm.scene.value.reminders) { if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) else { asked = true; notes.launch(Manifest.permission.POST_NOTIFICATIONS) } } }
                override fun deleteAll() = vm.deleteAll()
            } }

            EbbflowTheme { Ground {
                Shell(s, act, room, { vm.room.value = it }, pages.lastOrNull(), evening, { vm.evening.value = false }) {
                    val eeg by recorder.state.collectAsStateWithLifecycle()
                    RecorderPage(eeg, { if (BluetoothPermissions.allGranted(this@MainActivity)) recorder.start() else bluetooth.launch(BluetoothPermissions.required()) }, recorder::stop) { vm.back(); vm.sync() }
                }
                UndoBar(told?.text, told?.undo?.let { { vm.undo() } }, above = if (pages.isEmpty() && !evening) 64.dp else 84.dp) { vm.told.value = null }
            } }
            BackHandler(evening || pages.isNotEmpty() || room != Room.TODAY) { if (evening) vm.evening.value = false else if (pages.isNotEmpty()) { if (pages.last() == Place.Restore) vm.restoreCancel(); vm.back() } else vm.room.value = Room.TODAY }
            LaunchedEffect(told) { val t = told ?: return@LaunchedEffect; delay(if (t.undo != null) 8_000 else 4_000); if (vm.told.value === t) vm.told.value = null }
        }
    }

    private fun view(to: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(to))) } }

    companion object {
        const val OPEN = "open"
        const val EVENING = "evening"
        const val TODAY = "today"
        const val TEST = "test:"
    }
}
