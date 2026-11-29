package app.paisa.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paisa.CrashLog
import app.paisa.sms.CatchUpWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.paisa.sms.InboxScanner
import app.paisa.sms.RawSms
import app.paisa.sms.SmsStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ledger tab for now: the bank and card SMS Paisa has kept. Parsing them into transactions comes once
 * the per-bank templates are built from these messages.
 */
@Composable
fun CollectedSmsScreen() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(InboxScanner.hasPermission(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var askedOnce by remember { mutableStateOf(false) }
    var lastScan by remember { mutableStateOf<String?>(null) }

    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Inbox scans run off the main thread; any failure is shown on screen instead of crashing.
    fun scanInbox() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    CatchUpWorker.schedule(context)
                    InboxScanner.scan(context, full = true)
                }
            }
            result.onSuccess { lastScan = "Found $it new in your inbox"; error = null }
                .onFailure { CrashLog.record(context, it); error = "Scan failed: ${it.javaClass.simpleName}: ${it.message}" }
            refresh++
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedOnce = true
        granted = InboxScanner.hasPermission(context)
        if (granted) scanInbox()
    }

    LifecycleResumeEffect(Unit) {
        granted = InboxScanner.hasPermission(context)
        refresh++
        onPauseOrDispose { }
    }

    if (!granted) {
        Disclosure(
            askedOnce = askedOnce,
            onAllow = {
                runCatching { launcher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)) }
                    .onFailure { CrashLog.record(context, it); askedOnce = true; error = "${it.javaClass.simpleName}: ${it.message}" }
            },
            error = error,
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
        return
    }

    var rows by remember { mutableStateOf<List<RawSms>>(emptyList()) }
    LaunchedEffect(refresh) {
        rows = withContext(Dispatchers.IO) {
            runCatching { SmsStore.get(context).all() }
                .onFailure { CrashLog.record(context, it); error = "Could not read saved SMS: ${it.message}" }
                .getOrDefault(emptyList())
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Collected bank SMS", style = MaterialTheme.typography.headlineSmall)
        Text(
            "${rows.size} kept. New ones are saved as they arrive, so you can delete them from Messages.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        lastScan?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scanInbox() }) { Text("Scan inbox") }
            Button(enabled = rows.isNotEmpty(), onClick = { share(context, rows) }) { Text("Export") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { it.rawId }) { SmsCard(it) }
        }
    }
}

@Composable
private fun Disclosure(askedOnce: Boolean, onAllow: () -> Unit, onOpenSettings: () -> Unit, error: String?) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Let Paisa read bank SMS", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Paisa keeps only SMS from banks and card issuers that mention an amount, such as debits, " +
                "credits and card spends. OTPs, offers and personal messages are ignored and never saved. " +
                "Kept messages stay on this phone.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        Button(onClick = onAllow, modifier = Modifier.padding(top = 24.dp)) { Text("Allow SMS access") }
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        if (askedOnce) {
            Text(
                "If Android blocked the request: open App info, tap the three-dot menu, choose " +
                    "\"Allow restricted settings\", then come back and tap Allow again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.padding(top = 8.dp)) { Text("Open App info") }
        }
    }
}

@Composable
private fun SmsCard(sms: RawSms) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${sms.sender} · ${format(sms.receivedAt)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(sms.body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

private fun format(millis: Long): String =
    SimpleDateFormat("d MMM yyyy, h:mm a", Locale("en", "IN")).format(Date(millis))

/** Shares the kept SMS as plain text, oldest first, through the Android share sheet. */
private fun share(context: android.content.Context, rows: List<RawSms>) {
    val text = rows.sortedBy { it.receivedAt }.joinToString("\n\n") { "${it.sender} | ${format(it.receivedAt)}\n${it.body}" }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Paisa collected SMS")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Export collected SMS"))
}
