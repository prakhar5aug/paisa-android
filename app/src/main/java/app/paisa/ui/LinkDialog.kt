package app.paisa.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.budget.PassLink
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.budget.Settlement
import app.paisa.budget.Share
import app.paisa.budget.Splits
import app.paisa.data.PlanStore
import app.paisa.parser.Direction
import app.paisa.sms.LedgerRow
import app.paisa.sms.LedgerSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

private enum class LinkKind(val label: String, val help: String) {
    PASS("Pass-through", "Money came in for someone and went out again. Neither side counts."),
    FOR("Paid for someone", "You paid in full for them; their payments back are linked. Your share is ₹0."),
    REPAY("Repayment", "Their payments back cover part of what you paid; the rest stays your spend."),
}

/** What a link would do, or why it can't: needs credits and debits in the right numbers. */
private fun check(kind: LinkKind, rows: List<LedgerRow>): String? {
    val credits = rows.count { it.txn.direction == Direction.CREDIT }
    val debits = rows.size - credits
    return when (kind) {
        LinkKind.PASS -> when {
            credits == 0 || debits == 0 -> "Pick at least one money-in row and one payment."
            credits > 1 && debits > 1 -> "Link one money-in row with several payments, or several with one payment."
            else -> null
        }
        else -> if (debits != 1 || credits == 0) "Pick one payment and the money-in rows that paid you back." else null
    }
}

/** Saves a manual link between [row] and [picked]. */
private fun save(plan: PlanStore, snap: LedgerSnapshot, kind: LinkKind, all: List<LedgerRow>) {
    val credits = all.filter { it.txn.direction == Direction.CREDIT }
    val debits = all.filter { it.txn.direction == Direction.DEBIT }
    when (kind) {
        LinkKind.PASS -> {
            credits.forEach { c ->
                plan.setNote(c.key, (snap.notes[c.key] ?: RowNote()).copy(override = RowOverride.PASS_THROUGH))
                plan.setSettlement(c.key, null)
                debits.forEach { d -> plan.addPassLink(PassLink(c.key, d.key)) }
            }
        }
        LinkKind.FOR, LinkKind.REPAY -> {
            val d = debits.single()
            val person = credits.firstNotNullOfOrNull { it.txn.counterparty?.trim()?.takeIf { n -> n.isNotEmpty() } } ?: "Someone"
            val existing = snap.splits[d.key].orEmpty()
            val match = existing.firstOrNull { Splits.namesMatch(it.person, person) }
            val name = match?.person ?: person
            val shares = if (kind == LinkKind.FOR) listOf(Share(name, d.txn.amountPaise)) else {
                val others = existing.filter { it.person != name }
                val paid = credits.sumOf { it.txn.amountPaise }
                val room = d.txn.amountPaise - others.sumOf { it.paise }
                others + Share(name, maxOf(match?.paise ?: 0, minOf(paid, room)))
            }
            plan.setSplit(d.key, shares)
            credits.forEach { c ->
                snap.notes[c.key]?.takeIf { it.override == RowOverride.PASS_THROUGH }?.let { plan.setNote(c.key, it.copy(override = null)) }
                plan.setSettlement(c.key, Settlement(d.key, name))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
/** "Link with…": link this row with any others, past or present, as pass-through, paid for someone, or repayment. */
@Composable
internal fun LinkDialog(row: LedgerRow, snap: LedgerSnapshot, onDismiss: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    var kind by remember { mutableStateOf(if (row.txn.direction == Direction.CREDIT && snap.splits.isEmpty()) LinkKind.PASS else LinkKind.FOR) }
    val day = DateTimeFormatter.ofPattern("d MMM yy", IN)
    val q = query.trim()
    val candidates = snap.rows.filter { it.key != row.key }.filter { r ->
        q.isEmpty() || r.key in picked || (r.txn.counterparty ?: "").contains(q, ignoreCase = true) ||
            typedRupees(r.txn.amountPaise).startsWith(q.replace(",", "").removePrefix("₹"))
    }.take(60)
    val all = listOf(row) + snap.rows.filter { it.key in picked }
    val problem = check(kind, all)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link with…") },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinkKind.entries.forEach { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                    }
                }
                Text(kind.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    query, { query = it }, singleLine = true,
                    label = { Text("Search name or amount") },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(candidates, key = { it.key }) { r ->
                        val on = r.key in picked
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = on, onClick = { if (on) picked.remove(r.key) else picked.add(r.key) }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = { if (on) picked.remove(r.key) else picked.add(r.key) })
                            Text(
                                (if (r.txn.direction == Direction.CREDIT) "+" else "−") + rupees(r.txn.amountPaise) + " · " +
                                    (r.txn.counterparty ?: r.txn.channel ?: "") + " · " + r.txn.date.format(day),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                problem?.takeIf { picked.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty() && problem == null, onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { save(PlanStore.get(context), snap, kind, all) }.onFailure { CrashLog.record(context, it) }
                    }
                    onDone()
                }
            }) { Text("Link") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** What this row is linked to, with Unlink. */
@Composable
internal fun LinkedSummary(row: LedgerRow, snap: LedgerSnapshot, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var gone by remember { mutableStateOf(false) }
    fun name(k: String) = snap.row(k)?.let { "${it.txn.counterparty ?: "row"} ${rupees(it.txn.amountPaise)}" } ?: "a row"
    val lines = buildList {
        snap.passLinks.filter { it.creditKey == row.key }.forEach { add("Passed on via ${name(it.debitKey)}") }
        snap.passLinks.filter { it.debitKey == row.key }.forEach { add("Passes on ${name(it.creditKey)}") }
        snap.settlements[row.key]?.let { add("Pays back ${it.person}'s share of ${name(it.debitKey)}") }
        snap.settlements.filterValues { it.debitKey == row.key }.forEach { (c, s) -> add("${s.person} paid back via ${name(c)}") }
    }
    if (lines.isEmpty() || gone) return
    Text("Linked", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    TextButton(onClick = {
        gone = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { PlanStore.get(context).unlink(row.key) }.onFailure { CrashLog.record(context, it) } }
            onChanged()
        }
    }) { Text("Unlink all") }
}

/** "Paid for someone…": the whole amount is owed by one person; the user's share is ₹0. */
@Composable
internal fun PaidForDialog(row: LedgerRow, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paid ${rupees(row.txn.amountPaise)} for someone") },
        text = {
            Column {
                Text(
                    "The full amount goes to Owed to you and none of it counts as your spend. If they pay back less, you can close it and the gap counts under People & Giving.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
