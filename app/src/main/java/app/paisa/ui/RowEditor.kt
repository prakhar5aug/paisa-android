package app.paisa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.budget.Categories
import app.paisa.budget.RowKind
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.data.PlanStore
import app.paisa.parser.Direction
import app.paisa.sms.LedgerRow
import app.paisa.sms.LedgerSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

private enum class Counts { SPEND, TRANSFER, MONEY_IN, LEAVE_OUT }

/** Tap on a ledger row: say what it counts as and which category, optionally for every row from that payee. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RowEditor(row: LedgerRow, snap: LedgerSnapshot, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = row.txn
    val credit = t.direction == Direction.CREDIT
    val current = when (row.c.kind) {
        RowKind.SPEND -> Counts.SPEND
        RowKind.TRANSFER -> Counts.TRANSFER
        RowKind.MONEY_IN -> Counts.MONEY_IN
        RowKind.IGNORED -> Counts.LEAVE_OUT
    }
    var counts by remember { mutableStateOf(current) }
    var category by remember { mutableStateOf(row.c.category) }
    val payee = Categories.payeeKey(t.counterparty)
    var always by remember { mutableStateOf(false) }

    val options = buildList {
        add(Counts.SPEND to if (credit) "Refund: takes off a category's spend" else "Spending")
        add(Counts.TRANSFER to "Transfer between my accounts or a card bill")
        if (credit) add(Counts.MONEY_IN to "Money in (salary, interest, gift)")
        add(Counts.LEAVE_OUT to "Leave out")
    }
    val categories = snap.lines.map { it.category to it.category } +
        snap.bills.map { Categories.billCategory(it.id) to "Yearly: ${it.name}" } +
        (row.c.category?.takeIf { c -> snap.lines.none { it.category == c } && Categories.billId(c) == null }?.let { listOf(it to it) } ?: emptyList())

    fun save() {
        val override = when {
            counts == current -> snap.notes[row.key]?.override
            counts == Counts.SPEND -> RowOverride.SPEND
            counts == Counts.TRANSFER -> RowOverride.TRANSFER
            counts == Counts.LEAVE_OUT -> RowOverride.IGNORE
            else -> null // money in: back to automatic
        }
        val pickedChanged = category != row.c.category || (!row.c.categoryByUser && category != null)
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val plan = PlanStore.get(context)
                    val rowCategory = when {
                        counts != Counts.SPEND -> null
                        always && payee != null -> { plan.setRule(payee, category); null }
                        pickedChanged -> category
                        else -> snap.notes[row.key]?.category
                    }
                    plan.setNote(row.key, RowNote(rowCategory, override))
                }.onFailure { CrashLog.record(context, it) }
            }
            onSaved()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t.counterparty ?: t.channel ?: "Transaction", maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (if (credit) "+" else "−") + rupees(t.amountPaise) + " · " + accountLabel(t) + " · " +
                        t.date.format(DateTimeFormatter.ofPattern("d MMM yyyy", IN)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                row.c.reason?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Counts as", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = counts == value, onClick = { counts = value }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = counts == value, onClick = { counts = value })
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (counts == Counts.SPEND) {
                    Text("Category", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    if (categories.isEmpty()) {
                        Text(
                            "Add budget lines on the Budget tab to pick a category.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { (id, label) ->
                            FilterChip(selected = category == id, onClick = { category = if (category == id) null else id }, label = { Text(label) })
                        }
                    }
                    if (payee != null && category != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.selectable(selected = always, onClick = { always = !always })) {
                            Checkbox(checked = always, onCheckedChange = { always = it })
                            Text("Always use this for ${t.counterparty}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::save) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

