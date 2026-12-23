package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ingest.HealthConnectSource
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.rhythm.SourceIds
import ai.ebbflow.rhythm.DeviceKind
import ai.ebbflow.rhythm.SourceRules
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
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
    /** Asks Health Connect for one more thing: reading while closed, or more than a month back. */
    val askHealth: (permission: String) -> Unit,
    val watchPhone: () -> Unit,
    val setRules: (SourceRules) -> Unit,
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
fun SourcesScreen(state: RhythmState, act: SourceActions, backup: @Composable () -> Unit) {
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
        if (s.healthGranted > 0 && SourceIds.HEALTH !in s.off) item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                if (HealthConnectSource.IN_BACKGROUND in s.extrasOffered && HealthConnectSource.IN_BACKGROUND !in s.extrasGranted)
                    Quiet("Read while Ebbflow is closed >", { act.askHealth(HealthConnectSource.IN_BACKGROUND) }, inset = false)
                if (HealthConnectSource.HISTORY in s.extrasOffered && HealthConnectSource.HISTORY !in s.extrasGranted)
                    Quiet("Bring in up to two years of history >", { act.askHealth(HealthConnectSource.HISTORY) }, inset = false)
            }
        }
        if (state.names.devices.isNotEmpty()) item { Devices(state, act.setRules) }
        item {
            val id = SourceIds.PHONE
            val on = id !in s.off && (s.usageAllowed || count(id) > 0)
            SourceCard(
                title = "This phone",
                detail = (if (on) "Ebbflow notes the sound mode, Do Not Disturb and dark theme as they change. Android keeps no log of the first two, so they are known only from when Ebbflow began."
                    else "Ebbflow can note your sound mode, Do Not Disturb and dark theme as they change. Android keeps no log of them, so nothing before you start can be recovered.") + readings(count(id)),
                action = if (on) null else "Start noting them" to act.watchPhone,
                withdraw = if (on) ({ act.withdraw(id, "this phone") }) else null,
            )
        }
        item {
            val id = SourceIds.USAGE
            SourceCard(
                title = "App usage",
                detail = when {
                    id in s.off -> "Withdrawn. Ebbflow does not read app usage until you connect it again."
                    s.usageAllowed -> "Which app was open and when, screen time, unlocks and dark theme."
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
                        "${plural(state.readings, "reading")} across ${plural(state.available.size, "signal")}." +
                            (state.lastSyncMs?.let { " Last read ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}." } ?: ""),
                        mid = true,
                    )
                }
                Spacer(Modifier.padding(4.dp))
                HyleButton(text = "Read sources now", onClick = act.sync, enabled = !state.syncing && !state.sample, secondary = true)
                Spacer(Modifier.padding(4.dp))
                HyleButton(
                    text = "Export my record", onClick = act.export,
                    enabled = !state.sample && state.readings > 0,
                    disabledReason = if (state.sample) "Sample data is never exported" else null,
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
        item { backup() }
        item {
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                HyleButton(text = "How Ebbflow handles your data", onClick = act.privacy, secondary = true)
            }
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}

/** The devices heard from, which one is the main one, and which one leads a workout. */
@Composable
private fun Devices(state: RhythmState, setRules: (SourceRules) -> Unit) {
    val c = LocalHyleColors.current
    val rules = state.rules
    val devices = state.names.devices.sortedWith(compareBy({ rules.order.indexOf(state.names.kindOf(it)) }, { state.names.of(it) }))
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Your devices", style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        Body("A watch is believed before a ring, and a ring before the phone. Each measure can have its own order: tap it on Rhythm.", mid = true)
        devices.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(state.names.of(d) + if (d == rules.main) ", your main one" else "", style = MaterialTheme.typography.bodyLarge, color = c.textHigh, modifier = Modifier.weight(1f))
                if (devices.size > 1) Quiet(if (d == rules.main) "Clear" else "Make main", { setRules(rules.copy(main = if (d == rules.main) null else d)) }, inset = false, spoken = "Make ${state.names.of(d)} the main device")
            }
        }
        state.undecided()?.takeIf { rules.main == null }?.let { (a, b) ->
            Body("${state.names.of(a)} and ${state.names.of(b)} recorded at the same time. Which one should lead?", Modifier.padding(top = 10.dp))
            Row { listOf(a, b).forEach { d -> Quiet(state.names.of(d), { setRules(rules.copy(main = d)) }, Modifier.padding(end = 16.dp), inset = false) } }
        }
        val worn = devices.filter { state.names.kindOf(it) !in setOf(DeviceKind.PHONE, DeviceKind.UNKNOWN, DeviceKind.SCALE) }
        if (worn.size > 1) {
            val now = rules.activities["running"]
            Text("For a run", style = MaterialTheme.typography.labelLarge, color = c.textMid, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Quiet("The one it was started on", { setRules(rules.copy(activities = rules.activities - "running")) }, Modifier.padding(end = 16.dp), on = now == null, inset = false)
                worn.forEach { d -> Quiet(state.names.of(d), { setRules(rules.copy(activities = rules.activities + ("running" to d))) }, Modifier.padding(end = 16.dp), on = now == d, inset = false) }
            }
        }
        if (rules != SourceRules()) Quiet("Put every rule back to the default", { setRules(SourceRules()) }, inset = false)
    }
}

private fun readings(n: Long): String = if (n > 0) " ${plural(n, "reading")} in your record." else ""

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
