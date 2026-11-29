package app.paisa.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paisa.CrashLog
import app.paisa.parser.Direction
import app.paisa.budget.Categories
import app.paisa.budget.RowKind
import app.paisa.sms.CatchUpWorker
import app.paisa.sms.InboxScanner
import app.paisa.sms.Ledger
import app.paisa.sms.LedgerRow
import app.paisa.sms.LedgerSnapshot
import app.paisa.sms.RawSms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date

/** Ledger tab: transactions read from bank and card SMS, plus the SMS it couldn't read yet. */
@Composable
fun LedgerScreen() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(InboxScanner.hasPermission(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var askedOnce by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showReview by remember { mutableStateOf(false) }
    var onlyUncategorised by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LedgerRow?>(null) }
    val scope = rememberCoroutineScope()

    fun scanInbox() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    CatchUpWorker.schedule(context)
                    InboxScanner.scan(context, full = true)
                }
            }
            result.onSuccess { message = "Found $it new SMS in your inbox"; error = null }
                .onFailure { CrashLog.record(context, it); error = "Scan failed: ${it.javaClass.simpleName}: ${it.message}" }
            refresh++
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedOnce = true
        granted = InboxScanner.hasPermission(context)
        if (granted) scanInbox()
    }

    LifecycleResumeEffect(Unit) {
        granted = InboxScanner.hasPermission(context)
        refresh++
        onPauseOrDispose { }
    }

    if (!granted) {
        Disclosure(
            askedOnce = askedOnce,
            error = error,
            onAllow = {
                runCatching { launcher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)) }
                    .onFailure { CrashLog.record(context, it); askedOnce = true; error = "${it.javaClass.simpleName}: ${it.message}" }
            },
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
        return
    }

    var snapshot by remember { mutableStateOf<LedgerSnapshot?>(null) }
    LaunchedEffect(refresh) {
        snapshot = withContext(Dispatchers.IO) {
            runCatching { Ledger.build(context) }
                .onFailure { CrashLog.record(context, it); error = "Could not build the ledger: ${it.message}" }
                .getOrNull()
        }
    }
    val snap = snapshot

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Ledger", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        if (snap != null) MonthSummary(snap.rows)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
        Row(
            Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { scanInbox() }) { Text("Scan") }
            val needs = snap?.rows?.count { it.c.kind == RowKind.SPEND && it.c.category == null } ?: 0
            FilterChip(
                selected = onlyUncategorised,
                onClick = { onlyUncategorised = !onlyUncategorised; showReview = false },
                label = { Text("Needs category ($needs)") },
            )
            FilterChip(
                selected = showReview,
                onClick = { showReview = !showReview; onlyUncategorised = false },
                label = { Text("Couldn't read (${snap?.unrecognised?.size ?: 0})") },
            )
        }
        if (snap == null) {
            Text("Reading your SMS…", style = MaterialTheme.typography.bodyMedium)
        } else if (showReview) {
            ReviewList(snap.unrecognised)
        } else if (snap.rows.isEmpty()) {
            Text(
                "No transactions yet. New bank and card SMS will appear here as they arrive.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "${snap.rows.size} transactions · ${snap.duplicateCount} duplicate SMS merged · ${snap.ignoredCount} non-transaction SMS skipped",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val shown = if (onlyUncategorised) snap.rows.filter { it.c.kind == RowKind.SPEND && it.c.category == null } else snap.rows
            CompositionLocalProvider(LocalBills provides snap.bills) {
                TxnList(shown) { editing = it }
            }
        }
    }
    val e = editing
    if (e != null && snap != null) {
        RowEditor(e, snap, onDismiss = { editing = null }, onSaved = { editing = null; refresh++ })
    }
}

internal val LocalBills = staticCompositionLocalOf<List<app.paisa.budget.YearlyBill>> { emptyList() }

