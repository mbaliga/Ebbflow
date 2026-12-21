package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.rhythm.Direction
import ai.ebbflow.rhythm.Signals
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors

/** When things changed: each change is a recorded stretch of days, newest first. Never a reason. */
@Composable
fun ChangesScreen(state: RhythmState) {
    val c = LocalHyleColors.current
    val changes = state.snapshot?.changes.orEmpty().sortedByDescending { it.from }
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            HyleTitle("Changes")
            Text(
                "Stretches of days when a signal left the range it held for the four weeks before. These are what was recorded, not why.",
                style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            )
        }
        if (changes.isEmpty()) {
            item {
                HyleCard(Modifier.padding(16.dp)) {
                    Body("No change yet. A change needs about five weeks of a signal: four to learn its range and one to leave it.", mid = true)
                }
            }
        }
        items(changes, key = { it.key + it.from }) { change ->
            val kind = Signals.kindOf(change.key, change.unit)
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(22.dp)) {
                        // An arrow's direction carries up or down, so no colour is needed to read it.
                        val up = change.direction == Direction.UP
                        val tip = if (up) 3f else size.height - 3f
                        val base = if (up) size.height - 3f else 3f
                        val p = Path().apply {
                            moveTo(size.width / 2, tip)
                            lineTo(size.width - 3f, base)
                            lineTo(3f, base)
                            close()
                        }
                        drawPath(p, c.violet)
                        categoryMark(kind.category, Offset(size.width / 2, size.height / 2), 3f, c.ink)
                    }
                    Spacer(Modifier.padding(6.dp))
                    Column {
                        Text(state.labelOf(change.key), style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                        Text("${change.from} to ${change.until}", style = MaterialTheme.typography.bodySmall, color = c.textMid)
                    }
                }
                Spacer(Modifier.padding(4.dp))
                Body(
                    "${if (change.direction == Direction.UP) "Rose" else "Fell"} from about " +
                        "${formatValue(change.before, change.unit)} to about ${formatValue(change.after, change.unit)}, " +
                        "over ${change.n} recorded days.",
                )
            }
        }
        item { Spacer(Modifier.padding(bottom = 80.dp)) }
    }
}
