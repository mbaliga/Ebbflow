package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.bluetooth.BluetoothPermissions
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.baseline.app.ui.theme.EbbflowTheme
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asystemofcells.hyle.cells.HyleBanner
import com.asystemofcells.hyle.cells.HyleBannerAction
import com.asystemofcells.hyle.cells.HyleBannerTone
import com.asystemofcells.hyle.cells.HyleButtonTone
import com.asystemofcells.hyle.cells.HyleConfirmAction
import com.asystemofcells.hyle.cells.HyleConfirmContent
import com.asystemofcells.hyle.cells.HyleConfirmSpec
import com.asystemofcells.hyle.cells.HyleMark
import com.asystemofcells.hyle.cells.HyleStatusRole
import com.asystemofcells.hyle.cells.HyleStatusSpec
import com.asystemofcells.hyle.cells.HyleStatuses
import com.asystemofcells.hyle.cells.HyleTabBar
import com.asystemofcells.hyle.cells.HyleTabSpec
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.time.LocalDate

/** Single-activity host: five rooms (Rhythm, Changes, Constellation, Normal, Sources) and the EEG recorder. */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val vm: RhythmViewModel = viewModel()
            val eegVm: StreamViewModel = viewModel()
            val state by vm.state.collectAsStateWithLifecycle()
            val message by vm.message.collectAsStateWithLifecycle()
            var tab by rememberSaveable { mutableIntStateOf(0) }
            // The day across time (epoch day and signal), or one signal, opened over the rooms.
            var openDay by rememberSaveable { mutableStateOf<Long?>(null) }
            var openDayKey by rememberSaveable { mutableStateOf<String?>(null) }
            var openSignal by rememberSaveable { mutableStateOf<String?>(null) }
            var recorder by rememberSaveable { mutableStateOf(false) }
            // A withdrawal waiting for the person's yes: source id to its name.
            var withdrawing by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }

            LifecycleResumeEffect(Unit) {
                vm.refreshSources()
                onPauseOrDispose { }
            }

            val healthPermissions = rememberLauncherForActivityResult(
                PermissionController.createRequestPermissionResultContract(),
            ) { vm.sync() }
            val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                if (uri != null) vm.export(uri)
            }
            val saveBaseline = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                if (uri != null) vm.saveBaseline(uri)
            }
            val feedPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                vm.sync()
            }
            val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                if (grants.values.all { it }) eegVm.start()
            }

            EbbflowTheme {
                val c = LocalHyleColors.current
                Box(Modifier.fillMaxSize().background(c.ink).safeDrawingPadding()) { Column(Modifier.fillMaxSize()) {
                    if (state.sample && !recorder) {
                        HyleBanner(
                            tone = HyleBannerTone.WARNING,
                            status = HyleStatusSpec(HyleMark.MODIFIED_TILDE, "SAMPLE DATA", "SAMPLE", HyleStatusRole.WARNING, "sample data"),
                            body = "Made-up data, to explore Ebbflow. Your own record is kept apart and is not shown.",
                            actions = listOf(HyleBannerAction("Leave sample data", { vm.leaveSample() })),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    message?.let { line ->
                        HyleBanner(
                            tone = HyleBannerTone.NEUTRAL,
                            status = HyleStatuses.DONE,
                            body = line,
                            actions = listOf(HyleBannerAction("OK", { vm.messageShown() })),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (recorder) {
                        BackHandler { recorder = false; vm.sync() }
                        val eeg by eegVm.state.collectAsStateWithLifecycle()
                        val recent by eegVm.recent.collectAsStateWithLifecycle()
                        StreamScreen(
                            state = eeg,
                            persistedCount = recent.size,
                            onStart = {
                                if (BluetoothPermissions.allGranted(this@MainActivity)) eegVm.start()
                                else bluetooth.launch(BluetoothPermissions.required())
                            },
                            onStop = eegVm::stop,
                            onBack = { recorder = false; vm.sync() },
                        )
                    } else if (openSignal != null) {
                        BackHandler { openSignal = null }
                        SignalScreen(state, vm.repo, openSignal!!, onBack = { openSignal = null },
                            onDay = { d -> openDayKey = openSignal; openDay = d.toEpochDay(); openSignal = null }, onKeep = { vm.setRules(it) })
                    } else if (openDay != null) {
                        BackHandler { openDay = null }
                        DayScreen(state, vm.repo, LocalDate.ofEpochDay(openDay!!), openDayKey, onBack = { openDay = null }, onSignal = { openSignal = it })
                    } else Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (tab) {
                                0 -> RhythmScreen(state, onOpenSources = { tab = 4 }, onSample = { vm.enterSample() },
                                    onDay = { openDayKey = null; openDay = LocalDate.now().toEpochDay() }, onSignal = { openSignal = it })
                                1 -> ChangesScreen(state)
                                2 -> GraphScreen(state, onDay = { k -> openDayKey = k; openDay = LocalDate.now().minusDays(1).toEpochDay() }, onSignal = { openSignal = it })
                                3 -> NormalScreen(state, onSelect = vm::select, onSaveBaseline = {
                                    saveBaseline.launch("baseline-${state.baselineHistory.firstOrNull()?.window?.until ?: LocalDate.now()}.json")
                                })
                                else -> SourcesScreen(state, SourceActions(
                                    connectHealth = { healthPermissions.launch(HealthConnectSource.PERMISSIONS) },
                                    installHealth = {
                                        runCatching {
                                            startActivity(Intent(Intent.ACTION_VIEW,
                                                Uri.parse("market://details?id=com.google.android.apps.healthdata")))
                                        }
                                    },
                                    openUsage = { runCatching { startActivity(vm.repo.usageSource.settingsIntent()) } },
                                    openEeg = { recorder = true },
                                    askHealth = { p -> healthPermissions.launch(setOf(p)) },
                                    watchPhone = { vm.watchPhone() },
                                    setRules = { vm.setRules(it) },
                                    allowFeed = { pkg -> feedPermission.launch(vm.repo.feedSource.permissionFor(pkg)) },
                                    withdraw = { id, title -> withdrawing = id to title },
                                    reconnect = { vm.reconnect(it) },
                                    sync = { vm.sync() },
                                    export = { exportZip.launch("ebbflow-${LocalDate.now()}.repo.zip") },
                                    sample = { vm.enterSample(); tab = 0 },
                                    privacy = { startActivity(Intent(this@MainActivity, PrivacyActivity::class.java)) },
                                )) {
                                    val backup by vm.backup.collectAsStateWithLifecycle()
                                    val writing by vm.writing.collectAsStateWithLifecycle()
                                    BackupPanel(backup, writing, state.sample, vm.backupActions)
                                }
                            }
                        }
                        HyleTabBar(tabs = TABS, selected = tab, onSelect = { tab = it }, position = "BOTTOM")
                    }
                    }
                } }
                val restoring by vm.restoring.collectAsStateWithLifecycle()
                restoring?.let { RestoreDialog(it, vm.backupActions) }
                withdrawing?.let { (id, title) ->
                    val n = state.sources.counts[id] ?: 0L
                    // Hyle's confirmation, on an opaque surface in a real dialog window: the glass scrim of
                    // HyleConfirmDialog let the screen behind show through the text on the emulator.
                    Dialog(onDismissRequest = { withdrawing = null }) {
                    Box(Modifier.background(c.raised, RoundedCornerShape(12.dp)).padding(4.dp)) {
                    HyleConfirmContent(
                        spec = HyleConfirmSpec(
                            title = "Withdraw what $title recorded?",
                            body = "Its readings leave your rhythm, your normal, the changes and the graph, and Ebbflow stops reading it. " +
                                "Your exported record still lists them as withdrawn, so the history stays honest.",
                            safe = HyleConfirmAction("Keep them"),
                            risky = HyleConfirmAction("Withdraw ${plural(n, "reading")}"),
                            riskyTone = HyleButtonTone.DANGER_OUTLINE,
                            facts = listOf(
                                "You can connect it again later; what is withdrawn now stays withdrawn.",
                                if (id == SourceIds.HEALTH) "Health Connect keeps its own copy. Change what it shares in Health Connect." else if (id == SourceIds.PHONE) "Ebbflow stops noting them until you start it again." else
                                    "The app keeps its own data. This only changes Ebbflow's record.",
                            ),
                        ),
                        onSafe = { withdrawing = null },
                        onNeutral = { withdrawing = null },
                        onRisky = { vm.withdraw(id); withdrawing = null },
                    )
                    }
                    }
                }
            }
        }
    }

    private companion object {
        val TABS = listOf(
            HyleTabSpec("Rhythm") { tint ->
                val p = Path().apply {
                    moveTo(0f, size.height / 2)
                    cubicTo(size.width * 0.25f, 0f, size.width * 0.25f, size.height, size.width / 2, size.height / 2)
                    cubicTo(size.width * 0.75f, 0f, size.width * 0.75f, size.height, size.width, size.height / 2)
                }
                drawPath(p, tint, style = Stroke(2f))
            },
            HyleTabSpec("Changes") { tint ->
                val p = Path().apply {
                    moveTo(0f, size.height * 0.75f); lineTo(size.width * 0.5f, size.height * 0.75f)
                    lineTo(size.width * 0.5f, size.height * 0.25f); lineTo(size.width, size.height * 0.25f)
                }
                drawPath(p, tint, style = Stroke(2f))
            },
            HyleTabSpec("Constellation") { tint ->
                val a = Offset(size.width * 0.2f, size.height * 0.7f)
                val b = Offset(size.width * 0.5f, size.height * 0.2f)
                val d = Offset(size.width * 0.8f, size.height * 0.65f)
                drawLine(tint, a, b, 1.5f); drawLine(tint, b, d, 1.5f); drawLine(tint, a, d, 1.5f)
                listOf(a, b, d).forEach { drawCircle(tint, size.minDimension * 0.12f, it) }
            },
            HyleTabSpec("Normal") { tint ->
                drawRect(tint.copy(alpha = 0.4f), topLeft = Offset(0f, size.height * 0.3f),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height * 0.4f))
                drawLine(tint, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2f)
            },
            HyleTabSpec("Sources") { tint ->
                drawCircle(tint, size.minDimension * 0.4f, center, style = Stroke(2f))
                drawCircle(tint, size.minDimension * 0.12f, center)
            },
        )
    }
}
