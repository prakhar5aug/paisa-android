package app.paisa.budget

import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SheetSyncTest {

    private fun e(sender: String, body: String): Entry {
        val t = (SmsParser.parse(sender, body, LocalDate.of(2026, 11, 29)) as ParseResult.Txn).txn
        return Entry(t.dedupeKey(), t)
    }

    private val out = e("AD-ICICIT-S", "ICICI Bank Acct XX111 debited with Rs 55,000.00 on 01-Nov-26 &amp; Acct XX7777 credited.IMPS:600000000002. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766")
    private val inn = e("AD-SBIINB-S", "Dear Customer, INR 55,000.00 credited to your A/c No XX7777 on 01/11/2026 through IMPS with UTR 600000000002 by ASHA VERMA, INFO: TRANSFER-SBI")
    private val swiggy = e("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?")
    private val refund = e("AD-ICICIT-S", "Orange Health refund of Rs 1,599.00 credited to your ICICI Bank Credit Card XX1234 on 08-NOV-26.")
    private val salary = e("AD-ICICIT-S", "ICICI Bank Account XX111 credited:Rs. 1,00,000.00 on 30-Oct-26. Info NEFT-HSBCN00000000001-ACMECO. Available Balance is Rs. 2,00,000.00.")

    private fun classify(notes: Map<String, RowNote> = emptyMap()) =
        Classifier.classify(listOf(out, inn, swiggy, refund, salary), notes, emptyMap(), emptyList())

    @Test fun sendsSpendsAndTransferDebitsOnly() {
        val o = SheetSync.outgoing(classify(), mapOf("gone" to "Food"))
        val byKey = o.rows.associateBy { it.key }
        assertEquals(setOf(out.key, swiggy.key, refund.key), byKey.keys)
        assertEquals("Transfer", byKey.getValue(out.key).category)
        assertEquals("ICICI account ··111", byKey.getValue(out.key).account)
        assertEquals("Food › Food delivery", byKey.getValue(swiggy.key).category)
        assertEquals("Food", byKey.getValue(swiggy.key).major)
        assertEquals("Food delivery", byKey.getValue(swiggy.key).minor)
        assertEquals(true, byKey.getValue(swiggy.key).confirmed)
        assertEquals(-1_599_00L, byKey.getValue(refund.key).amountPaise)
        assertEquals("2026-10-04", byKey.getValue(swiggy.key).date)
        assertEquals(listOf("gone"), o.remove)
    }

    @Test fun startDateLimitsWhatIsSentButKeepsOlderSheetRows() {
        val o = SheetSync.outgoing(classify(), mapOf(swiggy.key to "Food"), from = LocalDate.of(2026, 11, 1))
        assertEquals(setOf(out.key, refund.key), o.rows.map { it.key }.toSet())
        assertEquals(emptyList<String>(), o.remove)
    }

    @Test fun sheetEditsBecomeRowNotes() {
        val c = classify()
        val notes = SheetSync.incoming(mapOf(swiggy.key to "Groceries", out.key to "Luxury/Travel", refund.key to "Transfer", "unknown" to "X"), c, emptyMap())
        assertEquals(RowNote("Groceries", null), notes[swiggy.key])
        assertEquals(RowNote("Luxury/Travel", RowOverride.SPEND), notes[out.key])
        assertEquals(RowNote(null, RowOverride.TRANSFER), notes[refund.key])
        assertEquals(3, notes.size)

        val after = Classifier.classify(listOf(out, inn, swiggy, refund, salary), notes, emptyMap(), emptyList()).associateBy { it.entry.key }
        assertEquals(RowKind.SPEND, after.getValue(out.key).kind)
        assertEquals("Luxury/Travel › Other", after.getValue(out.key).category)
        assertEquals("Groceries › Other", after.getValue(swiggy.key).category)
    }
}
