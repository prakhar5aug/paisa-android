package app.paisa.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.budget.Categories
import app.paisa.data.PaisaDb
import app.paisa.data.PlanStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings tab: the "always" category rules and how data is stored. */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    val snap = rememberSnapshot(bump)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
            Text("Your data", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            val enc = remember { runCatching { PaisaDb.get(context).encrypted }.getOrDefault(false) }
            Text(
                (if (enc) "Stored only on this phone, encrypted (SQLCipher, key kept in the Android Keystore). " else "Stored only on this phone. ") +
                    "Not included in phone backups.",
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
                    val bill = Categories.billId(cat)?.let { id -> snap?.bills?.firstOrNull { it.id == id } }
                    Text(bill?.let { "Yearly: ${it.name}" } ?: cat, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { PlanStore.get(context).setRule(payee, null) }
                        bump++
                    }
                }) { Text("Remove") }
            }
            HorizontalDivider()
        }
    }
}
