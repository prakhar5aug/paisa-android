package app.paisa.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.data.PlanStore
import app.paisa.data.SampleMode
import app.paisa.data.SheetSyncClient
import app.paisa.sms.CatchUpWorker
import app.paisa.sms.InboxScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Step { WELCOME, SMS, NAME, GOOGLE, DONE }

/**
 * First run: allow SMS, type your name, sign in with Google so the app makes your sheet. Each step can be
 * skipped, and "Try sample data" shows the app with made-up numbers first.
 */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.WELCOME) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sheetMade by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf(0) }

    fun finish() {
        scope.launch {
            withContext(Dispatchers.IO) { PlanStore.real(context).setSetting(PlanStore.SETUP_DONE, "1") }
            onDone()
        }
    }

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (InboxScanner.hasPermission(context)) {
            busy = true
            scope.launch {
                found = withContext(Dispatchers.IO) {
                    runCatching { CatchUpWorker.schedule(context); InboxScanner.scan(context, full = true) }
                        .onFailure { CrashLog.record(context, it) }.getOrDefault(0)
                }
                busy = false
                step = Step.NAME
            }
        } else {
            error = "SMS access wasn't allowed. You can allow it later from the Ledger tab."
        }
    }

    val signIn = rememberGoogleSignIn(
        onGranted = { g ->
            busy = true
            error = null
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { SheetSyncClient.createSheet(context, g.token, g.email) } }
                busy = false
                r.onSuccess { sheetMade = true; step = Step.DONE }
                    .onFailure { if (it !is SheetSyncClient.SyncError) CrashLog.record(context, it); error = it.message ?: "Couldn't make the sheet." }
            }
        },
        onError = { busy = false; error = it },
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (step != Step.WELCOME && step != Step.DONE) {
            Text("Step ${step.ordinal} of 3", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        when (step) {
            Step.WELCOME -> {
                Text("Welcome to Paisa", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Paisa reads your bank and card SMS on this phone and turns them into a list of spends, with categories. " +
                        "If you like, it keeps a copy in a Google Sheet of your own.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "Nothing goes to any server of ours: your data stays on this phone and in your own Google Drive.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { step = Step.SMS }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Set up (about 2 minutes)") }
                OutlinedButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            withContext(Dispatchers.IO) { runCatching { SampleMode.enter(context) }.onFailure { CrashLog.record(context, it) } }
                            busy = false
                            onDone()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Try sample data first") }
                Text(
                    "Sample data is made up. It shows what Paisa looks like after a few months, and is wiped when you exit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Step.SMS -> {
                Text("Allow Paisa to read bank SMS", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Paisa needs SMS access to find messages from your bank and card company about money spent or received. " +
                        "It keeps only those, on this phone, encrypted. OTPs, offers and personal messages are skipped and never stored or sent anywhere.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "If you sign in with Google in step 3, the spends it finds (date, amount, account, merchant, category) are copied to your own sheet. " +
                        "The SMS text itself never leaves the phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { error = null; smsLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(if (busy) "Reading your SMS…" else "Allow SMS access") }
                TextButton(onClick = { error = null; step = Step.NAME }) { Text("Skip for now") }
            }
            Step.NAME -> {
                if (found > 0) Text("Found $found bank and card SMS.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text("What should we call you?", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Your first name is put on each row in your sheet, so a household can tell whose spends are whose.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(name, { name = it }, label = { Text("First name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        val n = name.trim()
                        scope.launch {
                            withContext(Dispatchers.IO) { if (n.isNotEmpty()) PlanStore.real(context).setSetting(PlanStore.OWNER, n) }
                            step = Step.GOOGLE
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Next") }
            }
            Step.GOOGLE -> {
                Text("Keep a copy in Google Sheets", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Sign in with Google and Paisa makes a sheet called \"Paisa\" in your Google Drive, then keeps it up to date. " +
                        "You can open it on a laptop, change categories there, and share it with your partner.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "Paisa can only see the files it makes. It can't see anything else in your Drive.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { error = null; busy = true; signIn() }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(if (busy) "Making your sheet…" else "Sign in with Google")
                }
                if (busy) CircularProgressIndicator()
                TextButton(onClick = { error = null; step = Step.DONE }) { Text("Skip, keep everything on this phone") }
            }
            Step.DONE -> {
                Text("You're set", style = MaterialTheme.typography.headlineMedium)
                Text(
                    (if (sheetMade) "Your Paisa sheet is in your Google Drive. Tap Sync on the Ledger any time to update it. " else "") +
                        "New bank and card SMS show up in the Ledger as they arrive. Rows with \"Needs category\" are waiting for you to pick one.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "Everything here can be changed later in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { finish() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Open my ledger") }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}
