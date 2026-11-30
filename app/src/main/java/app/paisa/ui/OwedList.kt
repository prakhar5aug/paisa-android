package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.budget.Settlement
import app.paisa.data.PlanStore
import app.paisa.sms.LedgerRow
import app.paisa.sms.LedgerSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

/** Who still owes the user for split spends, with credits that look like their repayments. */
@Composable
internal fun OwedList(snap: LedgerSnapshot, onChanged: () -> Unit, onOpen: (LedgerRow) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val day = DateTimeFormatter.ofPattern("d MMM", IN)
    val owed = snap.owed.sortedWith(compareBy<app.paisa.budget.Owed> { it.leftPaise <= 0 }.thenByDescending { snap.row(it.debitKey)?.txn?.date })
    fun link(creditKey: String, s: Settlement) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { PlanStore.get(context).setSettlement(creditKey, s) }.onFailure { CrashLog.record(context, it) }
            }
            onChanged()
        }
    }
    Text(
        "Tap Link when a payment in is someone paying back. You can also tap any money-in row and pick \"paying back their share\".",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyColumn {
        items(owed, key = { it.debitKey + "|" + it.person }) { o ->
            val spend = snap.row(o.debitKey)
            val done = o.leftPaise <= 0
            val colour = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().clickable { spend?.let(onOpen) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(o.person, style = MaterialTheme.typography.bodyLarge, color = colour)
                        Text(
                            "Share of ${spend?.txn?.counterparty ?: "a spend"} · ${spend?.txn?.date?.format(day) ?: ""} · ${rupees(o.sharePaise)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(if (done) "Settled" else "${rupees(o.leftPaise)} left", style = MaterialTheme.typography.bodyLarge, color = colour)
                }
                if (!done) {
                    snap.suggestions.filter { it.owed == o }.forEach { s ->
                        val c = snap.row(s.creditKey) ?: return@forEach
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Looks like it: +${rupees(c.txn.amountPaise)} from ${c.txn.counterparty ?: "someone"} on ${c.txn.date.format(day)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { link(s.creditKey, Settlement(o.debitKey, o.person)) }) { Text("Link") }
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
