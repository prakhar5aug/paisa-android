package app.paisa.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.budget.Banks
import app.paisa.data.AccountMode
import app.paisa.data.PaisaDb
import app.paisa.data.accountModes
import app.paisa.data.deletedRows
import app.paisa.data.restoreDeleted
import app.paisa.data.setAccountMode
import app.paisa.data.PlanStore
import app.paisa.data.SheetSyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Settings tab: Google Sheet sync setup, categories from the sheet, "always" rules, and storage. */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    val snap = rememberSnapshot(bump)
    var url by remember { mutableStateOf("") }
    var savedUrl by remember { mutableStateOf("") }
    var lastSync by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var syncFrom by remember { mutableStateOf<LocalDate?>(null) }
    var pickFrom by remember { mutableStateOf(false) }
    var confirmRestart by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var cutoff by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var savedOwner by remember { mutableStateOf("") }
    var modes by remember { mutableStateOf<Map<String, AccountMode>>(emptyMap()) }
    var deletedCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) {
            val p = PlanStore.get(context)
            modes = p.accountModes()
            deletedCount = p.deletedRows().size
            cutoff = typedRupees(p.smallUpiPaise())
            savedOwner = p.owner()
            savedUrl = p.setting(PlanStore.SYNC_URL).orEmpty()
            lastSync = p.setting(PlanStore.LAST_SYNC)
            syncFrom = p.syncFrom()
        }
        if (url.isEmpty()) url = savedUrl
        if (owner.isEmpty()) owner = savedOwner
    }

    fun io(block: (PlanStore) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { block(PlanStore.get(context)) }
            bump++
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))

            GoogleSheetSection(onChanged = { bump++ })
            SampleSection()

            var showOld by remember(savedUrl) { mutableStateOf(savedUrl.isNotEmpty()) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp)) {
                Text("Older setup: Apps Script link", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { showOld = !showOld }) { Text(if (showOld) "Hide" else "Show") }
            }
            if (showOld) {
                Text(
                    "For a sheet you set up yourself: the phone sends rows through a small Apps Script you add to that sheet. " +
                        "Signing in with Google above is simpler and needs no script. Change a category in the sheet and the next sync brings it back here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "One-time setup:\n" +
                        "1. Tap Copy setup script below.\n" +
                        "2. Open the sheet on a computer, choose Extensions, then Apps Script. Delete what is there, paste, and save.\n" +
                        "3. Choose Deploy, then New deployment, type Web app. Execute as: Me. Who has access: Anyone. Deploy and allow access.\n" +
                        "4. Copy the web app link (ends in /exec), paste it below and tap Save.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val key = withContext(Dispatchers.IO) { PlanStore.get(context).syncKey() }
                            copy(context, SheetSyncClient.script(key))
                            note = "Script copied. It has this phone's key in it."
                        }
                    }) { Text("Copy setup script") }
                }
                OutlinedTextField(
                    url, { url = it.trim() },
                    label = { Text("Sheet sync link") },
                    singleLine = true,
                    isError = url.isNotEmpty() && !url.startsWith("https://script.google.com/"),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = url != savedUrl && (url.isEmpty() || url.startsWith("https://script.google.com/")),
                        onClick = { io { it.setSetting(PlanStore.SYNC_URL, url) }; note = "Link saved. Tap Sync on the Ledger tab." },
                    ) { Text("Save") }
                    Text(
                        lastSync?.let { "Last synced " + DateTimeFormatter.ofPattern("d MMM, h:mm a", IN).format(Instant.parse(it).atZone(ZoneId.systemDefault())) }
                            ?: if (savedUrl.isEmpty()) "Not set up" else "Not synced yet",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Sync from: " + (syncFrom?.format(DateTimeFormatter.ofPattern("d MMM yyyy", IN)) ?: "all dates"), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Rows before this date are not sent, and the next sync removes older rows this phone added to the sheet. Pick an earlier date to send older rows. Rows you typed into the sheet yourself are never touched.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { pickFrom = true }) { Text("Change") }
            }
            if (savedUrl.isNotEmpty()) OutlinedButton(enabled = !busy, onClick = { confirmRestart = true }, modifier = Modifier.padding(top = 4.dp)) {
                Text(if (busy) "Starting again…" else "Start sync again")
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

            Text("Whose phone is this", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Sent with every row as Owner, so a sheet shared by two people can show money per person.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    owner, { owner = it },
                    label = { Text("Your name") }, singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = owner.trim() != savedOwner,
                    onClick = { val o = owner.trim(); io { it.setSetting(PlanStore.OWNER, o) } },
                ) { Text("Save") }
            }

            Text("Payments to people", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "UPI payments to a person wait in \"To confirm\" on the Ledger. Small ones (tea, auto, a badminton share) are suggested as Everyday UPI; bigger ones are left for you to pick.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    cutoff, { cutoff = it },
                    label = { Text("Small payment up to ₹") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = parseRupees(cutoff) != null,
                    onClick = { val p = parseRupees(cutoff) ?: return@TextButton; io { it.setSetting(PlanStore.SMALL_UPI, p.toString()) } },
                ) { Text("Save") }
            }

            Text("Categories", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            val tree = snap?.tree
            if (snap != null && snap.categories.none { it.major.isNotBlank() }) {
                Text(
                    "Showing the starter list. The next sync writes it to your sheet's Categories tab, where you can rename or add rows.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            tree?.majors?.forEach { m ->
                val paid = tree.defs.filter { it.major == m && it.paidFrom.isNotEmpty() }
                Text(m, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Text(
                    tree.minors(m).joinToString(" · ") + paid.joinToString("") { "\n${it.name} paid from ${it.paidFrom}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text("Category rules", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Made when you tick \"Always use this\" on a ledger row. Removing one sends those rows back to automatic.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val rules = snap?.rules.orEmpty().toList()
        if (snap != null && rules.isEmpty()) item { Text("No rules yet.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp)) }
        items(rules, key = { it.first }) { (payee, cat) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(payee, style = MaterialTheme.typography.bodyMedium)
                    Text(cat, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = { io { it.setRule(payee, null) } }) { Text("Remove") }
            }
            HorizontalDivider()
        }
        val removed = modes.filterValues { it == AccountMode.REMOVE }.keys.toList()
        if (deletedCount > 0 || removed.isNotEmpty()) item {
            Text("Deleted and removed", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            if (deletedCount > 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$deletedCount deleted transaction${if (deletedCount == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { io { it.restoreDeleted() } }) { Text("Bring back") }
            }
            removed.forEach { key ->
                val label = snap?.hidden?.firstOrNull { it.txn.accountKey == key }?.let { Banks.account(it.txn) } ?: key
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("$label (removed)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { io { it.setAccountMode(key, AccountMode.COUNT) } }) { Text("Bring back") }
                }
            }
        }
        item {
            Text("Your data", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            val enc = remember { runCatching { PaisaDb.get(context).encrypted }.getOrDefault(false) }
            Text(
                (if (enc) "Stored on this phone, encrypted (SQLCipher, key kept in the Android Keystore). " else "Stored on this phone, not encrypted. ") +
                    "Not included in phone backups. Sync sends rows only to your own sheet.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
    if (pickFrom) {
        SyncFromDialog(syncFrom, onDismiss = { pickFrom = false }) { d ->
            pickFrom = false
            io { if (d == null) it.clearSetting(PlanStore.SYNC_FROM) else it.setSetting(PlanStore.SYNC_FROM, d.toString()) }
        }
    }
    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("Start sync again?") },
            text = {
                Text(
                    "This removes every row this phone added to the sheet's Spends tab, then sends them again from " +
                        (syncFrom?.format(DateTimeFormatter.ofPattern("d MMM yyyy", IN)) ?: "the first SMS") +
                        ". Category changes you made in the sheet for those rows are lost; the ones made in the app stay. " +
                        "Rows you typed into the sheet yourself are not touched.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { SheetSyncClient.startAgain(context) } }
                        note = r.fold({ "Started again: ${it.added} rows sent." }, { it.message ?: "Could not start again." })
                        busy = false
                        bump++
                    }
                }) { Text("Start again") }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SyncFromDialog(current: LocalDate?, onDismiss: () -> Unit, onPick: (LocalDate?) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = current?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                onPick(Instant.ofEpochMilli(state.selectedDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate())
            }) { Text("Use this date") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null) }) { Text("All dates") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) { DatePicker(state = state) }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Paisa sync script", text))
}
