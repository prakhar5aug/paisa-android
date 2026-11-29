package app.paisa.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paisa.CrashLog
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import app.paisa.sms.Ledger
import app.paisa.sms.LedgerSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val IN: Locale = Locale.Builder().setLanguage("en").setRegion("IN").build()

internal fun rupees(paise: Long): String {
    val f = NumberFormat.getCurrencyInstance(IN)
    f.maximumFractionDigits = if (paise % 100 == 0L) 0 else 2
    return f.format(paise / 100.0)
}

/** Whole rupees, for amounts that are plans rather than exact payments. */
internal fun rupeesRound(paise: Long): String = rupees(Math.round(paise / 100.0) * 100)

internal fun monthLabel(m: YearMonth): String = m.format(DateTimeFormatter.ofPattern("MMMM yyyy", IN))

internal fun accountLabel(t: SmsTxn): String {
    val kind = when (t.instrument) {
        Instrument.ACCOUNT -> "account"
        Instrument.CREDIT_CARD -> "card"
        Instrument.PREPAID_CARD -> "prepaid card"
        Instrument.FASTAG -> "FASTag"
        Instrument.DEPOSIT -> "FD"
    }
    return "${app.paisa.budget.Banks.display(t.bank)} $kind" + (t.last4?.let { " ··$it" } ?: "")
}

/** Typed rupees ("12,500" or "12500.50") to paise, or null. */
internal fun parseRupees(s: String): Long? =
    s.replace(Regex("[₹,\\s]"), "").toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }?.movePointRight(2)?.toLong()

internal fun typedRupees(paise: Long): String =
    if (paise % 100 == 0L) (paise / 100).toString() else "%.2f".format(Locale.ROOT, paise / 100.0)

/** Loads the ledger off the main thread; reloads on resume and whenever [bump] changes. */
@Composable
internal fun rememberSnapshot(bump: Int, onError: (String) -> Unit = {}): LedgerSnapshot? {
    val context = LocalContext.current
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    var snap by remember { mutableStateOf<LedgerSnapshot?>(null) }
    LaunchedEffect(bump, resumes) {
        snap = load(context, onError) ?: snap
    }
    return snap
}

internal suspend fun load(context: Context, onError: (String) -> Unit): LedgerSnapshot? = withContext(Dispatchers.IO) {
    runCatching { Ledger.build(context) }
        .onFailure { CrashLog.record(context, it); onError("Could not build the ledger: ${it.message}") }
        .getOrNull()
}
