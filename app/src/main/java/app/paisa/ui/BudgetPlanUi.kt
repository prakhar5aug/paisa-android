package app.paisa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.paisa.budget.Bucket
import app.paisa.budget.Budget
import app.paisa.budget.CategoryTree
import app.paisa.budget.Classified
import app.paisa.budget.Dashboard
import app.paisa.budget.RowKind
import app.paisa.budget.Split
import java.time.YearMonth
import kotlin.math.abs

/** A preset line named the way the user's category tree names it. */
internal fun resolveLine(tree: CategoryTree, line: String): String {
    if (CategoryTree.SEP.trim() !in line) return tree.findMajor(line) ?: line
    val m = tree.findMajor(CategoryTree.major(line)) ?: return line
    val mi = tree.minors(m).firstOrNull { it.equals(CategoryTree.minor(line), ignoreCase = true) } ?: return line
    return CategoryTree.path(m, mi)
}

/** How a budget line reads on screen: a minor's own line (Rent) shows just the minor. */
internal fun lineLabel(line: String): String = CategoryTree.minor(line).ifEmpty { line }

/** The 50-30-20 plan worked out for this user: their tree's names, the income it splits, and where housing goes. */
internal class PlanView(rows: List<Classified>, tree: CategoryTree, presets: List<Split.Preset>, typed: Long?, salaryEarly: Boolean) {
    val presets = presets.map { it.copy(line = resolveLine(tree, it.line)) }
    val rent = resolveLine(tree, Split.RENT)
    private val emi = resolveLine(tree, Split.EMI)
    private val salary = Dashboard.latestSalary(rows, salaryEarly)
    val incomePaise: Long = typed ?: salary ?: Dashboard.STARTER_INCOME_PAISE
    val incomeSource: String = when {
        typed != null -> "as you set it"
        salary != null -> "your latest salary"
        else -> "until you set one or a salary SMS arrives"
    }
    /** EMI and Rent share one preset: it goes to whichever had more spent on it in the last 3 months (EMI if neither). */
    private val housing: String = run {
        val since = YearMonth.now().minusMonths(3)
        fun spent(line: String) = rows.filter {
            it.kind == RowKind.SPEND && YearMonth.from(it.txn.date) >= since && it.category?.let { c -> Split.lineOf(c, listOf(emi, rent)) } == line
        }.sumOf { it.budgetPaise }
        if (spent(rent) > spent(emi)) rent else emi
    }
    val buckets: Map<String, Bucket> = this.presets.associate { it.line to it.bucket } + Split.MINOR_BUCKETS.mapKeys { resolveLine(tree, it.key) }
    fun hasPreset(line: String) = presets.any { it.line.equals(line, ignoreCase = true) }
    fun fill(keep: List<Budget>): Split.Fill = Split.fill(incomePaise, presets, keep, housing, setOf(emi, rent))
}

/** What filling had to do to balance, said in a sentence or two (empty when nothing). */
internal fun fillOutcome(f: Split.Fill, labels: Map<Bucket, String>): String = listOfNotNull(
    f.fromSavingsPaise.takeIf { it > 0 }?.let { "${labels[Bucket.WANTS]} had nothing left, so ${rupeesRound(it)} came out of ${labels[Bucket.SAVINGS]}." },
    f.deficitPaise.takeIf { it > 0 }?.let { "Still short by ${rupeesRound(it)} a month." },
    f.unplannedPaise.takeIf { it > 0 }?.let { "${rupeesRound(it)} is left unplanned." },
).joinToString("") { " $it" }

private fun signed(paise: Long) = (if (paise < 0) "−" else "+") + rupeesRound(abs(paise))

