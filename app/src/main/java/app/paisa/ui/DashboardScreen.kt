package app.paisa.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import app.paisa.budget.Bucket
import app.paisa.budget.Budget
import app.paisa.budget.Split
import app.paisa.budget.BudgetStatus
import app.paisa.budget.CategoryTree
import app.paisa.budget.Dashboard
import app.paisa.budget.Insights
import app.paisa.data.PlanStore
import app.paisa.data.budgetsSet
import app.paisa.data.bucketLabels
import app.paisa.data.linePresets
import app.paisa.data.lockedLines
import app.paisa.data.partnerIncome
import app.paisa.data.planIncome
import app.paisa.data.rentalIncome
import app.paisa.data.setBucketLabels
import app.paisa.data.setLinePresets
import app.paisa.data.setLockedLines
import app.paisa.data.setPartnerIncome
import app.paisa.data.setPlanIncome
import app.paisa.data.setRentalIncome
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
    var saved by remember { mutableStateOf<List<Budget>>(emptyList()) }
    var budgetsSet by remember { mutableStateOf(true) }
    var planIncome by remember { mutableStateOf<Long?>(null) }
    var partner by remember { mutableStateOf(0L) }
    var rental by remember { mutableStateOf(0L) }
    var labels by remember { mutableStateOf(Bucket.entries.associateWith { it.label }) }
    var linePresets by remember { mutableStateOf(Split.PRESETS) }
    var locked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fillNote by remember { mutableStateOf<String?>(null) }
    var planSettings by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var policies by remember { mutableStateOf<List<Insights.Policy>>(emptyList()) }
    var sens by remember { mutableStateOf(Insights.Sensitivity.NORMAL) }
    var salaryEarly by remember { mutableStateOf(true) }
    LaunchedEffect(bump) {
        withContext(Dispatchers.IO) {
            val plan = PlanStore.get(context)
            saved = plan.budgets(); budgetsSet = plan.budgetsSet()
            planIncome = plan.planIncome(); partner = plan.partnerIncome(); rental = plan.rentalIncome()
            labels = plan.bucketLabels(); linePresets = plan.linePresets(); locked = plan.lockedLines()
            policies = plan.policies(); sens = plan.sensitivity(); salaryEarly = plan.salaryEarly()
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

    var showTable by remember { mutableStateOf(false) }
    val openGroups = remember { mutableStateListOf<String>() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Dashboard", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { month = month.minusMonths(1) }) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Earlier month")
            }
            Text(month.format(SHORT), style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < thisMonth) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Later month")
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (snap == null) {
            Text("Reading your SMS…", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val rows = snap.rows.map { it.c }
        val io = Dashboard.inOut(rows, month, salaryEarly)
        // The 50-30-20 plan. Until budgets are saved once, they are its presets, so trends show from day one.
        val plan = PlanView(rows, snap.tree, linePresets, planIncome, salaryEarly)
        val budgets = if (budgetsSet) saved else plan.fill(emptyList()).budgets
        /** Fill the rest: hand-set lines and lines without a preset stay as they are. */
        fun fillRest() {
            val keep = budgets.filter { b -> !plan.hasPreset(b.major) || (budgetsSet && b.major in locked) }
            val f = plan.fill(keep)
            fillNote = "Filled the rest from ${rupeesRound(plan.incomePaise)} a month." + fillOutcome(f, labels)
            save { setBudgets(f.budgets); setLockedLines(keep.map { it.major }.toSet()) }
        }

        // Hero: what went out this month, with money in and what is left beside it.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { open(monthRange(month), CategoryFilter.Spends) }.padding(vertical = 16.dp)) {
            Text("Spent in ${month.month.getDisplayName(java.time.format.TextStyle.FULL, IN)}", style = MaterialTheme.typography.bodyMedium, color = muted())
            Text(rupeesRound(io.outPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { open(monthRange(month), CategoryFilter.MoneyIn) }.padding(vertical = 4.dp)) {
                Text("Money in", style = MaterialTheme.typography.bodySmall, color = muted())
                Text(rupeesRound(io.inPaise), style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("Left over", style = MaterialTheme.typography.bodySmall, color = muted())
                Text(
                    rupeesRound(io.netPaise), style = MaterialTheme.typography.titleMedium,
                    color = if (io.netPaise < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // Six months of spending; tap a bar to look at that month.
        val six = Dashboard.months(month, 6).reversed()
        Spacer(Modifier.height(24.dp))
        MonthBars(six.map { it.format(MON) }, six.map { Dashboard.inOut(rows, it, salaryEarly).outPaise }, six.indexOf(month)) { i ->
            if (six[i] <= thisMonth) month = six[i]
        }

        if (month == thisMonth) Insights.pace(rows, budgets, LocalDate.now())?.let { PaceCard(it) }

        // Budgets: one bar each; a signal shows only when something needs attention.
        SectionTitle("Budgets", if (budgets.isEmpty()) "Set budgets" else "Edit") { editing = true }
        val statuses = Dashboard.budgets(rows, budgets, month)
        if (statuses.isEmpty()) Hint("Set a monthly amount for each group, or a yearly one for bills like insurance.")
        PlanCard(
            plan, budgets, rows, labels, month, measuredPaise = Dashboard.salaryIn(rows, month, salaryEarly) + partner + rental,
            partnerPaise = partner, rentalPaise = rental, spentPaise = io.outPaise, starter = !budgetsSet, note = fillNote,
            onFill = { fillRest() }, onReset = { confirmReset = true }, onSettings = { planSettings = true },
        )
        val first = rows.minOfOrNull { YearMonth.from(it.txn.date) } ?: month
        val from = maxOf(first, month.minusMonths(11))
        statuses.forEach { s ->
            val advice = if (s.budget.yearly || month < first) null else
                Insights.advise(Insights.history(rows, s.budget.major, from, month, budgets.map { it.major }), s.budget.paise, sens)
            BudgetLine(
                s, advice, locked = budgetsSet && s.budget.major in locked,
                onApply = { v -> save { setBudgets(budgets.map { if (it == s.budget) it.copy(paise = v) else it }); setLockedLines(locked + s.budget.major) } },
            ) {
                val filter = if (CategoryTree.SEP.trim() in s.budget.major) CategoryFilter.Minor(s.budget.major) else CategoryFilter.Major(s.budget.major)
                open(if (s.budget.yearly) DateRange.Custom(month.withMonth(1).atDay(1), month.atEndOfMonth()) else monthRange(month), filter)
            }
        }

        // Where it went this month: groups as bars, tap to see their categories.
        SectionTitle("Where it went", if (showTable) "Hide table" else "6-month table") { showTable = !showTable }
        val months = Dashboard.months(month, 6)
        val groups = Dashboard.matrix(rows, months, snap.tree)
        val thisMonthGroups = groups.filter { it.line.at(month) != 0L }.sortedByDescending { it.line.at(month) }
        if (thisMonthGroups.isEmpty()) Hint("No spends in ${monthLabel(month)}.")
        val top = thisMonthGroups.maxOfOrNull { it.line.at(month) } ?: 1
        thisMonthGroups.forEach { g ->
            val major = g.line.major
            val isOpen = major in openGroups
            BarRow(
                (if (g.minors.isNotEmpty()) (if (isOpen) "▾ " else "▸ ") else "") + major, rupeesRound(g.line.at(month)), g.line.at(month), top,
                color = if (major == Dashboard.NOT_SORTED) muted() else MaterialTheme.colorScheme.primary,
            ) {
                when {
                    major == Dashboard.NOT_SORTED -> open(monthRange(month), CategoryFilter.Needs)
                    g.minors.isEmpty() -> open(monthRange(month), CategoryFilter.Major(major))
                    isOpen -> openGroups.remove(major)
                    else -> openGroups.add(major)
                }
            }
            if (isOpen) {
                g.minors.filter { it.at(month) != 0L }.sortedByDescending { it.at(month) }.forEach { m ->
                    BarRow(m.minor.orEmpty(), rupeesRound(m.at(month)), m.at(month), top, sub = true) { open(monthRange(month), CategoryFilter.Minor(m.path)) }
                }
            }
        }
        if (showTable && groups.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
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

        // Top payees: where the money went, by name.
        val payees = Insights.payees(rows, month)
        if (payees.isNotEmpty()) {
            SectionTitle("Top payees")
            val biggest = payees.first().paise
            payees.forEach { p ->
                BarRow("${p.name} · ${p.count}×", rupeesRound(p.paise), p.paise, biggest)
            }
        }

        // Yearly policies: how full each one's pot is.
        SectionTitle("Yearly policies", "Add") { policyAt = -1 }
        if (policies.isEmpty()) Hint("Add yearly payments like insurance to see when each is due and what to keep aside.")
        val today = LocalDate.now()
        policies.withIndex().sortedBy { Insights.nextDue(it.value, today) }.forEach { (i, p) ->
            val aside = Insights.setAside(p, today)
            BarRow(
                "${p.name} · due ${Insights.nextDue(p, today).format(MON)}", "${rupeesRound(aside)} of ${rupeesRound(p.premiumPaise)}",
                aside, p.premiumPaise, color = MaterialTheme.colorScheme.tertiary,
            ) { policyAt = i }
        }
        if (policies.isNotEmpty()) Hint("Keep aside ${rupeesRound(policies.sumOf { it.premiumPaise } / 12)} a month for these.")

        // Accounts: in and out of each, on one scale.
        SectionTitle("By account")
        val accounts = Insights.accounts(rows, month).filter { it.inPaise > 0 || it.outPaise > 0 }
        if (accounts.isEmpty()) Hint("Nothing moved in ${monthLabel(month)}.")
        val most = accounts.maxOfOrNull { maxOf(it.inPaise, it.outPaise) } ?: 1
        accounts.forEach { a ->
            Column(Modifier.padding(vertical = 8.dp)) {
                Row {
                    Text(a.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("+${rupeesRound(a.inPaise)}  −${rupeesRound(a.outPaise)}", style = MaterialTheme.typography.bodySmall, color = muted())
                }
                Spacer(Modifier.height(4.dp))
                Track(a.inPaise, most, color = MaterialTheme.colorScheme.tertiary, height = 4)
                Spacer(Modifier.height(2.dp))
                Track(a.outPaise, most, color = MaterialTheme.colorScheme.primary, height = 4)
            }
        }

        // Settings for this tab, out of the way at the bottom.
        SectionTitle("Options")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Count late-month salary in the next month", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Switch(checked = salaryEarly, onCheckedChange = { on -> salaryEarly = on; save { setSalaryEarly(on) } })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Budget signals", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Insights.Sensitivity.entries.forEach { o ->
                FilterChip(selected = sens == o, onClick = { sens = o; save { setSensitivity(o) } }, label = { Text(o.label) })
            }
        }
        Hint("Transfers between your accounts, card bills, pass-through money and repayments never count as money in or out.")
        Spacer(Modifier.height(24.dp))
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
        val plan = PlanView(snap?.rows.orEmpty().map { it.c }, tree, linePresets, planIncome, salaryEarly)
        val current = if (budgetsSet) saved else plan.fill(emptyList()).budgets
        BudgetEditor(tree.majors + plan.rent, current, if (budgetsSet) locked else emptySet(), onDismiss = { editing = false }) { list, lockedNow ->
            editing = false
            save { setBudgets(list); setLockedLines(lockedNow) }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset all budgets?") },
            text = { Text("Every budget line, including the ones you set yourself, goes back to its 50-30-20 share of your planned income.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    val plan = PlanView(snap?.rows.orEmpty().map { it.c }, snap?.tree ?: CategoryTree.builtIn, linePresets, planIncome, salaryEarly)
                    val current = if (budgetsSet) saved else plan.fill(emptyList()).budgets
                    val f = plan.fill(current.filter { !plan.hasPreset(it.major) })
                    fillNote = "All budgets reset from ${rupeesRound(plan.incomePaise)} a month." + fillOutcome(f, labels)
                    save { setBudgets(f.budgets); setLockedLines(emptySet()) }
                }) { Text("Reset all") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
    if (planSettings) {
        val tree = snap?.tree ?: CategoryTree.builtIn
        PlanSettings(
            planIncome, Dashboard.latestSalary(snap?.rows.orEmpty().map { it.c }, salaryEarly), partner, rental, labels, linePresets,
            lineName = { lineLabel(resolveLine(tree, it)) },
            onDismiss = { planSettings = false },
        ) { income, p, r, l, presets ->
            planSettings = false
            save { setPlanIncome(income); setPartnerIncome(p); setRentalIncome(r); setBucketLabels(l); setLinePresets(presets.takeIf { it != Split.PRESETS }) }
        }
    }
}

@Composable
private fun BudgetLine(s: BudgetStatus, advice: Insights.Advice?, locked: Boolean, onApply: (Long) -> Unit, onClick: () -> Unit) {
    val over = s.leftPaise < 0
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (locked) "🔒 " else "") + lineLabel(s.budget.major), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                if (over) "${rupeesRound(-s.leftPaise)} over" else "${rupeesRound(s.leftPaise)} left",
                style = MaterialTheme.typography.bodyMedium,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(4.dp))
        Track(s.spentPaise, s.budgetPaise)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${rupeesRound(s.spentPaise)} of ${rupeesRound(s.budgetPaise)}" + if (s.budget.yearly) " this year · ${rupeesRound(s.budget.perMonthPaise)}/month" else "",
                style = MaterialTheme.typography.bodySmall, color = muted(), modifier = Modifier.weight(1f),
            )
            // Quiet unless something needs a look.
            if (advice != null && advice.signal !in setOf(Insights.Signal.ON_TRACK, Insights.Signal.LEARNING, Insights.Signal.NO_BUDGET)) {
                val warn = advice.signal in setOf(Insights.Signal.CONTROL, Insights.Signal.SPIKE, Insights.Signal.RAISE)
                Signal(advice.text, if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            }
        }
        advice?.suggestPaise?.let { v ->
            Text(
                "Apply", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onApply(v) }.padding(vertical = 8.dp),
            )
        }
    }
}

/** This month's spends in monthly-budgeted groups, day by day, against an even line to the budget. */
@Composable
private fun PaceCard(p: Insights.Pace) {
    val ink = MaterialTheme.colorScheme.primary
    val even = MaterialTheme.colorScheme.outlineVariant
    val over = p.projectedPaise > p.budgetPaise
    Column(Modifier.fillMaxWidth().padding(top = 24.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pace", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Signal(
                "${rupeesRound(p.projectedPaise)} by month end",
                if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(64.dp).padding(top = 8.dp)) {
            val top = maxOf(p.budgetPaise, p.projectedPaise, 1L).toFloat()
            fun x(day: Int) = size.width * day / p.days
            fun y(v: Long) = size.height * (1 - v / top)
            drawLine(even, Offset(0f, size.height), Offset(size.width, y(p.budgetPaise)), strokeWidth = 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            val path = Path().apply {
                moveTo(0f, size.height)
                p.cumulative.forEachIndexed { i, v -> lineTo(x(i + 1), y(v)) }
            }
            drawPath(path, ink, style = Stroke(width = 5f))
        }
        Text(
            "${rupeesRound(p.spentPaise)} so far · budget ${rupeesRound(p.budgetPaise)} (dashed)",
            style = MaterialTheme.typography.bodySmall, color = muted(), modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            when {
                p.perDayPaise < 0 -> "Budget used up: ${rupeesRound(p.spentPaise - p.budgetPaise)} over"
                p.daysLeft == 1 -> "Safe to spend today: ${rupeesRound(p.perDayPaise)}"
                else -> "Safe to spend: ${rupeesRound(p.perDayPaise)} a day for the ${p.daysLeft} days left"
            },
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
            color = if (p.perDayPaise >= 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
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
private val MON = DateTimeFormatter.ofPattern("MMM", IN)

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
private fun BudgetEditor(majors: List<String>, current: List<Budget>, locked: Set<String>, onDismiss: () -> Unit, onSave: (List<Budget>, Set<String>) -> Unit) {
    val amounts = remember { mutableStateMapOf<String, String>().apply { current.forEach { put(it.major, typedRupees(it.paise)) } } }
    val yearly = remember { mutableStateMapOf<String, Boolean>().apply { current.forEach { put(it.major, it.yearly) } } }
    // A line typed here is locked: Fill the rest leaves it alone. Tap the lock to let the plan fill it again.
    val locks = remember { mutableStateMapOf<String, Boolean>().apply { locked.forEach { put(it, true) } } }
    // Budgets for groups no longer in the tree are kept so nothing set is lost.
    val names = majors + current.map { it.major }.filter { m -> majors.none { it.equals(m, ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Budgets") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Leave a group empty for no budget. 🔒 marks a budget you set: Fill the rest keeps it.", style = MaterialTheme.typography.bodySmall)
                names.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedTextField(
                            value = amounts[m].orEmpty(),
                            onValueChange = { amounts[m] = it; locks[m] = true },
                            label = { Text(lineLabel(m), maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        FilterChip(
                            selected = locks[m] == true,
                            onClick = { locks[m] = locks[m] != true },
                            label = { Text("🔒") },
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val list = names.mapNotNull { m -> parseRupees(amounts[m].orEmpty())?.takeIf { it > 0 }?.let { Budget(m, it, yearly[m] == true) } }
                onSave(list, list.map { it.major }.filter { locks[it] == true }.toSet())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
