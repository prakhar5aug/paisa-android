package app.paisa.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.data.Backup
import app.paisa.data.PaisaDb
import app.paisa.data.SampleMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Settings: save everything to one password-locked file, or bring it back (new phone, or from the old Paisa app). */
@Composable
fun BackupSection(onImported: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var askExport by remember { mutableStateOf(false) }
    var importFrom by remember { mutableStateOf<Uri?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun done(r: Result<String>) {
        r.onSuccess { note = it; error = null }
            .onFailure { if (it !is Backup.BackupError) CrashLog.record(context, it); error = it.message ?: "Something went wrong."; note = null }
        password = ""
        busy = false
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) { password = ""; return@rememberLauncherForActivityResult }
        busy = true
        val pw = password.toCharArray()
        scope.launch {
            done(withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = Backup.export(PaisaDb.real(context).db, pw)
                    context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                    "Backup saved. Keep the password safe: the file can't be opened without it."
                }
            })
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importFrom = uri }

    Text("Back up and move", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
    Text(
        "Saves your kept SMS, categories, rules, budgets, wealth entries and settings to one file, locked with a password you choose. " +
            "Use it to move to a new phone, or from the old Paisa app. The file stays wherever you save it.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (SampleMode.active) {
        Text("Off while sample data is shown.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        OutlinedButton(enabled = !busy, onClick = { password = ""; askExport = true }) { Text("Export") }
        OutlinedButton(enabled = !busy, onClick = { open.launch(arrayOf("*/*")) }) { Text("Import") }
    }
    if (busy) Text("Working…", style = MaterialTheme.typography.bodySmall)
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

    if (askExport) {
        var again by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askExport = false; password = "" },
            title = { Text("Choose a password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("You'll need it to import the file. It can't be recovered if you forget it.")
                    PasswordField(password, "Password") { password = it }
                    PasswordField(again, "Type it again") { again = it }
                }
            },
            confirmButton = {
                TextButton(enabled = password.length >= 6 && password == again, onClick = {
                    askExport = false
                    save.launch("amanat-backup-${LocalDate.now()}.amanat")
                }) { Text("Save file") }
            },
            dismissButton = { TextButton(onClick = { askExport = false; password = "" }) { Text("Cancel") } },
        )
    }

    importFrom?.let { uri ->
        AlertDialog(
            onDismissRequest = { importFrom = null; password = "" },
            title = { Text("Import backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Everything on this phone in Amanat is replaced by the backup. Your SMS in Messages are not touched.")
                    PasswordField(password, "Backup password") { password = it }
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotEmpty(), onClick = {
                    importFrom = null
                    busy = true
                    val pw = password.toCharArray()
                    scope.launch {
                        done(withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                                val sms = Backup.import(PaisaDb.real(context).db, bytes, pw)
                                "Imported: $sms kept SMS with your categories, rules, budgets and settings."
                            }
                        })
                        onImported()
                    }
                }) { Text("Replace and import") }
            },
            dismissButton = { TextButton(onClick = { importFrom = null; password = "" }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}