/** Planned and spent for needs, wants and savings, income against budget and spend, and the fill buttons. */
@Composable
internal fun PlanCard(
    plan: PlanView, budgets: List<Budget>, rows: List<Classified>, labels: Map<Bucket, String>, month: YearMonth,
    measuredPaise: Long, partnerPaise: Long, rentalPaise: Long, spentPaise: Long, starter: Boolean, note: String?,
    onFill: () -> Unit, onReset: () -> Unit, onSettings: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(c.surfaceContainer).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("50-30-20", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                "Plan settings", style = MaterialTheme.typography.labelLarge, color = c.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSettings).padding(4.dp),
            )
        }
        Text("Planned on ${rupeesRound(plan.incomePaise)} a month, ${plan.incomeSource}", style = MaterialTheme.typography.bodySmall, color = muted())
        Split.buckets(rows, budgets, plan.buckets, month).forEach { b ->
            val pct = if (plan.incomePaise > 0) Math.round(b.plannedPaise * 100.0 / plan.incomePaise) else 0
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(labels[b.bucket] ?: b.bucket.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("$pct% planned · aim ${b.bucket.targetPct}%", style = MaterialTheme.typography.bodySmall, color = if (b.bucket == Bucket.SAVINGS && pct < b.bucket.targetPct || b.bucket != Bucket.SAVINGS && pct > b.bucket.targetPct) c.error else muted())
            }
            Spacer(Modifier.height(4.dp))
            Track(b.spentPaise, b.plannedPaise, color = when (b.bucket) { Bucket.NEEDS -> c.primary; Bucket.WANTS -> c.tertiary; Bucket.SAVINGS -> c.secondary })
            Text("${rupeesRound(b.spentPaise)} spent of ${rupeesRound(b.plannedPaise)}", style = MaterialTheme.typography.bodySmall, color = muted())
        }
        val total = budgets.sumOf { it.perMonthPaise }
        val parts = listOfNotNull("salary", "partner".takeIf { partnerPaise > 0 }, "rent received".takeIf { rentalPaise > 0 }).joinToString(" + ")
        Text("Income in ${monthLabel(month)}: ${rupeesRound(measuredPaise)} ($parts)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        Text("Income − budget ${signed(measuredPaise - total)}", style = MaterialTheme.typography.bodySmall, color = if (measuredPaise < total) c.error else muted())
        Text("Income − spent ${signed(measuredPaise - spentPaise)}", style = MaterialTheme.typography.bodySmall, color = if (measuredPaise < spentPaise) c.error else muted())
        if (starter) Hint("These are starter budgets from the plan. Edit any line to make it yours.")
        note?.let { Hint(it) }
        Row {
            TextButton(onClick = onFill) { Text("Fill the rest") }
            TextButton(onClick = onReset) { Text("Reset all") }
        }
    }
}

/** Planned income, partner and rental income, bucket names, and each line's bucket and share. */
@Composable
internal fun PlanSettings(
    typed: Long?, salary: Long?, partner: Long, rental: Long, labels: Map<Bucket, String>, presets: List<Split.Preset>,
    lineName: (String) -> String, onDismiss: () -> Unit,
    onSave: (Long?, Long?, Long?, Map<Bucket, String>, List<Split.Preset>) -> Unit,
) {
    var income by remember { mutableStateOf(typed?.let { typedRupees(it) }.orEmpty()) }
    var partnerText by remember { mutableStateOf(partner.takeIf { it > 0 }?.let { typedRupees(it) }.orEmpty()) }
    var rentalText by remember { mutableStateOf(rental.takeIf { it > 0 }?.let { typedRupees(it) }.orEmpty()) }
    val names = remember { mutableStateMapOf<Bucket, String>().apply { putAll(labels) } }
    val pcts = remember { mutableStateMapOf<String, String>().apply { presets.forEach { put(it.line, it.pct.toString().removeSuffix(".0")) } } }
    val buckets = remember { mutableStateMapOf<String, Bucket>().apply { presets.forEach { put(it.line, it.bucket) } } }
    var lines by remember { mutableStateOf(presets.map { it.line }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Plan settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Plan on (100%): every budget split comes from this.", style = MaterialTheme.typography.bodySmall)
                MoneyInput(income, { income = it }, "Monthly income to plan on", salary?.let { typedRupees(it) + " (latest salary)" })
                Text("Measured against: salary from SMS, plus these if you have them.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                MoneyInput(partnerText, { partnerText = it }, "Partner's monthly income")
                MoneyInput(rentalText, { rentalText = it }, "Rent you receive each month")
                Text("Bucket names", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                Bucket.entries.forEach { b ->
                    OutlinedTextField(names[b].orEmpty(), { names[b] = it }, label = { Text("${b.label} (aim ${b.targetPct}%)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                Text("Each line's bucket and % of income. Home loan EMI and Rent share one %: it goes to the one you pay.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                lines.forEach { line ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(lineName(line), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        val b = buckets[line] ?: Bucket.NEEDS
                        FilterChip(
                            selected = false, onClick = { buckets[line] = Bucket.entries[(b.ordinal + 1) % Bucket.entries.size] },
                            label = { Text((names[b] ?: b.label).take(7)) },
                        )
                        OutlinedTextField(
                            pcts[line].orEmpty(), { pcts[line] = it }, suffix = { Text("%") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.width(96.dp).padding(start = 4.dp),
                        )
                    }
                }
                TextButton(onClick = {
                    Split.PRESETS.forEach { p -> pcts[p.line] = p.pct.toString().removeSuffix(".0"); buckets[p.line] = p.bucket }
                    lines = Split.PRESETS.map { it.line }
                    Bucket.entries.forEach { names[it] = it.label }
                }) { Text("Back to the built-in plan") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    parseRupees(income), parseRupees(partnerText), parseRupees(rentalText), names.toMap(),
                    lines.map { Split.Preset(it, buckets[it] ?: Bucket.NEEDS, pcts[it]?.trim()?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0) },
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MoneyInput(text: String, onChange: (String) -> Unit, label: String, hint: String? = null) = OutlinedTextField(
    text, onChange, label = { Text(label) }, prefix = { Text("₹") }, singleLine = true,
    placeholder = hint?.let { { Text(it) } },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
)
