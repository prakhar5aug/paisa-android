package app.paisa.sms

import android.content.Context
import app.paisa.budget.BudgetLine
import app.paisa.budget.BudgetMath
import app.paisa.budget.BudgetMonth
import app.paisa.budget.BillFund
import app.paisa.budget.Classified
import app.paisa.budget.Classifier
import app.paisa.budget.Entry
import app.paisa.budget.RowKind
import app.paisa.budget.Spend
import app.paisa.budget.YearlyBill
import app.paisa.data.PlanStore
import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import app.paisa.parser.SmsTxn
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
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
    val lines: List<BudgetLine>,
    /** Yearly bills with payments found in the ledger applied. */
    val bills: List<YearlyBill>,
    val carryFrom: YearMonth,
    val sensitivity: Double,
    /** What the user set on rows by hand, by dedupe key. */
    val notes: Map<String, app.paisa.budget.RowNote> = emptyMap(),
    val rules: Map<String, String> = emptyMap(),
) {
    val spends: List<Spend> get() = rows.filter { it.c.kind == RowKind.SPEND }.map { Spend(it.txn.date, it.c.category, it.c.budgetPaise) }

    fun budget(month: YearMonth, today: LocalDate = LocalDate.now()): BudgetMonth =
        BudgetMath.month(month, lines, bills, spends, carryFrom, sensitivity, today)

    fun funds(today: LocalDate = LocalDate.now()): List<BillFund> = BudgetMath.funds(bills, today)

    /** Months that have any row, newest first, always including this month. */
    fun months(today: LocalDate = LocalDate.now()): List<YearMonth> =
        (rows.map { YearMonth.from(it.txn.date) } + YearMonth.from(today)).distinct().sortedDescending()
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
            when (val r = SmsParser.parse(sms.sender, sms.body, day)) {
                is ParseResult.Txn -> {
                    status[sms.rawId] = "yes"
                    val key = r.txn.dedupeKey()
                    if (seen.add(key)) parsed += Triple(r.txn, sms, key) else duplicates++
                }
                is ParseResult.Ignored -> { status[sms.rawId] = "no"; ignored++ }
                ParseResult.Unrecognised -> { status[sms.rawId] = "needs_review"; unrecognised += sms }
            }
        }
        val byId = all.associateBy { it.rawId }
        store.setParsed(status.filter { (id, v) -> byId[id]?.parsed != v })

        val lines = plan.lines()
        val notes = plan.notes()
        val rules = plan.rules()
        val classified = Classifier.classify(parsed.map { Entry(it.third, it.first) }, notes, rules, lines)
            .associateBy { it.entry.key }
        val rows = parsed.map { (t, sms, key) -> LedgerRow(t, sms.rawId, sms.receivedAt, classified.getValue(key)) }
        val spends = rows.filter { it.c.kind == RowKind.SPEND }.map { Spend(it.txn.date, it.c.category, it.c.budgetPaise) }
        return LedgerSnapshot(
            rows = rows.sortedWith(compareByDescending<LedgerRow> { it.txn.date }.thenByDescending { it.receivedAt }),
            unrecognised = unrecognised.sortedByDescending { it.receivedAt },
            ignoredCount = ignored,
            duplicateCount = duplicates,
            lines = lines,
            bills = BudgetMath.withLedgerPayments(plan.bills(), spends),
            carryFrom = plan.carryFrom(),
            sensitivity = plan.sensitivity(),
            notes = notes,
            rules = rules,
        )
    }
}
