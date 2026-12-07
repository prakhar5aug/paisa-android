package app.paisa.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paisa.CrashLog
import app.paisa.parser.Direction
import app.paisa.data.SheetSyncClient
import app.paisa.budget.CategoryTree
import app.paisa.budget.RowKind
import app.paisa.budget.RowNote
import app.paisa.data.PlanStore
import app.paisa.data.SampleMode
import app.paisa.data.setDeleted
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
    var showOwed by remember { mutableStateOf(false) }
    var showHolding by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf<DateRange>(DateRange.ThisMonth) }
    var catFilter by remember { mutableStateOf<CategoryFilter>(CategoryFilter.Any) }
    var editing by remember { mutableStateOf<LedgerRow?>(null) }
    var deleting by remember { mutableStateOf<LedgerRow?>(null) }
    var syncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(LedgerJump.pending) {
        LedgerJump.pending?.let { (r, c) -> range = r; catFilter = c; showReview = false; showOwed = false; showHolding = false }
        LedgerJump.pending = null
    }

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

    /** Accepts the suggested category of a payment to a person. */
    fun confirm(row: LedgerRow) {
        val category = row.c.category ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val plan = PlanStore.get(context)
                    plan.setNote(row.key, RowNote(category, plan.notes()[row.key]?.override))
                }.onFailure { CrashLog.record(context, it) }
            }
            refresh++
        }
    }

    fun showSync(result: Result<SheetSyncClient.Result>) {
            result.onSuccess {
                message = "Synced: ${it.added} added, ${it.updated} updated" +
                    (if (it.removed > 0) ", ${it.removed} removed" else "") +
                    (if (it.fromSheet > 0) ", ${it.fromSheet} categories taken from the sheet" else "") + "."
                error = null
            }.onFailure {
                if (it !is SheetSyncClient.SyncError) CrashLog.record(context, it)
                message = null
                error = if (it is SheetSyncClient.SyncError) it.message else "Sync failed: ${it.javaClass.simpleName}: ${it.message}"
            }
            syncing = false
            refresh++
    }

    // Signed in with Google: get a fresh token (Google may ask again), then write to the user's own sheet.
    val googleSync = rememberGoogleSignIn(
        onGranted = { g ->
            scope.launch { showSync(withContext(Dispatchers.IO) { runCatching { SheetSyncClient.runGoogle(context, g.token) } }) }
        },
        onError = { syncing = false; message = null; error = it },
    )

    fun sync() {
        if (syncing) return
        syncing = true
        message = "Syncing with your Google Sheet…"
        scope.launch {
            val google = withContext(Dispatchers.IO) { runCatching { SheetSyncClient.usesGoogle(context) }.getOrDefault(false) }
            if (google && !SampleMode.active) googleSync()
            else showSync(Result.failure(SheetSyncClient.SyncError(
                if (SampleMode.active) "Sync is off while sample data is shown. Tap Exit at the top to go back to your own data."
                else "Personal Sheet sync is off. Turn it on in Settings to copy your spends to your own Google Sheet.",
            )))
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

    if (!granted && !SampleMode.active) {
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

    val today = LocalDate.now()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ledger", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (!SampleMode.active) OutlinedButton(onClick = { scanInbox() }) { Text("Scan") }
            Button(onClick = { sync() }, enabled = !syncing, modifier = Modifier.padding(start = 8.dp)) { Text(if (syncing) "Syncing…" else "Sync") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
        Row(
            Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RangePicker(range, today) { range = it; showReview = false; showOwed = false; showHolding = false }
            CategoryPicker(catFilter, snap?.tree ?: CategoryTree.builtIn) { catFilter = it; showReview = false; showOwed = false; showHolding = false }
            val needs = snap?.rows?.count { CategoryFilter.Needs.matches(it) } ?: 0
            FilterChip(
                selected = catFilter == CategoryFilter.Needs,
                onClick = { catFilter = if (catFilter == CategoryFilter.Needs) CategoryFilter.Any else CategoryFilter.Needs; showReview = false; showOwed = false; showHolding = false },
                label = { Text("Needs category ($needs)") },
            )
            val toConfirm = snap?.rows?.count { CategoryFilter.ToConfirm.matches(it) } ?: 0
            if (toConfirm > 0 || catFilter == CategoryFilter.ToConfirm) {
                FilterChip(
                    selected = catFilter == CategoryFilter.ToConfirm,
                    onClick = { catFilter = if (catFilter == CategoryFilter.ToConfirm) CategoryFilter.Any else CategoryFilter.ToConfirm; showReview = false; showOwed = false; showHolding = false },
                    label = { Text("To confirm ($toConfirm)") },
                )
            }
            FilterChip(
                selected = showReview,
                onClick = { showReview = !showReview; showOwed = false; showHolding = false },
                label = { Text("Couldn't read (${snap?.unrecognised?.size ?: 0})") },
            )
            if (snap != null && snap.owed.isNotEmpty()) {
                FilterChip(
                    selected = showOwed,
                    onClick = { showOwed = !showOwed; showReview = false; showHolding = false },
                    label = { Text("Owed to you (${rupees(snap.owed.sumOf { it.leftPaise.coerceAtLeast(0) })})") },
                )
            }
            if (snap != null && (showHolding || snap.holdings.any { it.heldPaise > 0 })) {
                FilterChip(
                    selected = showHolding,
                    onClick = { showHolding = !showHolding; showOwed = false; showReview = false },
                    label = { Text("Holding for others (${rupees(snap.holdings.sumOf { it.heldPaise })})") },
                )
            }
        }
        if (snap == null) {
            Text("Organising your bank alerts on this phone… No internet used.", style = MaterialTheme.typography.bodyMedium)
        } else if (showReview) {
            ReviewList(snap.unrecognised)
        } else if (showHolding) {
            HoldingList(snap, onChanged = { refresh++ }, onOpen = { editing = it })
        } else if (showOwed) {
            OwedList(snap, onChanged = { refresh++ }, onOpen = { editing = it })
        } else if (snap.rows.isEmpty()) {
            Text(
                "No transactions yet. New bank and card SMS will appear here as they arrive.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val shown = snap.rows.filtered(range, catFilter, today)
            Summary(shown)
            if (shown.isEmpty()) {
                Text(
                    "Nothing for ${range.label(today).lowercase()} with this filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            TxnList(shown, onConfirm = { confirm(it) }, onLongPress = { deleting = it }) { editing = it }
        }
    }
    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this transaction?") },
            text = {
                Text("${rupees(row.txn.amountPaise)} · ${row.txn.counterparty ?: accountLabel(row.txn)}\n\n" +
                    "It leaves the Ledger, Dashboard and your Sheet (on the next sync). The account balance still comes from the latest SMS, since the bank's figure is live. You can bring it back in Settings.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { PlanStore.get(context).setDeleted(row.key, true) }.onFailure { CrashLog.record(context, it) } }
                        refresh++
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    val e = editing
    if (e != null && snap != null) {
        RowEditor(e, snap, onDismiss = { editing = null }, onSaved = { editing = null; refresh++ })
    }
}

/** Totals for the rows shown. */
@Composable
private fun Summary(rows: List<LedgerRow>) {
    val spent = rows.filter { it.c.kind == RowKind.SPEND }.sumOf { it.c.budgetPaise }
    val moved = rows.filter { it.c.kind == RowKind.TRANSFER && it.txn.direction == Direction.DEBIT }.sumOf { it.txn.amountPaise }
    val inn = rows.filter { it.c.kind == RowKind.MONEY_IN }.sumOf { it.txn.amountPaise }
    Text("${rupees(spent)} spent", style = MaterialTheme.typography.titleMedium)
    Text(
        "${rows.size} rows · ${rupees(moved)} moved between your accounts and card bills (not spending) · ${rupees(inn)} came in",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePicker(range: DateRange, today: LocalDate, onPick: (DateRange) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = true, onClick = { open = true }, label = { Text(range.label(today) + " ▾") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DateRange.presets.forEach { r ->
                DropdownMenuItem(text = { Text(r.label(today)) }, onClick = { open = false; onPick(r) })
            }
            DropdownMenuItem(text = { Text("Pick dates…") }, onClick = { open = false; custom = true })
        }
    }
    if (custom) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { custom = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        val utc = java.time.ZoneOffset.UTC
                        val from = java.time.Instant.ofEpochMilli(state.selectedStartDateMillis!!).atZone(utc).toLocalDate()
                        val to = state.selectedEndDateMillis?.let { java.time.Instant.ofEpochMilli(it).atZone(utc).toLocalDate() } ?: from
                        custom = false
                        onPick(DateRange.Custom(from, to))
                    },
                ) { Text("Show") }
            },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("Cancel") } },
        ) {
            DateRangePicker(state = state, modifier = Modifier.weight(1f))
        }
    }
}

/** Category filter: the fixed views, then the majors. Once a major is picked, a second chip narrows to one of its minors. */
@Composable
private fun CategoryPicker(filter: CategoryFilter, tree: CategoryTree, onPick: (CategoryFilter) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val major = when (filter) {
        is CategoryFilter.Major -> filter.name
        is CategoryFilter.Minor -> filter.major
        else -> null
    }
    Box {
        FilterChip(selected = filter != CategoryFilter.Any, onClick = { open = true }, label = { Text((major ?: filter.label) + " ▾") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (CategoryFilter.fixed + tree.majors.map { CategoryFilter.Major(it) }).forEach { f ->
                DropdownMenuItem(text = { Text(f.label) }, onClick = { open = false; onPick(f) })
            }
        }
    }
    if (major != null) {
        var minorOpen by remember { mutableStateOf(false) }
        Box {
            FilterChip(
                selected = filter is CategoryFilter.Minor,
                onClick = { minorOpen = true },
                label = { Text((if (filter is CategoryFilter.Minor) filter.label else "All of $major") + " ▾") },
            )
            DropdownMenu(expanded = minorOpen, onDismissRequest = { minorOpen = false }) {
                DropdownMenuItem(text = { Text("All of $major") }, onClick = { minorOpen = false; onPick(CategoryFilter.Major(major)) })
                tree.minors(major).forEach { mi ->
                    DropdownMenuItem(text = { Text(mi) }, onClick = { minorOpen = false; onPick(CategoryFilter.Minor(CategoryTree.path(major, mi))) })
                }
            }
        }
    }
}


@Composable
private fun TxnList(rows: List<LedgerRow>, onConfirm: (LedgerRow) -> Unit, onLongPress: (LedgerRow) -> Unit, onTap: (LedgerRow) -> Unit) {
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
            item(key = row.rawId) { TxnRow(row, onConfirm, onLongPress, onTap) }
        }
    }
}

/** What a row counts as, in a few words. */
internal fun rowTag(row: LedgerRow): String = when (row.c.kind) {
    RowKind.TRANSFER -> "Transfer" + (row.c.reason?.let { " · $it" } ?: "")
    RowKind.MONEY_IN -> "Money in" + (row.c.category?.let { " · " + app.paisa.budget.CategoryTree.minor(it) } ?: "")
    RowKind.IGNORED -> "Left out"
    RowKind.SETTLEMENT -> row.c.reason ?: "Paid back"
    RowKind.PASS_THROUGH -> "Pass-through · " + (row.c.reason ?: "")
    RowKind.SPEND -> if (row.c.forOthers) {
        "Paid for others" + (row.c.sharePaise?.takeIf { it > 0 }?.let { " · ${rupees(it)} not paid back" } ?: "")
    } else {
        (row.c.category ?: "Needs a category") +
            (if (row.c.toConfirm) " · to confirm" else "") +
            (if (row.c.reason == "Refund") " · refund" else "") +
            (row.c.sharePaise?.let { " · your share ${rupees(it)}" } ?: "")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TxnRow(row: LedgerRow, onConfirm: (LedgerRow) -> Unit, onLongPress: (LedgerRow) -> Unit, onTap: (LedgerRow) -> Unit) {
    val t = row.txn
    val dim = row.c.kind == RowKind.TRANSFER || row.c.kind == RowKind.IGNORED || row.c.kind == RowKind.SETTLEMENT || row.c.kind == RowKind.PASS_THROUGH
    Row(
        Modifier.fillMaxWidth().combinedClickable(onLongClick = { onLongPress(row) }) { onTap(row) }.padding(vertical = 6.dp),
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
            val tag = rowTag(row)
            Text(
                tag,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    row.c.kind == RowKind.SPEND && (row.c.category == null || row.c.toConfirm) -> MaterialTheme.colorScheme.error
                    dim -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.c.toConfirm && row.c.category != null) {
            TextButton(onClick = { onConfirm(row) }) { Text("Confirm") }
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
        Text("Your data stays on your phone", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Amanat keeps only SMS from banks and card issuers that mention an amount, such as debits, " +
                "credits and card spends. OTPs, offers and personal messages are ignored and never saved. " +
                "Everything is read on this phone, and the SMS text never leaves it.",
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
        putExtra(Intent.EXTRA_SUBJECT, "Amanat SMS to review")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Share SMS"))
}
