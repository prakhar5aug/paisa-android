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
import app.paisa.data.PlanStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Money in and out for a month, budgets, and spends by category over the last six months. */
@Composable
fun DashboardScreen(onOpenLedger: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bump by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val snap = rememberSnapshot(bump) { error = it }
    var budgets by remember { mutableStateOf<List<Budget>>(emptyList()) }
    LaunchedEffect(bump) { budgets = withContext(Dispatchers.IO) { PlanStore.get(context).budgets() } }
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

        val io = Dashboard.inOut(rows, month)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure("Money in", io.inPaise, Modifier.weight(1f)) { open(monthRange(month), CategoryFilter.MoneyIn) }
            Figure("Money out", io.outPaise, Modifier.weight(1f)) { open(monthRange(month), CategoryFilter.Spends) }
            Figure("Difference", io.netPaise, Modifier.weight(1f), onClick = null)
        }
        Text(
            "Moves between your accounts, card bills, pass-through money and repayments count on neither side.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )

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
        statuses.forEach { s -> BudgetLine(s) { open(if (s.budget.yearly) DateRange.Custom(month.withMonth(1).atDay(1), month.atEndOfMonth()) else monthRange(month), CategoryFilter.Major(s.budget.major)) } }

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
private fun BudgetLine(s: BudgetStatus, onClick: () -> Unit) {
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
    }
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
