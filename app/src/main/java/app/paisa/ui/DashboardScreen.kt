package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.paisa.budget.Budget
import app.paisa.budget.BudgetStatus
import app.paisa.budget.CategoryTree
import app.paisa.budget.Dashboard
import app.paisa.budget.Insights
import app.paisa.data.PlanStore
import app.paisa.data.policies
import app.paisa.data.salaryEarly
import app.paisa.data.setSalaryEarly
import androidx.compose.material3.Switch
import app.paisa.data.sensitivity
import app.paisa.data.setPolicies
import app.paisa.data.setSensitivity
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Money in and out for a month, pace, budgets with signals, yearly policies, spends by category, and flows by account. */
@Composable
fun DashboardScreen(onOpenLedger: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val snap = rememberSnapshot(bump) { error = it }
    var budgets by remember { mutableStateOf<List<Budget>>(emptyList()) }
    var policies by remember { mutableStateOf<List<Insights.Policy>>(emptyList()) }
    var sens by remember { mutableStateOf(Insights.Sensitivity.NORMAL) }
    var salaryEarly by remember { mutableStateOf(true) }
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) {
            val plan = PlanStore.get(context)
            budgets = plan.budgets(); policies = plan.policies(); sens = plan.sensitivity(); salaryEarly = plan.salaryEarly()
        }
    }
    fun save(block: PlanStore.() -> Unit) = scope.launch { withContext(Dispatchers.IO) { PlanStore.get(context).block() }; bump++ }
    var policyAt by remember { mutableStateOf<Int?>(null) } // index being edited, -1 for a new one
    val thisMonth = YearMonth.now()
    var month by remember { mutableStateOf(thisMonth) }
    var editing by remember { mutableStateOf(false) }

    fun open(range: DateRange, filter: CategoryFilter) {
        LedgerJump.pending = range to filter
        onOpenLedger()
    }
    fun monthRange(m: YearMonth) = DateRange.Custom(m.atDay(1), m.atEndOfMonth())

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text("Dashboard", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { month = month.minusMonths(1) }) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Earlier month")
            }
            Text(monthLabel(month), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < thisMonth) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Later month")
            }
        }
        if (snap == null) {
            Text("Reading your SMS…", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val rows = snap.rows.map { it.c }

        val io = Dashboard.inOut(rows, month, salaryEarly)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure("Money in", io.inPaise, Modifier.weight(1f)) { open(monthRange(month), CategoryFilter.MoneyIn) }
            Figure("Money out", io.outPaise, Modifier.weight(1f)) { open(monthRange(month), CategoryFilter.Spends) }
            Figure("Difference", io.netPaise, Modifier.weight(1f), onClick = null)
        }
        Text(
            "Moves between your accounts, card bills, pass-through money and repayments count on neither side." +
                if (salaryEarly) " Salary received in the last 7 days of a month counts for the next month." else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Count late-month salary in the next month", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Switch(checked = salaryEarly, onCheckedChange = { on -> salaryEarly = on; save { setSalaryEarly(on) } })
        }
        if (month == thisMonth) Insights.pace(rows, budgets, LocalDate.now())?.let { PaceCard(it) }

        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Budgets", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { editing = true }) { Text(if (budgets.isEmpty()) "Set budgets" else "Edit budgets") }
        }
        val statuses = Dashboard.budgets(rows, budgets, month)
        if (statuses.isEmpty()) {
            Text(
                "No budgets yet. Set a monthly amount for each group, or a yearly one for bills like insurance.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (statuses.any { !it.budget.yearly }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Signals", style = MaterialTheme.typography.bodySmall)
                Insights.Sensitivity.entries.forEach { o ->
                    FilterChip(selected = sens == o, onClick = { sens = o; save { setSensitivity(o) } }, label = { Text(o.label) })
                }
            }
        }
        // Signals look back up to 12 months, but not before the first SMS.
        val first = rows.minOfOrNull { YearMonth.from(it.txn.date) } ?: month
        val from = maxOf(first, month.minusMonths(11))
        statuses.forEach { s ->
            val advice = if (s.budget.yearly || month < first) null else Insights.advise(Insights.history(rows, s.budget.major, from, month), s.budget.paise, sens)
            BudgetLine(
                s, advice,
                onApply = { v -> save { setBudgets(budgets.map { if (it == s.budget) it.copy(paise = v) else it }) } },
            ) { open(if (s.budget.yearly) DateRange.Custom(month.withMonth(1).atDay(1), month.atEndOfMonth()) else monthRange(month), CategoryFilter.Major(s.budget.major)) }
        }

        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Yearly policies", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { policyAt = -1 }) { Text("Add policy") }
        }
        if (policies.isEmpty()) {
            Text(
                "Add yearly payments like health or term insurance to see when each is due and how much to keep aside.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val today = LocalDate.now()
        policies.withIndex().sortedBy { Insights.nextDue(it.value, today) }.forEach { (i, p) ->
            Row(Modifier.fillMaxWidth().clickable { policyAt = i }.padding(vertical = 6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${rupeesRound(p.premiumPaise)} due ${monthLabel(Insights.nextDue(p, today))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(rupeesRound(Insights.setAside(p, today)), style = MaterialTheme.typography.bodyMedium)
                    Text("kept aside by now", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (policies.isNotEmpty()) {
            Text(
                "Keep aside ${rupeesRound(policies.sumOf { it.premiumPaise } / 12)} a month for these.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text("Spending by category", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        val months = Dashboard.months(month, 6)
        val groups = Dashboard.matrix(rows, months, snap.tree)
        if (groups.isEmpty()) {
            Text("No spends in these months.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            SpendMatrix(groups, months) { line, m ->
                val range = m?.let { monthRange(it) } ?: DateRange.Custom(months.last().atDay(1), months.first().atEndOfMonth())
                val filter = when {
                    line == null -> CategoryFilter.Spends
                    line.major == Dashboard.NOT_SORTED -> CategoryFilter.Needs
                    line.minor == null -> CategoryFilter.Major(line.major)
                    else -> CategoryFilter.Minor(line.path)
                }
                open(range, filter)
            }
        }
        Text(
            "Tap a number to see its rows in the Ledger. Tap a group to see its categories.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )

        Text("Money in and out by account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        val accounts = Insights.accounts(rows, month).filter { it.inPaise > 0 || it.outPaise > 0 }
        if (accounts.isEmpty()) {
            Text("Nothing moved in ${monthLabel(month)}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        accounts.forEach { a ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(a.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("in ${rupeesRound(a.inPaise)}  ·  out ${rupeesRound(a.outPaise)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(
            "Includes moves between your own accounts, so you can see each month's transfers from your salary account.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }

    policyAt?.let { at ->
        PolicyEditor(
            policies.getOrNull(at),
            onDismiss = { policyAt = null },
            onDelete = { policyAt = null; save { setPolicies(policies.filterIndexed { i, _ -> i != at }) } },
        ) { p ->
            policyAt = null
            save { setPolicies(if (at < 0) policies + p else policies.mapIndexed { i, o -> if (i == at) p else o }) }
        }
    }

    if (editing) {
        val tree = snap?.tree ?: CategoryTree.builtIn
        BudgetEditor(tree.majors, budgets, onDismiss = { editing = false }) { list ->
            editing = false
            scope.launch {
                withContext(Dispatchers.IO) { PlanStore.get(context).setBudgets(list) }
                bump++
            }
        }
    }
}

@Composable
private fun Figure(label: String, paise: Long, modifier: Modifier, onClick: (() -> Unit)?) {
    Card(modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(rupeesRound(paise), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BudgetLine(s: BudgetStatus, advice: Insights.Advice?, onApply: (Long) -> Unit, onClick: () -> Unit) {
    val over = s.leftPaise < 0
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Row {
            Text(s.budget.major, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                if (over) "${rupeesRound(-s.leftPaise)} over" else "${rupeesRound(s.leftPaise)} left",
                style = MaterialTheme.typography.bodyMedium,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        LinearProgressIndicator(
            progress = { if (s.budgetPaise <= 0) 1f else (s.spentPaise.toFloat() / s.budgetPaise).coerceIn(0f, 1f) },
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        Text(
            "${rupeesRound(s.spentPaise)} of ${rupeesRound(s.budgetPaise)}" +
                if (s.budget.yearly) " so far this year (${rupeesRound(s.budget.perMonthPaise)} a month, unspent carries forward)" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (advice != null) {
            val warn = advice.signal in setOf(Insights.Signal.CONTROL, Insights.Signal.SPIKE, Insights.Signal.RAISE)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${advice.text} · ${advice.detail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                advice.suggestPaise?.let { v -> TextButton(onClick = { onApply(v) }) { Text("Apply") } }
            }
        }
    }
}

/** This month's spends in monthly-budgeted groups, day by day, against an even line to the budget. */
@Composable
private fun PaceCard(p: Insights.Pace) {
    val ink = MaterialTheme.colorScheme.primary
    val even = MaterialTheme.colorScheme.outline
    val over = p.projectedPaise > p.budgetPaise
    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("${rupeesRound(p.spentPaise)} in ${p.day} day${if (p.day > 1) "s" else ""}", style = MaterialTheme.typography.titleMedium)
            Text(
                "On pace for ${rupeesRound(p.projectedPaise)} by month end, against ${rupeesRound(p.budgetPaise)} budgeted",
                style = MaterialTheme.typography.bodySmall,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Canvas(Modifier.fillMaxWidth().height(72.dp).padding(top = 8.dp)) {
                val top = maxOf(p.budgetPaise, p.projectedPaise, 1L).toFloat()
                fun x(day: Int) = size.width * day / p.days
                fun y(v: Long) = size.height * (1 - v / top)
                drawLine(even, Offset(0f, size.height), Offset(size.width, y(p.budgetPaise)), strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                val path = Path().apply {
                    moveTo(0f, size.height)
                    p.cumulative.forEachIndexed { i, v -> lineTo(x(i + 1), y(v)) }
                }
                drawPath(path, ink, style = Stroke(width = 4f))
            }
            Text("Dashed line: an even spend to the budget.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val MONTHS = java.time.Month.entries.map { it.getDisplayName(java.time.format.TextStyle.SHORT, IN) }

@Composable
private fun PolicyEditor(current: Insights.Policy?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Insights.Policy) -> Unit) {
    var name by remember { mutableStateOf(current?.name.orEmpty()) }
    var amount by remember { mutableStateOf(current?.let { typedRupees(it.premiumPaise) }.orEmpty()) }
    var due by remember { mutableIntStateOf(current?.dueMonth ?: YearMonth.now().monthValue) }
    val paise = parseRupees(amount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Add policy" else "Policy") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Health insurance") }, singleLine = true)
                OutlinedTextField(
                    amount, { amount = it }, label = { Text("Yearly premium") }, prefix = { Text("₹") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text("Due month", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MONTHS.forEachIndexed { i, m -> FilterChip(selected = due == i + 1, onClick = { due = i + 1 }, label = { Text(m) }) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && paise != null && paise > 0, onClick = { onSave(Insights.Policy(name.trim(), paise!!, due)) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

private val NAME_W = 150.dp
private val CELL_W = 84.dp
private val CELL_H = 40.dp
private val SHORT = DateTimeFormatter.ofPattern("MMM yy", IN)

/**
 * Groups down the side, months across (newest first), a total column and row. The name column stays put
 * while the numbers scroll sideways. [onOpen] gets the line (null for the total row) and month (null for
 * the total column).
 */
@Composable
private fun SpendMatrix(groups: List<Dashboard.Group>, months: List<YearMonth>, onOpen: (Dashboard.Line?, YearMonth?) -> Unit) {
    val expanded = remember { mutableStateListOf<String>() }
    val lines = groups.flatMap { g -> listOf(g.line) + if (g.line.major in expanded) g.minors else emptyList() }
    val scroll = rememberScrollState()
    Row {
        Column(Modifier.width(NAME_W)) {
            Cell("Category", bold = true, alignEnd = false)
            lines.forEach { l ->
                val isGroup = l.minor == null
                val canOpen = isGroup && groups.first { it.line.major == l.major }.minors.isNotEmpty()
                val label = when {
                    !isGroup -> "   " + l.minor
                    canOpen -> (if (l.major in expanded) "▾ " else "▸ ") + l.major
                    else -> l.major
                }
                Cell(label, bold = isGroup, alignEnd = false, onClick = if (canOpen) { { if (!expanded.remove(l.major)) expanded.add(l.major) } } else null)
            }
            Cell("Total", bold = true, alignEnd = false)
        }
        Column(Modifier.horizontalScroll(scroll)) {
            Row { months.forEach { Cell(it.format(SHORT), bold = true) }; Cell("Total", bold = true) }
            lines.forEach { l ->
                Row {
                    months.forEach { m -> Cell(amount(l.at(m)), bold = l.minor == null) { onOpen(l, m) } }
                    Cell(amount(l.total(months)), bold = true) { onOpen(l, null) }
                }
            }
            Row {
                months.forEach { m -> Cell(amount(groups.sumOf { it.line.at(m) }), bold = true) { onOpen(null, m) } }
                Cell(amount(groups.sumOf { it.line.total(months) }), bold = true) { onOpen(null, null) }
            }
        }
    }
    HorizontalDivider()
}

private fun amount(paise: Long): String = if (paise == 0L) "–" else rupeesRound(paise)

@Composable
private fun Cell(text: String, bold: Boolean = false, alignEnd: Boolean = true, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.width(if (alignEnd) CELL_W else NAME_W).height(CELL_H)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp),
        contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One amount per group; Yearly spreads it over 12 months and carries the unspent part forward. */
@Composable
private fun BudgetEditor(majors: List<String>, current: List<Budget>, onDismiss: () -> Unit, onSave: (List<Budget>) -> Unit) {
    val amounts = remember { mutableStateMapOf<String, String>().apply { current.forEach { put(it.major, typedRupees(it.paise)) } } }
    val yearly = remember { mutableStateMapOf<String, Boolean>().apply { current.forEach { put(it.major, it.yearly) } } }
    // Budgets for groups no longer in the tree are kept so nothing set is lost.
    val names = majors + current.map { it.major }.filter { m -> majors.none { it.equals(m, ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Budgets") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Leave a group empty for no budget.", style = MaterialTheme.typography.bodySmall)
                names.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedTextField(
                            value = amounts[m].orEmpty(),
                            onValueChange = { amounts[m] = it },
                            label = { Text(m, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            prefix = { Text("₹") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = yearly[m] == true,
                            onClick = { yearly[m] = yearly[m] != true },
                            label = { Text(if (yearly[m] == true) "Yearly" else "Monthly") },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(names.mapNotNull { m -> parseRupees(amounts[m].orEmpty())?.takeIf { it > 0 }?.let { Budget(m, it, yearly[m] == true) } })
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
