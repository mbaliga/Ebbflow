package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.rhythm.Band
import ai.ebbflow.rhythm.NormalStatus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleCard
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.time.LocalDate
import java.time.LocalTime

/** Today against your normal, signal by signal: where you are, your usual range, and when in the day. */
@Composable
fun RhythmScreen(state: RhythmState, onOpenSources: () -> Unit, onSample: () -> Unit, onDay: () -> Unit, onSignal: (String) -> Unit) {
    val c = LocalHyleColors.current
    val snap = state.snapshot
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            HyleTitle("Your rhythm")
            Text(
                "Find your rhythm. Today, against your own normal.",
                style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            )
            if (state.resolved.isNotEmpty()) Quiet("See the day across time >", onDay, Modifier.padding(horizontal = 12.dp))
        }
        if (snap == null || snap.baseline.signals.isEmpty()) {
            item {
                HyleCard(Modifier.padding(16.dp)) {
                    Body(
                        if (state.syncing) "Reading your sources…"
                        else "Nothing is recorded yet. Connect Health Connect or Usage Access, and your rhythm starts to fill in from the last month.",
                    )
                    Spacer(Modifier.padding(6.dp))
                    HyleButton(text = "Connect a source", onClick = onOpenSources)
                    if (!state.sample) {
                        Spacer(Modifier.padding(4.dp))
                        HyleButton(text = "Explore with sample data", onClick = onSample, secondary = true)
                        Spacer(Modifier.padding(2.dp))
                        Body("A made-up record, kept apart from yours, so you can see what Ebbflow shows after a few months.", mid = true)
                    }
                }
            }
            return@LazyColumn
        }
        val today = LocalDate.now()
        val ordered = snap.baseline.signals.sortedWith(compareBy({ it.category.ordinal }, { it.key }))
        items(ordered, key = { it.key }) { normal ->
            val value = snap.today[normal.key]
            val trail = state.days.comparable(normal.key).tailMap(today.minusDays(27))
            val here = state.perspectives[normal.key]
            HyleCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), onClick = { onSignal(normal.key) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(state.labelOf(normal.key), style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                    Text(
                        value?.let { formatValue(it, normal.unit) } ?: "no reading today",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (value == null) c.textMid else c.textHigh,
                    )
                }
                Text(
                    buildString {
                        append(if (normal.comesAndGoes) howOften(normal) else usualRange(normal.low, normal.high, normal.center, normal.unit, normal.n))
                        if (value != null && !normal.comesAndGoes) append(when (normal.band(value)) {
                            Band.BELOW -> ", today below"
                            Band.ABOVE -> ", today above"
                            Band.WITHIN -> ", today within"
                        })
                        if (normal.status == NormalStatus.TOO_FEW_DAYS && normal.n >= 3 && normal.low != normal.high) append(" (from ${plural(normal.n, "day")} so far)")
                    },
                    style = MaterialTheme.typography.bodySmall, color = c.textMid,
                )
                // The same weekday says more than an average day: a Monday is read against Mondays.
                here?.reading()?.let { Text(it + (here.upToHour?.let { h -> " by $h:00" } ?: ""), style = MaterialTheme.typography.bodyMedium, color = c.textHigh) }
                Spacer(Modifier.padding(2.dp))
                val like = here?.sameWeekday
                if (like != null && like.days.size >= 3) {
                    // Early on, every such day stood at nothing too: the line above says so, and a chart of zeros says less.
                    if (here.value != 0.0 || like.days.any { it.second != 0.0 }) SpreadBar(like, here.value, "Today among your last ${like.days.size} ${like.label}")
                    Text("Your last ${like.days.size} ${like.label}" + (here.upToHour?.let { h -> ", each up to $h:00" } ?: ""), style = MaterialTheme.typography.labelSmall, color = c.textMid)
                } else BandBar(normal, value)
                state.resolved[normal.key]?.get(today)?.let { Text(it.explain(state.names::inline) { v -> formatValue(v, normal.unit) }.first(), style = MaterialTheme.typography.labelSmall, color = c.textMid) }
                DayTrail(trail, normal)
                if (normal.hourly.isNotEmpty()) {
                    Spacer(Modifier.padding(2.dp))
                    HourStrip(normal.hourly, LocalTime.now().hour)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("0", "6", "12", "18", "24").forEach {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = c.textMid)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.width(1.dp).padding(bottom = 80.dp)) }
    }
}
