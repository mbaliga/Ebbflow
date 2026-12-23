package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.Backup
import ai.ebbflow.rhythm.RepoImport
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.asystemofcells.hyle.cells.HyleButton
import com.asystemofcells.hyle.cells.HyleField
import com.asystemofcells.hyle.theme.LocalHyleColors
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

/** What the person is being asked while restoring. */
sealed interface Restoring {
    data class Passphrase(val file: Uri, val wrong: Boolean = false) : Restoring
    data class Confirm(val file: Uri, val passphrase: CharArray?, val holds: RepoImport.Summary) : Restoring
    data object Working : Restoring
}

data class BackupActions(
    val start: (Uri, CharArray) -> Unit, val now: () -> Unit, val stop: () -> Unit,
    val check: (Uri, CharArray?) -> Unit, val restore: (Uri, CharArray?) -> Unit, val cancel: () -> Unit,
)

@Composable
fun BackupPanel(status: Backup.Status, busy: Boolean, sample: Boolean, act: BackupActions) {
    val c = LocalHyleColors.current
    var choosing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf<CharArray?>(null) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> val p = ready; ready = null; if (uri != null && p != null) act.start(uri, p) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) act.check(uri, null) }

    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Backup and restore", style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        if (!status.on) {
            Body("A locked copy of your record each day, in a folder you pick. Ebbflow keeps the last ${Backup.KEEP}.", mid = true)
            if (!sample) Quiet("Set up a backup >", { choosing = true }, inset = false)
        } else {
            Body(when {
                busy -> "Writing a backup…"
                status.problem != null -> status.problem
                status.lastMs != null -> "Last written ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(status.lastMs))}, into ${status.folder}."
                else -> "The first backup is on its way."
            }, mid = true)
            if (!sample) Row { Quiet("Back up now", act.now, Modifier.padding(end = 16.dp), inset = false); Quiet("Stop backing up", act.stop, inset = false) }
        }
        if (!sample) Quiet("Restore from an export or a backup >", { file.launch(arrayOf("*/*")) }, inset = false)
    }

    if (choosing) Ask({ choosing = false }) {
        var one by remember { mutableStateOf("") }; var two by remember { mutableStateOf("") }
        Text("Choose a passphrase", style = MaterialTheme.typography.titleMedium, color = c.textHigh)
        Body("It locks every backup. Ebbflow cannot recover it: without it, nobody can open them, you included. Four or five unrelated words work well.", mid = true)
        Secret(one, { one = it }, "Passphrase", if (one.isNotEmpty() && one.length < Backup.MIN_PASSPHRASE) "At least ${Backup.MIN_PASSPHRASE} characters" else null)
        Secret(two, { two = it }, "The same again", if (two.isNotEmpty() && two != one) "Not the same yet" else null)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HyleButton("Pick a folder", { ready = one.toCharArray(); choosing = false; folder.launch(null) }, enabled = one.length >= Backup.MIN_PASSPHRASE && one == two)
            HyleButton("Cancel", { choosing = false }, secondary = true)
        }
    }
}

@Composable
fun RestoreDialog(at: Restoring, act: BackupActions) {
    val c = LocalHyleColors.current
    fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() } ?: "?"
    Ask(if (at is Restoring.Working) ({}) else act.cancel) {
        when (at) {
            is Restoring.Passphrase -> {
                var pass by remember { mutableStateOf("") }
                Text("This backup is locked", style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                Secret(pass, { pass = it }, "Its passphrase", if (at.wrong && pass.isEmpty()) "That one did not open it" else null)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HyleButton("Open", { act.check(at.file, pass.toCharArray()) }, enabled = pass.isNotEmpty())
                    HyleButton("Cancel", act.cancel, secondary = true)
                }
            }
            is Restoring.Confirm -> {
                Text("Restore this record?", style = MaterialTheme.typography.titleMedium, color = c.textHigh)
                Body("${plural(at.holds.readings, "reading")} from ${day(at.holds.firstMs)} to ${day(at.holds.lastMs)}, and ${plural(at.holds.baselines, "Baseline file")}.")
                Body("They are added to what is on this phone. Nothing here is removed, and a reading that is already here is not added twice.", mid = true)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HyleButton("Restore", { act.restore(at.file, at.passphrase) })
                    HyleButton("Cancel", act.cancel, secondary = true)
                }
            }
            Restoring.Working -> Body("Reading the file and checking every part of it…")
        }
    }
}

@Composable
private fun Secret(value: String, set: (String) -> Unit, label: String, error: String?) =
    HyleField(value, set, label = label, error = error, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))

@Composable
private fun Ask(onDismiss: () -> Unit, content: @Composable () -> Unit) = Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.background(LocalHyleColors.current.raised, RoundedCornerShape(12.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content(); Spacer(Modifier.height(2.dp)) }
}
