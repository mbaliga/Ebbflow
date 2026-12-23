package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.rhythm.NormalStatus
import ai.ebbflow.rhythm.Signals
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
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.component.HyleToggleRow
import com.asystemofcells.hyle.theme.LocalHyleColors

/**
 * Your normal: choose which signals Baseline describes, see what it says about each, and keep or share
 * the Baseline file itself. Every past file is listed, because normal changes and that is the point.
 */
@Composable
fun NormalScreen(state: RhythmState, onSelect: (String, Boolean) -> Unit, onSaveBaseline: () -> Unit) {
    val c = LocalHyleColors.current
    val current = state.baselineHistory.firstOrNull()
    val grouped = state.available.groupBy { Signals.kindOf(it).category }.toSortedMap()
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            HyleTitle("Your normal")
            Text(
                "Baseline is the file that says what normal is for you, for the signals you choose. It is worked out on this phone from the last four weeks, and a new one is written each week.",
                style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            )
        }
        if (state.available.isEmpty()) {
            item { HyleCard(Modifier.padding(16.dp)) { Body("Signals appear here once a source has recorded something.", mid = true) } }
        }
        grouped.forEach { (cat, keys) ->
            item(key = "h-$cat") { SectionLabel(cat.title()) }
            items(keys.sorted(), key = { it }) { key ->
                val normal = current?.signal(key)
                HyleToggleRow(
                    label = state.labelOf(key),
                    checked = key in state.selected,
                    onCheckedChange = { onSelect(key, it) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                )
                if (normal != null && key in state.selected) {
                    Text(
                        if (normal.comesAndGoes) howOften(normal)
                        else if (normal.n < 3 || normal.low == normal.high) usualRange(normal.low, normal.high, normal.center, normal.unit, normal.n) + " (still learning)"
                        else "Median ${formatValue(normal.center, normal.unit)}, usually ${formatValue(normal.low, normal.unit)} to " +
                            "${formatValue(normal.high, normal.unit)}, from ${plural(normal.n, "day")}" +
                            (if (normal.status == NormalStatus.TOO_FEW_DAYS) " (still learning)" else "") +
                            (normal.sourceSince?.let { since -> ". Told in ${state.names.inline(normal.source!!)}'s count since $since" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = c.textMid,
                        modifier = Modifier.padding(start = 32.dp, end = 20.dp, bottom = 6.dp),
                    )
                }
            }
        }
        item { SectionLabel("Baseline files") }
        if (current == null) {
            item {
                Text(
                    "No Baseline file yet. The first one is written once a signal you chose has readings.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
        }
        if (current != null) {
            item {
                HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Body("Current: ${current.window.from} to ${current.window.until}, ${plural(current.signals.size, "signal")}")
                    Spacer(Modifier.padding(4.dp))
                    HyleButton(text = "Save this Baseline file", onClick = onSaveBaseline, secondary = true)
                }
            }
        }
        items(state.baselineHistory.drop(1), key = { it.id }) { file ->
            Text(
                "${file.window.from} to ${file.window.until}, ${plural(file.signals.size, "signal")}",
                style = MaterialTheme.typography.bodySmall, color = c.textMid,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}
