package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.rhythm.SourceIds
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleButtonTone
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.text.DateFormat
import java.util.Date

/** What the person can do from the Sources view. Each is started by a tap, never by Ebbflow itself. */
data class SourceActions(
    val connectHealth: () -> Unit,
    val installHealth: () -> Unit,
    val openUsage: () -> Unit,
    val openEeg: () -> Unit,
    val allowFeed: (pkg: String) -> Unit,
    val withdraw: (id: String, title: String) -> Unit,
    val reconnect: (id: String) -> Unit,
    val sync: () -> Unit,
    val export: () -> Unit,
    val sample: () -> Unit,
    val privacy: () -> Unit,
)

/**
 * Where the record comes from, and the only way it leaves: an export you start and save where you
 * choose. Ebbflow has no internet permission, so there is nowhere else for it to go.
 */
@Composable
fun SourcesScreen(state: RhythmState, act: SourceActions) {
    val c = LocalHyleColors.current
    val s = state.sources
    fun count(id: String) = s.counts[id] ?: 0L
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
            val id = SourceIds.HEALTH
            SourceCard(
                title = "Health Connect",
                detail = when {
                    id in s.off -> "Withdrawn. Ebbflow does not read Health Connect until you connect it again."
                    s.healthConnect == HealthConnectSource.Status.NEEDS_UPDATE -> "Health Connect needs an update before Ebbflow can read it."
                    s.healthConnect == HealthConnectSource.Status.UNAVAILABLE -> "Health Connect is not on this phone."
                    s.healthGranted == 0 -> "Steps, heart, sleep and exercise from your watch and apps. Read only."
                    else -> "Reading ${s.healthGranted} of ${HealthConnectSource.PERMISSIONS.size} kinds of data. Read only."
                } + readings(count(id)),
                action = when {
                    id in s.off -> "Connect again" to { act.reconnect(id) }
                    s.healthConnect == HealthConnectSource.Status.AVAILABLE ->
                        (if (s.healthGranted == 0) "Connect" else "Choose what to share") to act.connectHealth
                    s.healthConnect == HealthConnectSource.Status.NEEDS_UPDATE -> "Update Health Connect" to act.installHealth
                    else -> null
                },
                withdraw = if (count(id) > 0) ({ act.withdraw(id, "Health Connect") }) else null,
            )
        }
        item {
            val id = SourceIds.USAGE
            SourceCard(
                title = "App usage",
                detail = when {
                    id in s.off -> "Withdrawn. Ebbflow does not read app usage until you connect it again."
                    s.usageAllowed -> "Which app was open, and when, hour by hour."
                    else -> "Turn on Usage Access for Ebbflow to add your phone time to your rhythm."
                } + readings(count(id)),
                action = if (id in s.off) "Connect again" to { act.reconnect(id) }
                else (if (s.usageAllowed) "Usage Access settings" else "Turn on Usage Access") to act.openUsage,
                withdraw = if (count(id) > 0) ({ act.withdraw(id, "app usage") }) else null,
            )
        }
        item {
            val id = SourceIds.EEG
            SourceCard(
                title = "EEG headset",
                detail = when {
                    id in s.off -> "Withdrawn. The recorder still works, but new minutes are not added to your rhythm."
                    s.eegMinutes > 0 -> "${s.eegMinutes} minutes recorded from the MW75 Neuro."
                    else -> "Record from an MW75 Neuro headset. Signal quality only; nothing about your mind is guessed."
                },
                action = if (id in s.off) "Connect again" to { act.reconnect(id) } else "Open recorder" to act.openEeg,
                withdraw = if (count(id) > 0) ({ act.withdraw(id, "the EEG headset") }) else null,
            )
        }

        item { SectionLabel("Your other apps") }
        item {
            Text(
                "Liftoff, Runout and Bocal can share hourly totals of how you use them. Nothing else: no app names, songs, searches or recordings. Each one is read only after you allow it.",
                style = MaterialTheme.typography.bodySmall, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
            )
        }
        items(s.feeds, key = { it.producer.name }) { feed ->
            val pkg = feed.installedPackage
            val id = pkg?.let { SourceIds.feed(it) }
            SourceCard(
                title = feed.producer.name,
                detail = when {
                    pkg == null || id == null -> "Not on this phone."
                    id in s.off -> "Withdrawn. Ebbflow does not read ${feed.producer.name} until you connect it again."
                    feed.granted -> feed.producer.what
                    else -> "${feed.producer.what} Ebbflow reads it only after you allow it."
                } + (id?.let { readings(count(it)) } ?: ""),
                action = when {
                    pkg == null || id == null -> null
                    id in s.off -> "Connect again" to { act.reconnect(id) }
                    !feed.granted -> "Allow Ebbflow to read ${feed.producer.name}" to { act.allowFeed(pkg) }
                    else -> null
                },
                withdraw = if (id != null && count(id) > 0) ({ act.withdraw(id, feed.producer.name) }) else null,
            )
        }

        item { SectionLabel("Your record") }
        item {
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                if (state.sample) {
                    Body("You are looking at sample data. Your own record is kept apart: it is not shown, changed or exported while samples are on.", mid = true)
                } else {
                    Body(
                        "${"%,d".format(state.observations.size)} readings across ${state.available.size} signals." +
                            (state.lastSyncMs?.let { " Last read ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}." } ?: ""),
                        mid = true,
                    )
                }
                Spacer(Modifier.padding(4.dp))
                HyleButton(text = "Read sources now", onClick = act.sync, enabled = !state.syncing && !state.sample, secondary = true)
                Spacer(Modifier.padding(4.dp))
                HyleButton(
                    text = "Export my record", onClick = act.export,
                    enabled = !state.sample && state.observations.isNotEmpty(),
                    disabledReason = if (state.sample) "Sample data is never exported" else "Nothing recorded yet",
                )
                Spacer(Modifier.padding(2.dp))
                Text(
                    "A zip in the personal data repo layout: every reading, every Baseline file, the changes and the graph.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                )
                if (!state.sample) {
                    Spacer(Modifier.padding(4.dp))
                    HyleButton(text = "Explore with sample data", onClick = act.sample, secondary = true)
                }
            }
        }
        item {
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                HyleButton(text = "How Ebbflow handles your data", onClick = act.privacy, secondary = true)
            }
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}

private fun readings(n: Long): String = if (n > 0) " ${"%,d".format(n)} readings in your record." else ""

@Composable
private fun SourceCard(title: String, detail: String, action: Pair<String, () -> Unit>?, withdraw: (() -> Unit)? = null) {
    val c = LocalHyleColors.current
    HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        Body(detail, mid = true)
        if (action != null) {
            Spacer(Modifier.padding(4.dp))
            HyleButton(text = action.first, onClick = action.second, secondary = true)
        }
        if (withdraw != null) {
            Spacer(Modifier.padding(2.dp))
            HyleButton(text = "Withdraw its readings", onClick = withdraw, tone = HyleButtonTone.DANGER_OUTLINE)
        }
    }
}
