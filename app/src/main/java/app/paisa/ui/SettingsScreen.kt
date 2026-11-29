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
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.data.PaisaDb
import app.paisa.data.PlanStore
import app.paisa.data.SheetSyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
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
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) {
            val p = PlanStore.get(context)
            savedUrl = p.setting(PlanStore.SYNC_URL).orEmpty()
            lastSync = p.setting(PlanStore.LAST_SYNC)
        }
        if (url.isEmpty()) url = savedUrl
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

            Text("Google Sheet sync", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            Text(
                "Sync sends your spends and transfers, with their categories, to the Spends tab of your Paisa " +
                    "Tracker data sheet. Change a category in the sheet and the next sync brings it back here. " +
                    "Categories you list in a Categories tab (Category, Paid from) show up here too.",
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
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

            Text("Categories", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            val cats = snap?.categories.orEmpty()
            Text(
                if (cats.isEmpty()) "Until the first sync, the built-in names are offered: " + app.paisa.budget.Categories.builtInNames.joinToString(", ") + "."
                else cats.joinToString("\n") { c -> c.name + (if (c.paidFrom.isNotEmpty()) " · paid from ${c.paidFrom}" else "") },
                style = MaterialTheme.typography.bodyMedium,
            )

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
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Paisa sync script", text))
}
