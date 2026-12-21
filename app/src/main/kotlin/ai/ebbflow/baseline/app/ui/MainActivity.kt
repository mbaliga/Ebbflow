package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.bluetooth.BluetoothPermissions
import ai.ebbflow.baseline.app.ingest.HealthConnectSource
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
            var tab by rememberSaveable { mutableIntStateOf(0) }
            var recorder by rememberSaveable { mutableStateOf(false) }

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
            val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                if (grants.values.all { it }) eegVm.start()
            }

            EbbflowTheme {
                val c = LocalHyleColors.current
                Box(Modifier.fillMaxSize().background(c.ink).safeDrawingPadding()) {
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
                        )
                    } else Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (tab) {
                                0 -> RhythmScreen(state, onOpenSources = { tab = 4 })
                                1 -> ChangesScreen(state)
                                2 -> GraphScreen(state)
                                3 -> NormalScreen(state, onSelect = vm::select, onSaveBaseline = {
                                    saveBaseline.launch("baseline-${state.baselineHistory.firstOrNull()?.window?.until ?: LocalDate.now()}.json")
                                })
                                else -> SourcesScreen(
                                    state = state,
                                    onConnectHealth = { healthPermissions.launch(HealthConnectSource.PERMISSIONS) },
                                    onInstallHealth = {
                                        startActivity(Intent(Intent.ACTION_VIEW,
                                            Uri.parse("market://details?id=com.google.android.apps.healthdata")))
                                    },
                                    onOpenUsage = { startActivity(vm.repo.usageSource.settingsIntent()) },
                                    onOpenEeg = { recorder = true },
                                    onSync = vm::sync,
                                    onExport = { exportZip.launch("ebbflow-${LocalDate.now()}.repo.zip") },
                                    onPrivacy = { startActivity(Intent(this@MainActivity, PrivacyActivity::class.java)) },
                                )
                            }
                        }
                        HyleTabBar(tabs = TABS, selected = tab, onSelect = { tab = it }, position = "BOTTOM")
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
