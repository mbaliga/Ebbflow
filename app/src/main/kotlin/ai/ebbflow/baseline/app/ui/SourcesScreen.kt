package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.text.DateFormat
import java.util.Date

/**
 * Where the record comes from, and the only way it leaves: an export you start and save where you
 * choose. Ebbflow has no internet permission, so there is nowhere else for it to go.
 */
@Composable
fun SourcesScreen(
    state: RhythmState,
    onConnectHealth: () -> Unit,
    onInstallHealth: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenEeg: () -> Unit,
    onSync: () -> Unit,
    onExport: () -> Unit,
    onPrivacy: () -> Unit,
) {
    val c = LocalHyleColors.current
    val s = state.sources
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            HyleTitle("Sources")
            Text(
                "Everything stays on this phone. Ebbflow cannot use the internet: it has no permission to.",
                style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            )
        }
        item {
            SourceCard(
                title = "Health Connect",
                detail = when (s.healthConnect) {
                    HealthConnectSource.Status.AVAILABLE ->
                        if (s.healthGranted == 0) "Steps, heart, sleep and exercise from your watch and apps. Read only."
                        else "Reading ${s.healthGranted} of ${HealthConnectSource.PERMISSIONS.size} kinds of data. Read only."
                    HealthConnectSource.Status.NEEDS_UPDATE -> "Health Connect needs an update before Ebbflow can read it."
                    HealthConnectSource.Status.UNAVAILABLE -> "Health Connect is not on this phone."
                },
                action = when (s.healthConnect) {
                    HealthConnectSource.Status.AVAILABLE -> (if (s.healthGranted == 0) "Connect" else "Choose what to share") to onConnectHealth
                    HealthConnectSource.Status.NEEDS_UPDATE -> "Update Health Connect" to onInstallHealth
                    HealthConnectSource.Status.UNAVAILABLE -> null
                },
            )
        }
        item {
            SourceCard(
                title = "App usage",
                detail = if (s.usageAllowed) "Which app was open, and when, hour by hour."
                else "Turn on Usage Access for Ebbflow to add your phone time to your rhythm.",
                action = (if (s.usageAllowed) "Usage Access settings" else "Turn on Usage Access") to onOpenUsage,
            )
        }
        item {
            SourceCard(
                title = "EEG headset",
                detail = if (s.eegMinutes > 0) "${s.eegMinutes} minutes recorded from the MW75 Neuro."
                else "Record from an MW75 Neuro headset. Signal quality only; nothing about your mind is guessed.",
                action = "Open recorder" to onOpenEeg,
            )
        }
        item { SectionLabel("Your record") }
        item {
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Body(
                    "${state.observations.size} readings across ${state.available.size} signals." +
                        (state.lastSyncMs?.let { " Last read ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}." } ?: ""),
                    mid = true,
                )
                Spacer(Modifier.padding(4.dp))
                HyleButton(text = "Read sources now", onClick = onSync, enabled = !state.syncing, secondary = true)
                Spacer(Modifier.padding(4.dp))
                HyleButton(text = "Export my record", onClick = onExport, enabled = state.observations.isNotEmpty())
                Spacer(Modifier.padding(2.dp))
                Text(
                    "A zip in the personal data repo layout: every reading, every Baseline file, the changes and the graph.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                )
            }
        }
        item {
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                HyleButton(text = "How Ebbflow handles your data", onClick = onPrivacy, secondary = true)
            }
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}

@Composable
private fun SourceCard(title: String, detail: String, action: Pair<String, () -> Unit>?) {
    val c = LocalHyleColors.current
    HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        Body(detail, mid = true)
        if (action != null) {
            Spacer(Modifier.padding(4.dp))
            HyleButton(text = action.first, onClick = action.second, secondary = true)
        }
    }
}
