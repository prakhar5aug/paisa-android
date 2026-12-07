package app.paisa.sms

import android.content.Context
import app.paisa.budget.CategoryTree
import app.paisa.budget.CategoryDef
import app.paisa.budget.Classified
import app.paisa.budget.Classifier
import app.paisa.budget.Confirmations
import app.paisa.budget.Entry
import app.paisa.budget.Holding
import app.paisa.budget.Owed
import app.paisa.budget.PassLink
import app.paisa.budget.PassSuggestion
import app.paisa.budget.PassThrough
import app.paisa.budget.RowNote
import app.paisa.budget.Settlement
import app.paisa.budget.Share
import app.paisa.budget.Splits
import app.paisa.budget.Suggestion
import app.paisa.data.AccountMode
import app.paisa.data.PlanStore
import app.paisa.data.accountModes
import app.paisa.data.deletedRows
import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import app.paisa.parser.SmsTxn
import app.paisa.sample.SampleData
import java.time.Instant
import java.time.ZoneId

/** A parsed transaction plus the SMS it came from and how it counts. */
data class LedgerRow(val txn: SmsTxn, val rawId: String, val receivedAt: Long, val c: Classified) {
    val key: String get() = c.entry.key
}

data class LedgerSnapshot(
    val rows: List<LedgerRow>,
    val unrecognised: List<RawSms>,
    val ignoredCount: Int,
    val duplicateCount: Int,
    /** Categories from the Sheet's Categories tab (empty until the first sync). */
    val categories: List<CategoryDef>,
    /** What the user set on rows by hand, by dedupe key. */
    val notes: Map<String, RowNote> = emptyMap(),
    val rules: Map<String, String> = emptyMap(),
    val splits: Map<String, List<Share>> = emptyMap(),
    val settlements: Map<String, Settlement> = emptyMap(),
    val passLinks: List<PassLink> = emptyList(),
    val writeoffs: Map<Settlement, Long> = emptyMap(),
    /** Rows the user deleted or whose account they removed: kept only so balances stay live. */
    val hidden: List<LedgerRow> = emptyList(),
) {
    /** Who still owes what for split spends, and credits that look like repayments. */
    val owed: List<Owed> by lazy { Splits.owed(rows.map { it.c }, splits, settlements, writeoffs) }
    /** Money received for others, and debits that look like passing it on. */
    val holdings: List<Holding> by lazy { PassThrough.holdings(rows.map { it.c }, passLinks) }
    val passSuggestions: List<PassSuggestion> by lazy { PassThrough.suggestions(rows.map { it.c }, passLinks, holdings) }
    val suggestions: List<Suggestion> by lazy { Splits.suggestions(rows.map { it.c }, owed) }
    fun row(key: String): LedgerRow? = rows.firstOrNull { it.key == key }

    /** The category tree: the Sheet's Categories tab, or the built-in tree until it has majors. */
    val tree: CategoryTree by lazy { CategoryTree.of(categories) }
}

/**
 * Builds the ledger from the kept SMS, then classifies it: transfers paired, card bills marked,
 * categories picked. Parsing is cheap, so it runs over all SMS each time.
 */
object Ledger {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun build(context: Context): LedgerSnapshot {
        val store = SmsStore.get(context)
        val plan = PlanStore.get(context)
        val all = store.all().sortedBy { it.receivedAt }
        val seen = HashSet<String>()
        val parsed = ArrayList<Triple<SmsTxn, RawSms, String>>()
        val unrecognised = ArrayList<RawSms>()
        val status = HashMap<String, String>()
        var ignored = 0
        var duplicates = 0
        for (sms in all) {
            val day = Instant.ofEpochMilli(sms.receivedAt).atZone(IST).toLocalDate()
            val result = if (SampleData.isSample(sms.sender)) SampleData.parse(sms.sender, sms.body) else SmsParser.parse(sms.sender, sms.body, day)
            when (val r = result) {
                is ParseResult.Txn -> {
                    status[sms.rawId] = "yes"
                    val key = r.txn.dedupeKey()
                    if (seen.add(key)) parsed += Triple(r.txn, sms, key) else duplicates++
                }
                is ParseResult.Ignored -> { status[sms.rawId] = "no"; ignored++ }
                ParseResult.Unrecognised -> { status[sms.rawId] = "needs_review"; unrecognised += sms }
            }
        }
        // A fund confirmation drops out once its bank debit SMS is here, so the money counts once.
        val kept = Confirmations.resolve(parsed.map { Entry(it.third, it.first) }).associateBy { it.key }
        duplicates += parsed.size - kept.size
        parsed.retainAll { it.third in kept }
        parsed.replaceAll { Triple(kept.getValue(it.third).txn, it.second, it.third) }
        val byId = all.associateBy { it.rawId }
        store.setParsed(status.filter { (id, v) -> byId[id]?.parsed != v })

        val categories = plan.categories()
        val notes = plan.notes()
        val rules = plan.rules()
        val splits = plan.splits()
        val settlements = plan.settlements()
        val passLinks = plan.passLinks()
        val writeoffs = plan.writeoffs()
        val classified = Classifier.classify(
            parsed.map { Entry(it.third, it.first) }, notes, rules, categories, splits, settlements, plan.smallUpiPaise(),
            passLinks, writeoffs,
        )
            .associateBy { it.entry.key }
        val deleted = plan.deletedRows()
        val removed = plan.accountModes().filterValues { it == AccountMode.REMOVE }.keys
        val (hidden, rows) = parsed.map { (t, sms, key) -> LedgerRow(t, sms.rawId, sms.receivedAt, classified.getValue(key)) }
            .sortedWith(compareByDescending<LedgerRow> { it.txn.date }.thenByDescending { it.receivedAt })
            .partition { it.key in deleted || it.txn.accountKey in removed }
        return LedgerSnapshot(
            rows = rows,
            hidden = hidden,
            // The same SMS can be stored twice (live receiver and inbox scan): list it once.
            unrecognised = unrecognised.sortedByDescending { it.receivedAt }.distinctBy { it.sender.takeLast(6).uppercase() to it.body.trim() },
            ignoredCount = ignored,
            duplicateCount = duplicates,
            categories = categories,
            notes = notes,
            rules = rules,
            splits = splits,
            settlements = settlements,
            passLinks = passLinks,
            writeoffs = writeoffs,
        )
    }
}
