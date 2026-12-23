package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.ui.rooms.PrivacyPage
import ai.ebbflow.baseline.app.ui.theme.EbbflowTheme
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** Opened by Health Connect when someone asks why Ebbflow reads. The long form is docs/PRIVACY.md; the two say the same. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { EbbflowTheme { Ground { PrivacyPage { finish() } } } }
    }
}
