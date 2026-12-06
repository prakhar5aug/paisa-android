package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.font.FontWeight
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
import app.paisa.budget.RowKind
import app.paisa.budget.Wealth
import app.paisa.data.AccountMode
import app.paisa.data.ManualAccount
import app.paisa.data.PlanStore
import app.paisa.data.accountModes
import app.paisa.data.manualAccounts
import app.paisa.data.setAccountMode
import app.paisa.data.setManualAccounts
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
    var modes by remember { mutableStateOf<Map<String, AccountMode>>(emptyMap()) }
    var manual by remember { mutableStateOf<List<ManualAccount>>(emptyList()) }
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) {
            val p = PlanStore.get(context); assets = p.assets(); loans = p.loans(); modes = p.accountModes(); manual = p.manualAccounts()
        }
    }
    fun save(block: PlanStore.() -> Unit) = scope.launch { withContext(Dispatchers.IO) { PlanStore.get(context).block() }; bump++ }
    var assetEdit by remember { mutableStateOf<Pair<Asset?, AssetKind>?>(null) }
    var loanEdit by remember { mutableStateOf<Loan?>(null) }
    var newLoan by remember { mutableStateOf(false) }
    var accountEdit by remember { mutableStateOf<Insights.AccountLine?>(null) }
    var manualEdit by remember { mutableStateOf<ManualAccount?>(null) }
    var newManual by remember { mutableStateOf(false) }
    val today = LocalDate.now()

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text("Wealth", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp))
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (snap == null) {
            Text("Reading your SMS…", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        // Deleted rows still carry the bank's live balance; removed accounts are gone altogether.
        val deleted = snap.hidden.map { it.key }.toSet()
        val all = (snap.rows + snap.hidden).map { it.c }.filter { modes[it.txn.accountKey] != AccountMode.REMOVE }
        val accounts = Insights.accounts(all, YearMonth.from(today)) { it.kind != RowKind.IGNORED && it.entry.key !in deleted }
        val banks = accounts.filter { !it.isCard && it.balancePaise != null }
        val counted = banks.filter { modes[it.key] != AccountMode.SKIP }
        // Accounts typed in before their first SMS; an SMS account with the same bank and digits takes over.
        val waiting = manual.filter { m -> accounts.none { it.isCard == m.isCard && matches(it.key, m) } }
        val nw = Wealth.netWorth(counted.sumOf { it.balancePaise!! } + waiting.filter { !it.isCard }.sumOf { it.balancePaise ?: 0 }, assets, loans, today)
        val retirement = assets.filter { it.kind.monthly }
        val property = assets.filter { it.kind == AssetKind.PROPERTY }
        val others = assets.filter { !it.kind.monthly && it.kind != AssetKind.PROPERTY }

        // Hero: net worth, then one bar showing what it is made of.
        Column(Modifier.padding(vertical = 16.dp)) {
            Text("Net worth", style = MaterialTheme.typography.bodyMedium, color = muted())
            Text(rupeesRound(nw.totalPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            if (nw.loansPaise > 0) Text("after ${rupeesRound(nw.loansPaise)} of loans", style = MaterialTheme.typography.bodySmall, color = muted())
        }
        val c = MaterialTheme.colorScheme
        SplitBar(
            listOf(
                Triple("Bank accounts", nw.bankPaise, c.primary),
                Triple("EPF, NPS, PPF", retirement.sumOf { it.estimate(today) }, c.tertiary),
                Triple("Investments and other", others.sumOf { it.estimate(today) }, c.secondary),
                Triple("Property", property.sumOf { it.estimate(today) }, c.primaryContainer),
            ),
        )

        SectionTitle("Bank accounts", "Add") { newManual = true }
        if (banks.isEmpty() && waiting.isEmpty()) Hint("Balances appear once a bank SMS mentions one. Tap Add for an account that hasn't sent one yet.")
        val topBank = (banks.map { it.balancePaise!! } + waiting.mapNotNull { it.balancePaise }).maxOrNull() ?: 1
        banks.sortedByDescending { it.balancePaise }.forEach { a ->
            val skip = modes[a.key] == AccountMode.SKIP
            BarRow(a.label, rupeesRound(a.balancePaise!!), a.balancePaise!!, topBank, color = if (skip) muted() else c.primary) { accountEdit = a }
            Text("as of ${day(a.balanceOn!!)}" + if (skip) " · not in net worth" else "", style = MaterialTheme.typography.labelSmall, color = muted())
        }
        waiting.forEach { m ->
            val p = m.balancePaise ?: 0
            BarRow(manualLabel(m), m.balancePaise?.let { rupeesRound(it) } ?: "–", p, topBank, color = muted()) { manualEdit = m }
            Text("added by you · tracked automatically once its first SMS arrives", style = MaterialTheme.typography.labelSmall, color = muted())
        }

        val cards = accounts.filter { it.isCard }
        if (cards.isNotEmpty()) {
            SectionTitle("Credit cards")
            cards.forEach { cd ->
                Row(Modifier.fillMaxWidth().clickable { accountEdit = cd }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(cd.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("spent ${rupeesRound(cd.outPaise)} this month", style = MaterialTheme.typography.bodySmall, color = muted())
                    }
                    Text(cd.limitPaise?.let { rupeesRound(it) + " free" } ?: "–", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        SectionTitle("EPF, NPS and PPF", "Add") { assetEdit = null to AssetKind.EPF }
        if (retirement.isEmpty()) Hint("Add the passbook balance with its date and the monthly contribution. One contribution is added each month.")
        val topRet = retirement.maxOfOrNull { it.estimate(today) } ?: 1
        retirement.forEach { a ->
            BarRow("${a.name} · ${a.kind.label}", rupeesRound(a.estimate(today)), a.estimate(today), topRet, color = c.tertiary) { assetEdit = a to a.kind }
            Text("+${rupeesRound(a.monthlyPaise)} a month since ${day(a.asOf)}", style = MaterialTheme.typography.labelSmall, color = muted())
        }

        SectionTitle("Property and investments", "Add") { assetEdit = null to AssetKind.INVESTMENT }
        if (property.isEmpty() && others.isEmpty()) Hint("Mutual funds, stocks, gold, property: type the value and its date.")
        val topOther = (property + others).maxOfOrNull { it.estimate(today) } ?: 1
        (property + others).forEach { a ->
            val loan = a.loanId?.let { id -> loans.firstOrNull { it.id == id } }
            BarRow(a.name, rupeesRound(a.estimate(today)), a.estimate(today), topOther, color = if (a.kind == AssetKind.PROPERTY) c.primaryContainer else c.secondary) {
                assetEdit = a to a.kind
            }
            if (loan != null) {
                Text("you own ${rupeesRound(a.estimate(today) - loan.estimate(today))} after ${loan.name}", style = MaterialTheme.typography.labelSmall, color = muted())
            }
        }

        SectionTitle("Loans", "Add") { newLoan = true }
        if (loans.isEmpty()) Hint("Add the outstanding amount with its date, the EMI and the rate. Each month's EMI is taken off.")
        loans.forEach { l ->
            val left = l.estimate(today)
            val sched = l.schedule(left)
            // How much of the loan is paid off, against what was owed on the date typed in.
            BarRow(l.name, "${rupeesRound(left)} left", (l.outstandingPaise - left).coerceAtLeast(0), l.outstandingPaise, color = c.error.copy(alpha = 0.7f)) { loanEdit = l }
            Text(
                sched?.let { "EMI ${rupeesRound(l.emiPaise)} · ${it.months / 12}y ${it.months % 12}m to go · ${rupeesRound(it.interestPaise)} interest" }
                    ?: "EMI doesn't cover the interest",
                style = MaterialTheme.typography.labelSmall, color = muted(),
            )
        }
        if (loans.isNotEmpty()) PayOffSooner(loans, today)
        Spacer(Modifier.height(16.dp))
        Hint("What you type stays on this phone. Bank balances and card limits come from SMS.")
        Spacer(Modifier.height(24.dp))
    }

    assetEdit?.let { (current, kind) ->
        AssetEditor(current, kind, loans, onDismiss = { assetEdit = null }, onDelete = {
            assetEdit = null; save { setAssets(assets.filter { it.id != current?.id }) }
        }) { a ->
            assetEdit = null
            save { setAssets(if (current == null) assets + a else assets.map { if (it.id == a.id) a else it }) }
        }
    }
    accountEdit?.let { a ->
        AccountOptions(a, modes[a.key] ?: AccountMode.COUNT, onDismiss = { accountEdit = null }) { mode ->
            accountEdit = null; save { setAccountMode(a.key, mode) }
        }
    }
    if (newManual || manualEdit != null) {
        val current = manualEdit
        ManualAccountEditor(current, onDismiss = { newManual = false; manualEdit = null }, onDelete = {
            newManual = false; manualEdit = null; save { setManualAccounts(manual.filter { it.id != current?.id }) }
        }) { m ->
            newManual = false; manualEdit = null
            save { setManualAccounts(if (current == null) manual + m else manual.map { if (it.id == m.id) m else it }) }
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

/** Whether an SMS account (key "BANK-INSTRUMENT-digits") is the one typed in as [m]. */
internal fun matches(key: String, m: ManualAccount): Boolean {
    val bank = key.substringBefore('-')
    val digits = key.substringAfterLast('-')
    val sameBank = bank.contains(m.bank.trim(), ignoreCase = true) || m.bank.trim().contains(bank, ignoreCase = true)
    return sameBank && m.last4.isNotBlank() && digits != "NA" && (digits.endsWith(m.last4.trim()) || m.last4.trim().endsWith(digits))
}

private fun manualLabel(m: ManualAccount) = "${m.bank} ${if (m.isCard) "card" else "a/c"} ${m.last4}"

/** Count an account in net worth, keep it on screen but out of net worth, or remove it with its transactions. */
@Composable
private fun AccountOptions(a: Insights.AccountLine, mode: AccountMode, onDismiss: () -> Unit, onPick: (AccountMode) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(a.label) },
        text = {
            Column {
                Option("Count it", if (a.isCard) "Shown here and its spends counted." else "Shown here and counted in net worth.", mode == AccountMode.COUNT) { onPick(AccountMode.COUNT) }
                if (!a.isCard) Option("Track, but leave out of net worth", "Balance still shown and transactions kept, e.g. a family member's account.", mode == AccountMode.SKIP) { onPick(AccountMode.SKIP) }
                Option("Remove completely", "Hides the account and all its transactions from every tab and your Sheet. Bring it back in Settings.", mode == AccountMode.REMOVE) { onPick(AccountMode.REMOVE) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun Option(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text((if (selected) "● " else "○ ") + title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = muted())
    }
}

@Composable
private fun ManualAccountEditor(current: ManualAccount?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (ManualAccount) -> Unit) {
    var bank by remember { mutableStateOf(current?.bank.orEmpty()) }
    var last4 by remember { mutableStateOf(current?.last4.orEmpty()) }
    var isCard by remember { mutableStateOf(current?.isCard ?: false) }
    var balance by remember { mutableStateOf(current?.balancePaise?.let { typedRupees(it) }.orEmpty()) }
    val paise = parseRupees(balance)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Add account" else manualLabel(current)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "For an account that hasn't sent an SMS yet. Once its first SMS arrives it's tracked automatically and this entry steps aside.",
                    style = MaterialTheme.typography.bodySmall, color = muted(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 8.dp)) {
                    FilterChip(selected = !isCard, onClick = { isCard = false }, label = { Text("Bank account") })
                    FilterChip(selected = isCard, onClick = { isCard = true }, label = { Text("Credit card") })
                }
                OutlinedTextField(bank, { bank = it }, label = { Text("Bank, e.g. HDFC") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
                OutlinedTextField(
                    last4, { last4 = it.filter(Char::isDigit).take(6) }, label = { Text("Last digits, as in its SMS") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.padding(top = 8.dp),
                )
                if (!isCard) MoneyField(balance, { balance = it }, "Balance today (optional)")
            }
        },
        confirmButton = {
            TextButton(enabled = bank.isNotBlank() && last4.length >= 3, onClick = {
                onSave(ManualAccount(current?.id ?: UUID.randomUUID().toString(), bank.trim(), last4, isCard, if (isCard) null else paise, LocalDate.now()))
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

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", IN)
private fun day(d: LocalDate) = d.format(DAY)

/** What a one-time extra payment saves on the chosen loan. */
@Composable
private fun PayOffSooner(loans: List<Loan>, today: LocalDate) {
    var pick by remember { mutableIntStateOf(0) }
    var extra by remember { mutableStateOf("") }
    val loan = loans.getOrElse(pick) { loans.first() }
    Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Pay off sooner", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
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
