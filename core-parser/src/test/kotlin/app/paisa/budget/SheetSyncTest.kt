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

    @Test fun sendsSpendsTransfersAndMoneyIn() {
        val o = SheetSync.outgoing(classify(), mapOf("gone" to "Food"))
        val byKey = o.rows.associateBy { it.key }
        assertEquals(setOf(out.key, inn.key, swiggy.key, refund.key, salary.key), byKey.keys)
        // Both sides of a transfer go, with the same pair id, full amounts, Debit/Credit.
        val o1 = byKey.getValue(out.key); val i1 = byKey.getValue(inn.key)
        assertEquals("Transfer", i1.category)
        assertEquals(o1.pairId, i1.pairId)
        assertEquals(55_000_00L, o1.amountPaise); assertEquals(55_000_00L, i1.amountPaise)
        assertEquals("Debit", o1.direction); assertEquals("Credit", i1.direction)
        // Money in: Income major, positive amount, balance after.
        val s1 = byKey.getValue(salary.key)
        assertEquals("Income › Other income", s1.category)
        assertEquals("Income", s1.major)
        assertEquals(1_00_000_00L, s1.amountPaise)
        assertEquals(2_00_000_00L, s1.balancePaise)
        assertEquals(null, s1.limitPaise)
        assertEquals("Debit", byKey.getValue(swiggy.key).direction)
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
        assertEquals(setOf(out.key, inn.key, refund.key), o.rows.map { it.key }.toSet())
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

    @Test fun incomeEditStaysMoneyIn() {
        val c = classify()
        val notes = SheetSync.incoming(mapOf(salary.key to "Income › Salary"), c, emptyMap())
        assertEquals(RowNote("Income › Salary", null), notes[salary.key])
        val after = Classifier.classify(listOf(out, inn, swiggy, refund, salary), notes, emptyMap(), emptyList()).associateBy { it.entry.key }
        assertEquals(RowKind.MONEY_IN, after.getValue(salary.key).kind)
        assertEquals("Income › Salary", after.getValue(salary.key).category)
    }

    @Test fun salaryRuleAndKeyword() {
        val sal = e("AD-ICICIT-S", "ICICI Bank Account XX111 credited:Rs. 90,000.00 on 30-Nov-26. Info NEFT-HSBCN00000000002-SALARY_NOV26. Available Balance is Rs. 2,00,000.00.")
        val c = Classifier.classify(listOf(sal), emptyMap(), emptyMap(), emptyList()).single()
        assertEquals("Income › Salary", c.category)
        val payee = Categories.payeeKey(salary.txn.counterparty)!!
        val ruled = Classifier.classify(listOf(salary), emptyMap(), mapOf(Income.ruleKey(payee) to "Income › Salary"), emptyList()).single()
        assertEquals("Income › Salary", ruled.category)
        assertEquals(RowKind.MONEY_IN, ruled.kind)
    }

    @Test fun cardAvailableLimitIsCaptured() {
        val t = (SmsParser.parse("AD-ICICIT-S", "INR 1,234.00 spent using ICICI Bank Card XX1234 on 29-Nov-26 on ZEPTO MARKETPLA. Avl Limit: INR 1,16,838.42. If not you, call 1800 2662/SMS BLOCK 1234 to 9215676766.", LocalDate.of(2026, 11, 29)) as ParseResult.Txn).txn
        assertEquals(1_16_838_42L, t.availableLimitPaise)
        val row = SheetSync.outgoing(Classifier.classify(listOf(Entry(t.dedupeKey(), t)), emptyMap(), emptyMap(), emptyList()), emptyMap()).rows.single()
        assertEquals(1_16_838_42L, row.limitPaise)
        assertEquals(null, row.balancePaise)
    }
}
