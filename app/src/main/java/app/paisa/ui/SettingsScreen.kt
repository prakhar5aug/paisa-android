package app.paisa.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Settings tab: Personal Sheet sync, categories from the sheet, "always" rules, and storage. */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    val snap = rememberSnapshot(bump)
    var syncFrom by remember { mutableStateOf<LocalDate?>(null) }
    var pickFrom by remember { mutableStateOf(false) }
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
            syncFrom = p.syncFrom()
        }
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
            SampleSection()
            BackupSection(onImported = { bump++ })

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