@Composable
private fun MonthSummary(rows: List<LedgerRow>) {
    val today = LocalDate.now()
    val mine = rows.filter { it.txn.date.year == today.year && it.txn.date.monthValue == today.monthValue }
    val spent = mine.filter { it.c.kind == RowKind.SPEND }.sumOf { it.c.budgetPaise }
    val moved = mine.filter { it.c.kind == RowKind.TRANSFER && it.txn.direction == Direction.DEBIT }.sumOf { it.txn.amountPaise }
    val inn = mine.filter { it.c.kind == RowKind.MONEY_IN }.sumOf { it.txn.amountPaise }
    Text(
        "${today.format(DateTimeFormatter.ofPattern("MMMM", IN))}: ${rupees(spent)} spent",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        "${rupees(moved)} moved between your own accounts and card bills, left out · ${rupees(inn)} came in",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TxnList(rows: List<LedgerRow>, onTap: (LedgerRow) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth()) {
        var lastDate: LocalDate? = null
        rows.forEach { row ->
            if (row.txn.date != lastDate) {
                val d = row.txn.date
                item(key = "h-$d-${row.rawId}") {
                    Text(
                        d.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", IN)),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                lastDate = d
            }
            item(key = row.rawId) { TxnRow(row, onTap) }
        }
    }
}

/** What a row counts as, in a few words. */
internal fun rowTag(row: LedgerRow, bills: List<app.paisa.budget.YearlyBill>): String = when (row.c.kind) {
    RowKind.TRANSFER -> "Transfer" + (row.c.reason?.let { " · $it" } ?: "")
    RowKind.MONEY_IN -> "Money in"
    RowKind.IGNORED -> "Left out"
    RowKind.SPEND -> {
        val cat = row.c.category
        val bill = Categories.billId(cat)?.let { id -> bills.firstOrNull { it.id == id } }
        when {
            bill != null -> "Yearly: ${bill.name}"
            cat == null -> "Needs a category"
            else -> cat
        } + if (row.c.reason == "Refund") " · refund" else ""
    }
}

@Composable
private fun TxnRow(row: LedgerRow, onTap: (LedgerRow) -> Unit) {
    val t = row.txn
    val dim = row.c.kind == RowKind.TRANSFER || row.c.kind == RowKind.IGNORED
    Row(
        Modifier.fillMaxWidth().clickable { onTap(row) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                t.counterparty ?: t.channel ?: "Transaction",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                accountLabel(t) + (t.channel?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val tag = rowTag(row, LocalBills.current)
            Text(
                tag,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    row.c.kind == RowKind.SPEND && row.c.category == null -> MaterialTheme.colorScheme.error
                    dim -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val credit = t.direction == Direction.CREDIT
        Text(
            (if (credit) "+" else "−") + rupees(t.amountPaise),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            textDecoration = if (dim) TextDecoration.LineThrough else null,
            color = when {
                dim -> MaterialTheme.colorScheme.onSurfaceVariant
                credit -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
    HorizontalDivider()
}

@Composable
private fun ReviewList(items: List<RawSms>) {
    if (items.isEmpty()) {
        Text("Every bank SMS was read. Nothing to review.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    val context = LocalContext.current
    Column {
        Text(
            "These came from your banks but the app doesn't know their format yet. Share them so a parser can be added.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = { share(context, items) }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Share these SMS") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.rawId }) { sms ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${sms.sender} · ${format(sms.receivedAt)}", style = MaterialTheme.typography.labelMedium)
                        Text(sms.body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Disclosure(askedOnce: Boolean, error: String?, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Let Paisa read bank SMS", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Paisa keeps only SMS from banks and card issuers that mention an amount, such as debits, " +
                "credits and card spends. OTPs, offers and personal messages are ignored and never saved. " +
                "Kept messages stay on this phone.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        Button(onClick = onAllow, modifier = Modifier.padding(top = 24.dp)) { Text("Allow SMS access") }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        if (askedOnce) {
            Text(
                "If Android blocked the request: open App info, tap the three-dot menu, choose " +
                    "\"Allow restricted settings\", then come back and tap Allow again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.padding(top = 8.dp)) { Text("Open App info") }
        }
    }
}

private fun format(millis: Long): String = SimpleDateFormat("d MMM yyyy, h:mm a", IN).format(Date(millis))

private fun share(context: Context, rows: List<RawSms>) {
    val text = rows.sortedBy { it.receivedAt }.joinToString("\n\n") { "${it.sender} | ${format(it.receivedAt)}\n${it.body}" }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Paisa SMS to review")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Share SMS"))
}
