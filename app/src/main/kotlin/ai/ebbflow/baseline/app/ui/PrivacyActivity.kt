package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ui.theme.EbbflowTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asystemofcells.hyle.cells.HyleTitle
import com.asystemofcells.hyle.theme.LocalHyleColors

/**
 * How Ebbflow handles your data. Health Connect opens this page when someone asks why Ebbflow wants
 * access; the same text is in docs/PRIVACY.md for the Play listing, and the two must stay the same.
 */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EbbflowTheme {
                val c = LocalHyleColors.current
                Column(Modifier.fillMaxSize().background(c.ink).verticalScroll(rememberScrollState())) {
                    HyleTitle("Your data in Ebbflow")
                    PRIVACY.forEach { (heading, body) ->
                        Text(heading, style = MaterialTheme.typography.titleMedium, color = c.textHigh,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textMid,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
                    }
                    Text("", Modifier.padding(bottom = 40.dp))
                }
            }
        }
    }

    companion object {
        val PRIVACY: List<Pair<String, String>> = listOf(
            "What Ebbflow is" to
                "Ebbflow keeps a record of your own signals over time (steps, heart rate, heart rate variability, sleep, exercise, phone use and, if you have one, an EEG headset) so you can see your rhythm, your normal, and when it changes.",
            "What it reads" to
                "From Health Connect, only what you allow: steps, distance, active calories, exercise sessions, heart rate, resting heart rate, heart rate variability and sleep sessions, each with the device and the app it came from. If you allow it separately, Ebbflow also reads these while it is closed, or up to two years back. From Usage Access, if you turn it on: which app was in the foreground and for how long, when the screen was on, unlocks, and when dark theme was on. From the phone itself: its sound mode and whether Do Not Disturb is on, noted as they change. From an MW75 Neuro headset, if you connect one: signal quality per minute. From Liftoff, Runout and Bocal, if they are on this phone and you allow each one: hourly totals of how you used them (apps opened, minutes listened, minutes practised), never names, songs, searches or recordings. Ebbflow never writes to Health Connect or to those apps.",
            "Where it goes" to
                "Nowhere. Ebbflow has no internet permission, so it cannot send anything anywhere. Your record is stored only on this phone and is excluded from cloud backup and device transfer.",
            "What it works out" to
                "Your normal for each signal you choose (the Baseline file), the stretches of days when a signal changed, and which signals tend to move together. All of it is worked out on this phone. A link between two signals means they moved together, never that one caused the other. Ebbflow does not diagnose anything and is not a medical device.",
            "Taking it with you" to
                "Export my record writes everything as a zip to a place you choose. If you set up a backup, a copy locked with your passphrase is written each day into the folder you picked. Those are the only two ways your data leaves Ebbflow, and only you can start them. If the folder you pick is synced by another app, the locked file goes where that app sends it.",
            "Sample data" to
                "Explore with sample data shows a made-up record. It is kept in a separate file, marked as sample on every screen, never exported, and deleted when you leave it. Your own record is not changed while it is shown.",
            "Stopping" to
                "On the Sources screen, Withdraw its readings removes everything one source recorded from your rhythm, normal, changes and graph, and stops Ebbflow reading it. You can also remove Ebbflow's access in Health Connect, in Usage Access settings or in each app's permissions at any time. Uninstalling Ebbflow deletes its record from this phone.",
            "Contact" to
                "Use the developer contact on Ebbflow's Play Store page.",
        )
    }
}
