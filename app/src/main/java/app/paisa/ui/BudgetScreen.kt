package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.paisa.CrashLog
import app.paisa.budget.BillFund
import app.paisa.budget.BudgetLine
import app.paisa.budget.LineKind
import app.paisa.budget.LineMonth
import app.paisa.budget.PlanImport
import app.paisa.budget.SignalKind
import app.paisa.budget.YearlyBill
import app.paisa.data.PlanStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle

private val Coral = Color(0xFFE8553F)
private val Ochre = Color(0xFFA86B00)
private val Ok = Color(0xFF2C7A4B)

/** Budget tab: this month's spend per budget line with carry-forward and signals, plus yearly bill funds. */
@Composable
fun BudgetScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val snap = rememberSnapshot(bump) { error = it }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var editLine by remember { mutableStateOf<BudgetLine?>(null) }
    var addingLine by remember { mutableStateOf(false) }
    var editBill by remember { mutableStateOf<YearlyBill?>(null) }
    var addingBill by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }

    fun write(block: (PlanStore) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { block(PlanStore.get(context)) }.onFailure { CrashLog.record(context, it); error = it.message }
            }
            bump++
        }
    }

    if (snap == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("Budget", style = MaterialTheme.typography.headlineSmall)
            Text(error ?: "Loading…", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    val bm = snap.budget(month)
    val funds = snap.funds()

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Budget", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                Text(monthLabel(month), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < YearMonth.now()) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                }
            }
        }
        if (snap.lines.isEmpty()) {
            item {
                Text(
                    "No budget yet. Add a line for each thing you budget monthly, such as Groceries or MF, with the " +
                        "account that pays for it. Or paste your whole plan at once.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                    Button(onClick = { addingLine = true }) { Text("Add budget line") }
                    OutlinedButton(onClick = { pasting = true }) { Text("Paste plan") }
                }
            }
        } else {
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Spent ${rupees(bm.spentPaise)} of ${rupeesRound(bm.budgetPaise)}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Yearly bills set aside: ${rupeesRound(bm.billsMonthlyPaise)} a month · " +
                                "Total plan ${rupeesRound(bm.budgetPaise + bm.billsMonthlyPaise)} a month",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Carried in from earlier months: ${rupees(bm.carriedPaise)} (since ${monthLabel(bm.carryFrom)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (bm.carriedPaise < 0) Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (bm.uncategorisedCount > 0) {
                            Text(
                                "${bm.uncategorisedCount} spends need a category: tap them on the Ledger tab.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            items(bm.lines, key = { "l-" + it.category }) { l ->
                LineRow(l, onTap = {
                    val existing = snap.lines.firstOrNull { it.category == l.category }
                    if (existing != null) editLine = existing
                }, onApply = { v ->
                    snap.lines.firstOrNull { it.category == l.category }?.let { line -> write { it.saveLine(line.copy(monthlyPaise = v)) } }
                })
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    OutlinedButton(onClick = { addingLine = true }) { Text("Add line") }
                    OutlinedButton(onClick = { pasting = true }) { Text("Paste plan") }
                }
            }
        }
        item {
            Text("Yearly bills, set aside monthly", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Each yearly payment gets 1/12 a month in its own fund. What the last payment left over carries " +
                    "forward. Put the payment's ledger row on the bill and the fund restarts from that day.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(funds, key = { "b-" + it.bill.id }) { f -> FundRow(f) { editBill = f.bill } }
        item {
            OutlinedButton(onClick = { addingBill = true }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Add yearly bill") }
        }
        if (snap.lines.isNotEmpty()) item { Controls(snap.carryFrom, snap.sensitivity) { key, v -> write { it.setSetting(key, v) } } }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (addingLine || editLine != null) {
        LineDialog(editLine, onDismiss = { addingLine = false; editLine = null }, onSave = { line ->
            val old = editLine?.category
            addingLine = false; editLine = null
            write { it.saveLine(line, old) }
        }, onDelete = editLine?.let { l -> { editLine = null; write { it.deleteLine(l.category) } } })
    }
    if (addingBill || editBill != null) {
        BillDialog(editBill, onDismiss = { addingBill = false; editBill = null }, onSave = { b ->
            addingBill = false; editBill = null
            write { it.saveBill(if (b.id.isEmpty()) b.copy(id = it.newBillId()) else b) }
        }, onDelete = editBill?.let { b -> { editBill = null; write { it.deleteBill(b.id) } } })
    }
    if (pasting) {
        PasteDialog(onDismiss = { pasting = false }, onImport = { text ->
            pasting = false
            write { store ->
                val r = PlanImport.parse(text) { store.newBillId() }
                r.lines.forEach { store.saveLine(it) }
                val existing = store.bills()
                r.bills.forEach { b ->
                    store.saveBill(existing.firstOrNull { it.name.equals(b.name, ignoreCase = true) }?.let { b.copy(id = it.id) } ?: b)
                }
                error = if (r.errors.isEmpty()) null else "Not added: " + r.errors.joinToString("; ")
            }
        })
    }
}

@Composable
private fun LineRow(l: LineMonth, onTap: () -> Unit, onApply: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(enabled = !l.extra, onClick = onTap).padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(l.category, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        l.paidFrom.ifBlank { null },
                        l.kind.takeIf { it != LineKind.EXPENSE }?.label,
                        "not in your budget".takeIf { l.extra },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    rupees(l.spentPaise) + if (l.budgetPaise > 0) " / ${rupeesRound(l.budgetPaise)}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (l.budgetPaise > 0 && !l.assumed) {
                    Text(
                        if (l.leftPaise >= 0) "${rupees(l.leftPaise)} left" else "${rupees(-l.leftPaise)} over",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (l.leftPaise >= 0) Ok else Coral,
                    )
                }
            }
        }
        val cap = (l.budgetPaise + l.carriedPaise).coerceAtLeast(1)
        if (l.budgetPaise > 0) {
            LinearProgressIndicator(
                progress = { (l.spentPaise.toFloat() / cap).coerceIn(0f, 1f) },
                color = if (l.spentPaise > cap) Coral else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
        }
        if (l.carriedPaise != 0L && kotlin.math.abs(l.carriedPaise) >= 50_00) {
            Text(
                (if (l.carriedPaise > 0) "+" else "−") + rupees(kotlin.math.abs(l.carriedPaise)) + " carried in",
                style = MaterialTheme.typography.labelSmall,
                color = if (l.carriedPaise > 0) Ok else Coral,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val color = when (l.signal.kind) {
                SignalKind.CONTROL, SignalKind.SPIKE -> Coral
                SignalKind.RAISE -> Ochre
                SignalKind.LOWER -> Ok
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(l.signal.title, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
            Text(" · " + l.signal.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            l.signal.suggestPaise?.let { v -> TextButton(onClick = { onApply(v) }) { Text("Apply") } }
        }
    }
    HorizontalDivider()
}

@Composable
private fun FundRow(f: BillFund, onTap: () -> Unit) {
    val b = f.bill
    Column(Modifier.fillMaxWidth().clickable(onClick = onTap).padding(vertical = 10.dp)) {
        Row {
            Column(Modifier.weight(1f)) {
                Text(b.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "${rupeesRound(b.annualPaise)} a year" +
                        (b.dueMonth?.let { " · due ${Month.of(it).getDisplayName(TextStyle.SHORT, IN)}" } ?: "") +
                        (f.monthsLeft?.let { " · $it mo left" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(f.balancePaise?.let { rupeesRound(it) } ?: "—", style = MaterialTheme.typography.bodyMedium)
                Text("${rupeesRound(f.monthlyPaise)} a month", style = MaterialTheme.typography.labelSmall)
            }
        }
        f.balancePaise?.let { bal ->
            LinearProgressIndicator(
                progress = { (bal.toFloat() / b.annualPaise.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
        }
        if (f.balancePaise == null) Text("Add when it was last paid to track the fund", style = MaterialTheme.typography.labelSmall)
        if (kotlin.math.abs(f.carriedPaise) >= 100) {
            Text(
                (if (f.carriedPaise > 0) "+" else "−") + rupees(kotlin.math.abs(f.carriedPaise)) + " carried from last payment",
                style = MaterialTheme.typography.labelSmall,
                color = if (f.carriedPaise > 0) Ok else Coral,
            )
        }
        f.catchUpPaise?.let { Text("Behind: ${rupeesRound(it)} a month to catch up", style = MaterialTheme.typography.labelSmall, color = Coral) }
    }
    HorizontalDivider()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(carryFrom: YearMonth, sensitivity: Double, set: (String, String) -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Text("Controls", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Carry forward from", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { set(PlanStore.CARRY_FROM, carryFrom.minusMonths(1).toString()) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier")
            }
            Text(monthLabel(carryFrom), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { set(PlanStore.CARRY_FROM, carryFrom.plusMonths(1).toString()) }, enabled = carryFrom < YearMonth.now()) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later")
            }
        }
        Text("Signal sensitivity", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Relaxed" to 1.6, "Normal" to 1.0, "Strict" to 0.6).forEach { (label, v) ->
                FilterChip(selected = sensitivity == v, onClick = { set(PlanStore.SENSITIVITY, v.toString()) }, label = { Text(label) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineDialog(line: BudgetLine?, onDismiss: () -> Unit, onSave: (BudgetLine) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(line?.category ?: "") }
    var amount by remember { mutableStateOf(line?.monthlyPaise?.let(::typedRupees) ?: "") }
    var paidFrom by remember { mutableStateOf(line?.paidFrom ?: "") }
    var kind by remember { mutableStateOf(line?.kind ?: LineKind.EXPENSE) }
    val paise = parseRupees(amount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (line == null) "Add budget line" else "Edit budget line") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Category, e.g. Groceries") }, singleLine = true)
                OutlinedTextField(
                    amount, { amount = it }, label = { Text("Monthly budget (₹)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(paidFrom, { paidFrom = it }, label = { Text("Paid from, e.g. Equitas") }, singleLine = true)
                Text(
                    "Debits from a bank that pays only this line get this category automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LineKind.entries.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) }) }
                }
                Text(
                    "EMI and Investment lines with no spends seen count as paid as planned.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && paise != null, onClick = {
                onSave(BudgetLine(name.trim(), paise ?: 0, paidFrom.trim(), kind))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun BillDialog(bill: YearlyBill?, onDismiss: () -> Unit, onSave: (YearlyBill) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(bill?.name ?: "") }
    var amount by remember { mutableStateOf(bill?.annualPaise?.let(::typedRupees) ?: "") }
    var due by remember { mutableStateOf(bill?.dueMonth?.let { Month.of(it).getDisplayName(TextStyle.FULL, IN) } ?: "") }
    var paidOn by remember { mutableStateOf(bill?.lastPaidOn?.toString() ?: "") }
    var paidAmt by remember { mutableStateOf(bill?.lastPaidPaise?.let(::typedRupees) ?: "") }
    val paise = parseRupees(amount)
    val dueMonth = due.trim().takeIf { it.isNotEmpty() }?.let { d -> runCatching { PlanImport.parse("Yearly,x,1,$d") { "" }.bills.single().dueMonth }.getOrNull() }
    val paidDate = paidOn.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val ok = name.isNotBlank() && paise != null && (due.isBlank() || dueMonth != null) && (paidOn.isBlank() || paidDate != null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (bill == null) "Add yearly bill" else "Edit yearly bill") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Health policy") }, singleLine = true)
                OutlinedTextField(
                    amount, { amount = it }, label = { Text("Yearly amount (₹)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(due, { due = it }, label = { Text("Due month, e.g. April") }, singleLine = true, isError = due.isNotBlank() && dueMonth == null)
                OutlinedTextField(paidOn, { paidOn = it }, label = { Text("Last paid on (YYYY-MM-DD)") }, singleLine = true, isError = paidOn.isNotBlank() && paidDate == null)
                OutlinedTextField(
                    paidAmt, { paidAmt = it }, label = { Text("Last paid amount (₹)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    "Or open the payment on the Ledger tab and put it on this bill: the fund then updates by itself.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                onSave(YearlyBill(bill?.id ?: "", name.trim(), paise ?: 0, dueMonth, paidDate, parseRupees(paidAmt)))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste plan") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "One item per line, fields split by commas (or copy rows from a sheet):\n" +
                        "Budget, Groceries, 12500, Equitas, Expense\n" +
                        "Yearly, Car insurance, 20000, August, 2026-08-15, 20000",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(text, { text = it }, minLines = 6, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                Text(
                    "Lines with the same category or name replace what is there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onImport(text) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
