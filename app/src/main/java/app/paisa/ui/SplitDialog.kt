package app.paisa.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.paisa.budget.Share
import app.paisa.budget.Splits
import app.paisa.sms.LedgerRow

/** Split a spend with other people: equal shares, or each person's own amount. */
@Composable
fun SplitDialog(row: LedgerRow, current: List<Share>, onDismiss: () -> Unit, onSave: (List<Share>) -> Unit) {
    val total = row.txn.amountPaise
    val names = remember { mutableStateListOf<String>().apply { addAll(current.map { it.person }); if (isEmpty()) add("") } }
    val amounts = remember { mutableStateListOf<String>().apply { addAll(current.map { typedRupees(it.paise) }); if (isEmpty()) add("") } }
    var equal by remember { mutableStateOf(current.isEmpty() || current.map { it.paise }.distinct().size == 1 && Splits.equal(total, current.map { it.person }) == current) }

    val people = names.map { it.trim() }
    val filled = people.indices.filter { people[it].isNotEmpty() }
    val shares: List<Share>? = if (equal) Splits.equal(total, filled.map { people[it] })
    else filled.map { i -> Share(people[i], parseRupees(amounts[i]) ?: return@map null) }.let { l -> if (l.any { it == null }) null else l.filterNotNull() }
    val mine = shares?.let { Splits.myShare(total, it) }
    val ok = shares != null && shares.isNotEmpty() && mine != null && mine >= 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split ${rupees(total)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.selectable(selected = equal, onClick = { equal = !equal }), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = equal, onCheckedChange = { equal = it })
                    Text("Split equally, me included", style = MaterialTheme.typography.bodyMedium)
                }
                names.indices.forEach { i ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            names[i], { names[i] = it },
                            label = { Text("Name") }, singleLine = true,
                            modifier = Modifier.weight(1f).padding(end = 6.dp),
                        )
                        if (!equal) {
                            OutlinedTextField(
                                amounts[i], { amounts[i] = it },
                                label = { Text("₹") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(0.6f),
                            )
                        }
                    }
                }
                TextButton(onClick = { names.add(""); amounts.add("") }) { Text("Add person") }
                Text(
                    when {
                        mine == null -> "Enter an amount for each person."
                        mine < 0 -> "Shares add up to more than ${rupees(total)}."
                        else -> "Your share: ${rupees(mine)}" + (if (equal && filled.isNotEmpty()) " · each other person ${rupees(shares!!.first().paise)}" else "")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ok || filled.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(shares!!) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (current.isNotEmpty()) TextButton(onClick = { onSave(emptyList()) }) { Text("Remove split") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
