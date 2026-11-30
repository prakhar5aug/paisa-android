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
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Who still owes the user for split spends, with credits that look like their repayments. */
@Composable
internal fun OwedList(snap: LedgerSnapshot, onChanged: () -> Unit, onOpen: (LedgerRow) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val day = DateTimeFormatter.ofPattern("d MMM", IN)
    val owed = snap.owed.sortedWith(compareBy<app.paisa.budget.Owed> { it.leftPaise <= 0 }.thenByDescending { snap.row(it.debitKey)?.txn?.date })
    fun io(block: (PlanStore) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { block(PlanStore.get(context)) }.onFailure { CrashLog.record(context, it) } }
            onChanged()
        }
    }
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
            val late = !done && spend != null && spend.txn.date.isBefore(LocalDate.now().minusDays(30))
            val colour = when {
                done -> MaterialTheme.colorScheme.onSurfaceVariant
                late -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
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
                    Text(
                        when {
                            o.writtenOffPaise > 0 && done -> "Closed"
                            done -> "Settled"
                            late -> "${rupees(o.leftPaise)} left · 30+ days"
                            else -> "${rupees(o.leftPaise)} left"
                        },
                        style = MaterialTheme.typography.bodyLarge, color = colour,
                    )
                }
                val id = Settlement(o.debitKey, o.person)
                if (!done) {
                    TextButton(onClick = { io { it.setWriteoff(id, o.leftPaise) } }) {
                        Text("Close: ${rupees(o.leftPaise)} won't come back, count it as my spend")
                    }
                } else if (o.writtenOffPaise > 0) {
                    TextButton(onClick = { io { it.setWriteoff(id, null) } }) { Text("Reopen") }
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

/** Money received for others and not yet passed on, with payments that look like passing it on. */
@Composable
internal fun HoldingList(snap: LedgerSnapshot, onChanged: () -> Unit, onOpen: (LedgerRow) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val day = DateTimeFormatter.ofPattern("d MMM", IN)
    Text(
        "Money that came in for someone else. Link the payment that passed it on; both then stay out of your spending.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyColumn {
        items(snap.holdings.sortedByDescending { it.heldPaise }, key = { it.creditKey }) { h ->
            val credit = snap.row(h.creditKey)
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().clickable { credit?.let(onOpen) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(credit?.txn?.counterparty ?: "Money in", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "+${rupees(credit?.txn?.amountPaise ?: 0)} on ${credit?.txn?.date?.format(day) ?: ""}" +
                                (if (h.passedOn.isNotEmpty()) " · passed on ${h.passedOn.size}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(if (h.heldPaise > 0) "${rupees(h.heldPaise)} held" else "Passed on", style = MaterialTheme.typography.bodyLarge)
                }
                snap.passSuggestions.filter { it.creditKey == h.creditKey }.forEach { s ->
                    val d = snap.row(s.debitKey) ?: return@forEach
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Passed on? −${rupees(d.txn.amountPaise)} to ${d.txn.counterparty ?: "someone"} on ${d.txn.date.format(day)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching { PlanStore.get(context).addPassLink(app.paisa.budget.PassLink(h.creditKey, s.debitKey)) }
                                        .onFailure { CrashLog.record(context, it) }
                                }
                                onChanged()
                            }
                        }) { Text("Link") }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
