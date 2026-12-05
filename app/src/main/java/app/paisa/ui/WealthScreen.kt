package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.paisa.budget.Asset
import app.paisa.budget.AssetKind
import app.paisa.budget.Insights
import app.paisa.budget.Loan
import app.paisa.budget.Wealth
import app.paisa.data.PlanStore
import app.paisa.data.assets
import app.paisa.data.loans
import app.paisa.data.setAssets
import app.paisa.data.setLoans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Net worth: bank balances and card limits from SMS, plus EPF, NPS, PPF, investments, property and loans
 * typed in here. Everything stays on this phone.
 */
@Composable
fun WealthScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val snap = rememberSnapshot(bump) { error = it }
    var assets by remember { mutableStateOf<List<Asset>>(emptyList()) }
    var loans by remember { mutableStateOf<List<Loan>>(emptyList()) }
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) { val p = PlanStore.get(context); assets = p.assets(); loans = p.loans() }
    }
    fun save(block: PlanStore.() -> Unit) = scope.launch { withContext(Dispatchers.IO) { PlanStore.get(context).block() }; bump++ }
    var assetEdit by remember { mutableStateOf<Pair<Asset?, AssetKind>?>(null) }
    var loanEdit by remember { mutableStateOf<Loan?>(null) }
    var newLoan by remember { mutableStateOf(false) }
    val today = LocalDate.now()

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text("Wealth", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (snap == null) {
            Text("Reading your SMS…", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val accounts = Insights.accounts(snap.rows.map { it.c }, YearMonth.from(today))
        val banks = accounts.filter { !it.isCard && it.balancePaise != null }
        val nw = Wealth.netWorth(banks.sumOf { it.balancePaise!! }, assets, loans, today)

        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Net worth", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(rupeesRound(nw.totalPaise), style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Banks ${rupeesRound(nw.bankPaise)} + other assets ${rupeesRound(nw.assetsPaise)} − loans ${rupeesRound(nw.loansPaise)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Section("Bank accounts")
        if (banks.isEmpty()) Hint("Balances appear here once a bank SMS mentions one.")
        banks.forEach { a -> Line(a.label, rupeesRound(a.balancePaise!!), "as of ${day(a.balanceOn!!)}") }

        val cards = accounts.filter { it.isCard }
        if (cards.isNotEmpty()) {
            Section("Credit cards")
            cards.forEach { c ->
                Line(c.label, c.limitPaise?.let { rupeesRound(it) + " free" } ?: "–", "spent ${rupeesRound(c.outPaise)} this month")
            }
        }

        Section("EPF, NPS and PPF", "Add") { assetEdit = null to AssetKind.EPF }
        val retirement = assets.filter { it.kind.monthly }
        if (retirement.isEmpty()) Hint("Add the balance from your passbook and its date, plus the monthly contribution. The app adds one contribution each month.")
        retirement.forEach { a ->
            Line(
                "${a.name} (${a.kind.label})", rupeesRound(a.estimate(today)),
                "${rupeesRound(a.valuePaise)} on ${day(a.asOf)} + ${rupeesRound(a.monthlyPaise)} a month",
            ) { assetEdit = a to a.kind }
        }

        Section("Property and other assets", "Add") { assetEdit = null to AssetKind.INVESTMENT }
        val others = assets.filter { !it.kind.monthly }
        if (others.isEmpty()) Hint("Mutual funds, stocks, gold, property: type the value and its date.")
        others.forEach { a ->
            val loan = a.loanId?.let { id -> loans.firstOrNull { it.id == id } }
            val note = buildString {
                append(a.kind.label)
                if (a.growthPct != 0.0) append(" · grows ${a.growthPct}% a year")
                if (loan != null) append(" · equity ${rupeesRound(a.estimate(today) - loan.estimate(today))} after ${loan.name}")
            }
            Line(a.name, rupeesRound(a.estimate(today)), note) { assetEdit = a to a.kind }
        }

        Section("Loans", "Add") { newLoan = true }
        if (loans.isEmpty()) Hint("Add the outstanding amount and its date, the EMI and the rate. The app takes off each month's EMI.")
        loans.forEach { l ->
            val left = l.estimate(today)
            val sched = l.schedule(left)
            Line(
                l.name, rupeesRound(left),
                "EMI ${rupeesRound(l.emiPaise)} at ${l.ratePct}% · " +
                    (sched?.let { "${it.months / 12}y ${it.months % 12}m left, ${rupeesRound(it.interestPaise)} interest to go" } ?: "EMI doesn't cover the interest"),
            ) { loanEdit = l }
        }
        if (loans.isNotEmpty()) PayOffSooner(loans, today)
        Hint("Figures you type stay on this phone. Bank balances and card limits come from SMS.")
    }

    assetEdit?.let { (current, kind) ->
        AssetEditor(current, kind, loans, onDismiss = { assetEdit = null }, onDelete = {
            assetEdit = null; save { setAssets(assets.filter { it.id != current?.id }) }
        }) { a ->
            assetEdit = null
            save { setAssets(if (current == null) assets + a else assets.map { if (it.id == a.id) a else it }) }
        }
    }
    if (newLoan || loanEdit != null) {
        val current = loanEdit
        LoanEditor(current, onDismiss = { newLoan = false; loanEdit = null }, onDelete = {
            newLoan = false; loanEdit = null
            save { setLoans(loans.filter { it.id != current?.id }); setAssets(assets.map { if (it.loanId == current?.id) it.copy(loanId = null) else it }) }
        }) { l ->
            newLoan = false; loanEdit = null
            save { setLoans(if (current == null) loans + l else loans.map { if (it.id == l.id) l else it }) }
        }
    }
}

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", IN)
private fun day(d: LocalDate) = d.format(DAY)

@Composable
private fun Section(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))

