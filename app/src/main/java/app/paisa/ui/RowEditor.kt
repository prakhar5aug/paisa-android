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
import app.paisa.budget.CategoryTree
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

private enum class Counts { SPEND, TRANSFER, MONEY_IN, LEAVE_OUT, PAID_BACK }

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
        RowKind.SETTLEMENT -> Counts.PAID_BACK
    }
    var counts by remember { mutableStateOf(current) }
    var category by remember { mutableStateOf(row.c.category) }
    val payee = Categories.payeeKey(t.counterparty)
    var always by remember { mutableStateOf(false) }
    var splitting by remember { mutableStateOf(false) }
    // Shares this credit could be paying back: still open, or the one it is already linked to.
    val linked = snap.settlements[row.key]
    val payable = if (!credit) emptyList() else snap.owed.filter { o ->
        (o.leftPaise > 0 || (linked != null && o.debitKey == linked.debitKey && o.person == linked.person)) &&
            snap.row(o.debitKey)?.txn?.date?.let { it <= t.date } == true
    }.sortedByDescending { o -> snap.suggestions.any { it.creditKey == row.key && it.owed == o } }
    var payBack by remember {
        mutableStateOf(
            linked ?: snap.suggestions.firstOrNull { it.creditKey == row.key }?.owed?.let { app.paisa.budget.Settlement(it.debitKey, it.person) },
        )
    }

    val options = buildList {
        add(Counts.SPEND to if (credit) "Refund: takes off a category's spend" else "Spending")
        add(Counts.TRANSFER to "Transfer between my accounts or a card bill")
        if (credit) add(Counts.MONEY_IN to "Money in (salary, interest, gift)")
        if (payable.isNotEmpty()) add(Counts.PAID_BACK to "Someone paying back their share of a split")
        add(Counts.LEAVE_OUT to "Leave out")
    }
    val tree = snap.tree

    fun save() {
        val override = when {
            counts == current -> snap.notes[row.key]?.override
            counts == Counts.SPEND -> RowOverride.SPEND
            counts == Counts.TRANSFER -> RowOverride.TRANSFER
            counts == Counts.LEAVE_OUT -> RowOverride.IGNORE
            else -> null // money in or paid back: automatic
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
                    plan.setSettlement(row.key, if (counts == Counts.PAID_BACK) payBack else null)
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
                    val major = category?.let { CategoryTree.major(it) }
                    Text("Category", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    if (row.c.toConfirm) {
                        Text(
                            "A payment to a person. " + (if (category != null) "Check the suggestion and save to confirm it." else "Pick what it was for."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (tree.majors + listOfNotNull(major?.takeIf { m -> tree.majors.none { it.equals(m, true) } })).forEach { m ->
                            FilterChip(
                                selected = major.equals(m, ignoreCase = true),
                                onClick = {
                                    category = if (major.equals(m, ignoreCase = true)) null else CategoryTree.path(m, tree.minors(m).firstOrNull { it == CategoryTree.OTHER } ?: CategoryTree.OTHER)
                                },
                                label = { Text(m) },
                            )
                        }
                    }
                    if (major != null && tree.minors(major).isNotEmpty()) {
                        Text("$major ›", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tree.minors(major).forEach { mi ->
                                val path = CategoryTree.path(major, mi)
                                FilterChip(selected = category == path, onClick = { category = path }, label = { Text(mi) })
                            }
                        }
                    }
                    if (payee != null && category != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.selectable(selected = always, onClick = { always = !always })) {
                            Checkbox(checked = always, onCheckedChange = { always = it })
                            Text("Always use this for ${t.counterparty}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (!credit) {
                        val shares = snap.splits[row.key].orEmpty()
                        Text("Split", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                        Text(
                            if (shares.isEmpty()) "Paid for others too? Split it and only your share counts."
                            else "Your share ${rupees(row.c.budgetPaise)} · " + shares.joinToString(", ") { "${it.person} ${rupees(it.paise)}" },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { splitting = true }) { Text(if (shares.isEmpty()) "Split with others…" else "Change split…") }
                    }
                }
                if (counts == Counts.PAID_BACK) {
                    Text("Paying back", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    payable.forEach { o ->
                        val s = app.paisa.budget.Settlement(o.debitKey, o.person)
                        val spend = snap.row(o.debitKey)
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = payBack == s, onClick = { payBack = s }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = payBack == s, onClick = { payBack = s })
                            Text(
                                "${o.person} · ${rupees(o.leftPaise.coerceAtLeast(0))} left · " +
                                    (spend?.txn?.counterparty ?: "spend") + " " +
                                    (spend?.txn?.date?.format(DateTimeFormatter.ofPattern("d MMM", IN)) ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = counts != Counts.PAID_BACK || payBack != null) {
                Text(if (row.c.toConfirm && counts == Counts.SPEND && category != null) "Confirm" else "Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (splitting) {
        SplitDialog(row, snap.splits[row.key].orEmpty(), onDismiss = { splitting = false }) { shares ->
            splitting = false
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { PlanStore.get(context).setSplit(row.key, shares) }.onFailure { CrashLog.record(context, it) }
                }
                onSaved()
            }
        }
    }
}

