package app.paisa.sms

import android.content.Context
import app.paisa.parser.Direction
import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import app.paisa.parser.SmsTxn
import java.time.Instant
import java.time.ZoneId

/** A parsed transaction plus the SMS it came from. */
data class LedgerRow(val txn: SmsTxn, val rawId: String, val receivedAt: Long)

data class LedgerSnapshot(
    val rows: List<LedgerRow>,
    val unrecognised: List<RawSms>,
    val ignoredCount: Int,
    val duplicateCount: Int,
)

/**
 * Builds the ledger from the kept SMS. Parsing is cheap, so it runs over all SMS each time; the
 * proper encrypted ledger table with categories and transfer pairing comes in Phase 2.
 */
object Ledger {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun build(context: Context): LedgerSnapshot {
        val store = SmsStore.get(context)
        val all = store.all().sortedBy { it.receivedAt }
        val seen = HashSet<String>()
        val rows = ArrayList<LedgerRow>()
        val unrecognised = ArrayList<RawSms>()
        val status = HashMap<String, String>()
        var ignored = 0
        var duplicates = 0
        for (sms in all) {
            val day = Instant.ofEpochMilli(sms.receivedAt).atZone(IST).toLocalDate()
            when (val r = SmsParser.parse(sms.sender, sms.body, day)) {
                is ParseResult.Txn -> {
                    status[sms.rawId] = "yes"
                    if (seen.add(r.txn.dedupeKey())) rows += LedgerRow(r.txn, sms.rawId, sms.receivedAt) else duplicates++
                }
                is ParseResult.Ignored -> { status[sms.rawId] = "no"; ignored++ }
                ParseResult.Unrecognised -> { status[sms.rawId] = "needs_review"; unrecognised += sms }
            }
        }
        val byId = all.associateBy { it.rawId }
        store.setParsed(status.filter { (id, v) -> byId[id]?.parsed != v })
        return LedgerSnapshot(
            rows = rows.sortedWith(compareByDescending<LedgerRow> { it.txn.date }.thenByDescending { it.receivedAt }),
            unrecognised = unrecognised.sortedByDescending { it.receivedAt },
            ignoredCount = ignored,
            duplicateCount = duplicates,
        )
    }

    /** Money in and out for one month, leaving out card bill payments (they are transfers). */
    fun monthTotals(rows: List<LedgerRow>, year: Int, month: Int): Pair<Long, Long> {
        val inMonth = rows.filter { it.txn.date.year == year && it.txn.date.monthValue == month && !it.txn.isCardBillPayment }
        val out = inMonth.filter { it.txn.direction == Direction.DEBIT }.sumOf { it.txn.amountPaise }
        val inn = inMonth.filter { it.txn.direction == Direction.CREDIT }.sumOf { it.txn.amountPaise }
        return out to inn
    }
}
