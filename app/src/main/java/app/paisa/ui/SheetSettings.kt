package app.paisa.ui

import android.content.Intent
import android.net.Uri
import android.util.Patterns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.data.GoogleAccess
import app.paisa.data.PlanStore
import app.paisa.data.SampleMode
import app.paisa.data.SheetSyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Pending { NONE, CREATE, SHARE }

/** Settings: the user's own Google Sheet (sign in, open, share with household, sign out). */
@Composable
fun GoogleSheetSection(onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    var sheetUrl by remember { mutableStateOf<String?>(null) }
    var email by remember { mutableStateOf<String?>(null) }
    var shared by remember { mutableStateOf(emptyList<String>()) }
    var hasScript by remember { mutableStateOf(false) }
    var shareTo by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(Pending.NONE) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmOut by remember { mutableStateOf(false) }
    val sample = SampleMode.active

    LaunchedEffect(bump, sample) {
        withContext(Dispatchers.IO) {
            val p = PlanStore.get(context)
            sheetUrl = p.setting(PlanStore.SHEET_URL)
            email = p.setting(PlanStore.GOOGLE_EMAIL)
            shared = p.setting(PlanStore.SHARED_WITH).orEmpty().lines().filter { it.isNotBlank() }
            hasScript = !p.setting(PlanStore.SYNC_URL).isNullOrBlank()
        }
    }

    val signIn = rememberGoogleSignIn(
        onGranted = { g ->
            val what = pending
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        when (what) {
                            Pending.CREATE -> { SheetSyncClient.createSheet(context, g.token, g.email); "Your Amanat sheet is ready in Google Drive." }
                            Pending.SHARE -> { SheetSyncClient.share(context, g.token, shareTo); "Shared with ${shareTo.trim()}. Google has emailed them the link." }
                            Pending.NONE -> ""
                        }
                    }
                }
                r.onSuccess { note = it; error = null; if (what == Pending.SHARE) shareTo = "" }
                    .onFailure { if (it !is SheetSyncClient.SyncError) CrashLog.record(context, it); error = it.message; note = null }
                busy = false
                pending = Pending.NONE
                bump++
                onChanged()
            }
        },
        onError = { busy = false; pending = Pending.NONE; error = it },
    )

    Text("Personal Sheet sync (optional)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
    if (sample) {
        Text(
            "Sync and sharing are off while sample data is shown.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val url = sheetUrl
    if (url == null) {
        Text(
            "Off. Your data stays on this phone. To keep a copy of your spends in your own Google Sheet, sign in with Google: " +
                "Amanat makes a sheet called \"Amanat\" in your Drive and updates it when you tap Sync. Spends go only to your sheet, never to us, " +
                "and Amanat can only see files it makes, nothing else in your Drive.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hasScript) {
            Text(
                "The old Apps Script sync link is no longer used. Sign in with Google to keep syncing: it makes a new sheet, and your old sheet stays in your Drive.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Button(
            enabled = !busy,
            onClick = { busy = true; error = null; pending = Pending.CREATE; signIn() },
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(if (busy) "Making your sheet…" else "Sign in with Google") }
    } else {
        Text(
            "On. Copying spends to your own Amanat sheet" + (email?.let { " ($it)" } ?: "") + ".",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }) { Text("Open sheet") }
            TextButton(onClick = { confirmOut = true }) { Text("Sign out") }
        }

        Text("Share with household", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        Text(
            "Gives your partner or a family member view-only access to your sheet, so their dashboard can show you both. " +
                "They can't change your data. You can stop sharing any time from the sheet's Share button.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                shareTo, { shareTo = it },
                label = { Text("Their Google email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = !busy && Patterns.EMAIL_ADDRESS.matcher(shareTo.trim()).matches(),
                onClick = { busy = true; error = null; pending = Pending.SHARE; signIn() },
            ) { Text("Share") }
        }
        if (shared.isNotEmpty()) {
            Text("Shared with: " + shared.joinToString(", "), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp)) }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }

    if (confirmOut) {
        AlertDialog(
            onDismissRequest = { confirmOut = false },
            title = { Text("Sign out of Google?") },
            text = { Text("This phone stops syncing to your Amanat sheet. The sheet stays in your Google Drive, and your data stays on this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmOut = false
                    scope.launch {
                        withContext(Dispatchers.IO) { GoogleAccess.signOut(context) }
                        note = null
                        bump++
                        onChanged()
                    }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmOut = false }) { Text("Cancel") } },
        )
    }
}

/** Settings: turn made-up sample data on or off. */
@Composable
fun SampleSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Text("Sample data", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
    Text(
        "Shows three months of made-up spends, so you can see every screen or show Amanat to someone. " +
            "It uses a separate store: your own data isn't changed, and new SMS keep arriving into it in the background.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        enabled = !busy,
        modifier = Modifier.padding(top = 6.dp),
        onClick = {
            busy = true
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { if (SampleMode.isOn(context)) SampleMode.exit(context) else SampleMode.enter(context) }
                        .onFailure { CrashLog.record(context, it) }
                }
                busy = false
            }
        },
    ) { Text(if (SampleMode.active) "Exit sample data" else "Try sample data") }
}