@Composable
private fun Line(name: String, amount: String, note: String, onClick: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp)) {
        Row {
            Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(amount, style = MaterialTheme.typography.bodyMedium)
        }
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What a one-time extra payment saves on the chosen loan. */
@Composable
private fun PayOffSooner(loans: List<Loan>, today: LocalDate) {
    var pick by remember { mutableIntStateOf(0) }
    var extra by remember { mutableStateOf("") }
    val loan = loans.getOrElse(pick) { loans.first() }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Pay off sooner", style = MaterialTheme.typography.titleSmall)
            if (loans.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    loans.forEachIndexed { i, l -> FilterChip(selected = i == pick, onClick = { pick = i }, label = { Text(l.name) }) }
                }
            }
            OutlinedTextField(
                extra, { extra = it }, label = { Text("Extra payment once") }, prefix = { Text("₹") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
            )
            val paise = parseRupees(extra)
            if (paise != null && paise > 0) {
                val r = loan.payoff(paise, today)
                Text(
                    r?.let { (months, interest) -> "Ends ${months / 12}y ${months % 12}m sooner and saves ${rupeesRound(interest)} interest." }
                        ?: "The EMI doesn't cover the interest, so this can't be worked out.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun DateField(text: String, onChange: (String) -> Unit, label: String) =
    OutlinedTextField(text, onChange, label = { Text(label) }, placeholder = { Text("yyyy-mm-dd") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun MoneyField(text: String, onChange: (String) -> Unit, label: String) =
    OutlinedTextField(
        text, onChange, label = { Text(label) }, prefix = { Text("₹") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.padding(top = 8.dp),
    )

private fun date(s: String): LocalDate? = runCatching { LocalDate.parse(s.trim()) }.getOrNull()

@Composable
private fun AssetEditor(current: Asset?, startKind: AssetKind, loans: List<Loan>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Asset) -> Unit) {
    val retirement = startKind.monthly
    val kinds = AssetKind.entries.filter { it.monthly == retirement }
    var kind by remember { mutableStateOf(current?.kind ?: kinds.first()) }
    var name by remember { mutableStateOf(current?.name.orEmpty()) }
    var value by remember { mutableStateOf(current?.let { typedRupees(it.valuePaise) }.orEmpty()) }
    var asOf by remember { mutableStateOf((current?.asOf ?: LocalDate.now()).toString()) }
    var monthly by remember { mutableStateOf(current?.monthlyPaise?.takeIf { it > 0 }?.let { typedRupees(it) }.orEmpty()) }
    var growth by remember { mutableStateOf(current?.growthPct?.takeIf { it != 0.0 }?.toString().orEmpty()) }
    var loanId by remember { mutableStateOf(current?.loanId) }
    val paise = parseRupees(value)
    val d = date(asOf)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Add ${if (retirement) "EPF, NPS or PPF" else "asset"}" else current.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    kinds.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) }) }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. My EPF") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
                MoneyField(value, { value = it }, if (retirement) "Balance" else "Value")
                DateField(asOf, { asOf = it }, if (retirement) "Balance as on" else "Value as on")
                if (kind.monthly) MoneyField(monthly, { monthly = it }, "Monthly contribution")
                if (kind.grows) {
                    OutlinedTextField(
                        growth, { growth = it }, label = { Text("Growth % a year (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.padding(top = 8.dp),
                    )
                    if (loans.isNotEmpty()) {
                        Text("Loan for it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = loanId == null, onClick = { loanId = null }, label = { Text("None") })
                            loans.forEach { l -> FilterChip(selected = loanId == l.id, onClick = { loanId = l.id }, label = { Text(l.name) }) }
                        }
                    }
                }
                if (asOf.isNotBlank() && d == null) Text("Type the date as yyyy-mm-dd.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && paise != null && d != null, onClick = {
                onSave(
                    Asset(
                        current?.id ?: UUID.randomUUID().toString(), kind, name.trim(), paise!!, d!!,
                        monthlyPaise = if (kind.monthly) parseRupees(monthly) ?: 0 else 0,
                        growthPct = if (kind.grows) growth.trim().toDoubleOrNull() ?: 0.0 else 0.0,
                        loanId = if (kind.grows) loanId else null,
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun LoanEditor(current: Loan?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Loan) -> Unit) {
    var name by remember { mutableStateOf(current?.name.orEmpty()) }
    var left by remember { mutableStateOf(current?.let { typedRupees(it.outstandingPaise) }.orEmpty()) }
    var asOf by remember { mutableStateOf((current?.asOf ?: LocalDate.now()).toString()) }
    var emi by remember { mutableStateOf(current?.let { typedRupees(it.emiPaise) }.orEmpty()) }
    var rate by remember { mutableStateOf(current?.ratePct?.toString().orEmpty()) }
    val leftPaise = parseRupees(left)
    val emiPaise = parseRupees(emi)
    val r = rate.trim().toDoubleOrNull()
    val d = date(asOf)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Add loan" else current.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Home loan") }, singleLine = true)
                MoneyField(left, { left = it }, "Outstanding")
                DateField(asOf, { asOf = it }, "Outstanding as on")
                MoneyField(emi, { emi = it }, "EMI")
                OutlinedTextField(
                    rate, { rate = it }, label = { Text("Interest rate % a year") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.padding(top = 8.dp),
                )
                if (asOf.isNotBlank() && d == null) Text("Type the date as yyyy-mm-dd.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && leftPaise != null && emiPaise != null && r != null && d != null, onClick = {
                onSave(Loan(current?.id ?: UUID.randomUUID().toString(), name.trim(), leftPaise!!, emiPaise!!, r!!, d!!))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
