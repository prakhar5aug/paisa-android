package app.paisa.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paisa.CrashLog
import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import app.paisa.sms.CatchUpWorker
import app.paisa.sms.InboxScanner
import app.paisa.sms.Ledger
import app.paisa.sms.LedgerRow
import app.paisa.sms.LedgerSnapshot
import app.paisa.sms.RawSms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private val IN = Locale.Builder().setLanguage("en").setRegion("IN").build()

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
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { scanInbox() }) { Text("Scan inbox") }
            FilterChip(
                selected = showReview,
                onClick = { showReview = !showReview },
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
            TxnList(snap.rows)
        }
    }
}

@Composable
private fun MonthSummary(rows: List<LedgerRow>) {
    val today = LocalDate.now()
    val (out, inn) = Ledger.monthTotals(rows, today.year, today.monthValue)
    Text(
        "${today.format(DateTimeFormatter.ofPattern("MMMM", IN))}: ${rupees(out)} out · ${rupees(inn)} in",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        "Includes moves between your own accounts until transfer matching arrives. Card bill payments are left out.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TxnList(rows: List<LedgerRow>) {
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
            item(key = row.rawId) { TxnRow(row.txn) }
        }
    }
}

@Composable
private fun TxnRow(t: SmsTxn) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
        }
        val credit = t.direction == Direction.CREDIT
        Text(
            (if (credit) "+" else "−") + rupees(t.amountPaise),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (credit) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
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

private fun accountLabel(t: SmsTxn): String {
    val kind = when (t.instrument) {
        Instrument.ACCOUNT -> "account"
        Instrument.CREDIT_CARD -> "card"
        Instrument.PREPAID_CARD -> "prepaid card"
        Instrument.FASTAG -> "FASTag"
        Instrument.DEPOSIT -> "FD"
    }
    val bank = t.bank.lowercase().replaceFirstChar { it.uppercase() }.let { if (it.length <= 4) it.uppercase() else it }
    return "$bank $kind" + (t.last4?.let { " ··$it" } ?: "")
}

private fun rupees(paise: Long): String {
    val f = NumberFormat.getCurrencyInstance(IN)
    f.maximumFractionDigits = if (paise % 100 == 0L) 0 else 2
    return f.format(paise / 100.0)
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
