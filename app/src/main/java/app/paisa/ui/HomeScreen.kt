package app.paisa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.paisa.budget.RowKind
import app.paisa.budget.SignalKind
import app.paisa.parser.Direction
import java.time.YearMonth

/** Home tab: this month at a glance. Every figure comes from the user's own SMS and budget. */
@Composable
fun HomeScreen() {
    var error by remember { mutableStateOf<String?>(null) }
    val snap = rememberSnapshot(0) { error = it }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Home", style = MaterialTheme.typography.headlineSmall)
        if (snap == null) {
            Text(error ?: "Loading…", style = MaterialTheme.typography.bodyMedium)
            return
        }
        val month = YearMonth.now()
        val rows = snap.rows.filter { YearMonth.from(it.txn.date) == month }
        if (snap.rows.isEmpty() && snap.lines.isEmpty()) {
            Text(
                "Nothing here yet. Allow SMS on the Ledger tab and set your monthly budget on the Budget tab; " +
                    "this month's spend against the budget then shows here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
            return
        }
        val bm = snap.budget(month)
        val left = bm.lines.filter { it.budgetPaise > 0 && !it.assumed }.sumOf { it.leftPaise }
        val moved = rows.filter { it.c.kind == RowKind.TRANSFER && it.txn.direction == Direction.DEBIT }
        Text(monthLabel(month), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        Tile("Spent", rupees(bm.spentPaise), if (bm.budgetPaise > 0) "of ${rupeesRound(bm.budgetPaise)} budget" else "Set a budget on the Budget tab")
        if (bm.budgetPaise > 0) {
            Tile(
                if (left >= 0) "Left to spend" else "Over budget",
                rupees(kotlin.math.abs(left)),
                "in expense lines, counting what carried in",
                if (left < 0) Color(0xFFE8553F) else null,
            )
        }
        Tile("Transfers left out", rupees(moved.sumOf { it.txn.amountPaise }), "${moved.size} moves between your accounts and card bills")
        if (bm.billsMonthlyPaise > 0) Tile("Yearly bills, set aside", rupeesRound(bm.billsMonthlyPaise), "a month, in their own funds")
        if (bm.uncategorisedCount > 0) {
            Tile("Needs a category", "${bm.uncategorisedCount}", "spends this month: tap them on the Ledger tab", MaterialTheme.colorScheme.error)
        }
        val flags = bm.lines.filter { it.signal.kind in setOf(SignalKind.CONTROL, SignalKind.RAISE, SignalKind.SPIKE) || (it.budgetPaise > 0 && !it.assumed && it.leftPaise < 0) }
        if (flags.isNotEmpty()) {
            Text("Watch", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            flags.forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(l.category, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (l.leftPaise < 0) "${rupees(-l.leftPaise)} over" else l.signal.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFE8553F),
                    )
                }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, sub: String, color: Color? = null) {
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color ?: MaterialTheme.colorScheme.onSurface)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
