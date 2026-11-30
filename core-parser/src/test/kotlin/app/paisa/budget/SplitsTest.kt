package app.paisa.budget

import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SplitsTest {

    private fun e(sender: String, body: String): Entry {
        val t = (SmsParser.parse(sender, body, LocalDate.of(2026, 11, 29)) as ParseResult.Txn).txn
        return Entry(t.dedupeKey(), t)
    }

    // Dinner for three on the card, two friends pay back by UPI to Equitas.
    private val dinner = e("AD-HDFCBK-S", "Spent Rs.2100 On HDFC Bank Card 4321 At Barbeque Nation On 2026-11-02:20:57:43.Not You?")
    private val rahul = e("CP-EQUTAS-S", "INR 800.00 credited via UPI to Equitas A/c 4444 -Ref:600000000071 on 03-11-26 from RAHUL KUMAR S. Avl Bal is INR 12,242.19.")
    private val amit = e("CP-EQUTAS-S", "INR 300.00 credited via UPI to Equitas A/c 4444 -Ref:600000000072 on 04-11-26 from AMIT V. Avl Bal is INR 12,542.19.")
    private val shares = mapOf(dinner.key to listOf(Share("Rahul", 800_00), Share("Amit", 600_00)))

    @Test fun splitSpendCountsOnlyMyShare() {
        val c = Classifier.classify(listOf(dinner), emptyMap(), emptyMap(), emptyList(), shares).single()
        assertEquals(700_00L, c.sharePaise)
        assertEquals(700_00L, c.budgetPaise)
        assertEquals("Food › Dining out", c.category)
        val out = SheetSync.outgoing(listOf(c), emptyMap()).rows.single()
        assertEquals(700_00L, out.amountPaise)
        assertEquals("Barbeque Nation (split of ₹2,100, your share)", out.description)
    }

    @Test fun equalSplitLeavesOddPaiseWithMe() {
        assertEquals(listOf(Share("A", 700_00), Share("B", 700_00)), Splits.equal(2100_00, listOf("A", "B")))
        assertEquals(333_33L, Splits.equal(1000_00, listOf("A", "B"))[0].paise)
        assertEquals(333_34L, Splits.myShare(1000_00, Splits.equal(1000_00, listOf("A", "B"))))
    }

    @Test fun repaymentsAreSuggestedThenSettled() {
        val rows = Classifier.classify(listOf(dinner, rahul, amit), emptyMap(), emptyMap(), emptyList(), shares)
        val owed = Splits.owed(rows, shares, emptyMap())
        assertEquals(1400_00L, owed.sumOf { it.leftPaise })
        val sug = Splits.suggestions(rows, owed)
        assertEquals(setOf(rahul.key to "Rahul", amit.key to "Amit"), sug.map { it.creditKey to it.owed.person }.toSet())
        assertTrue(sug.first { it.owed.person == "Rahul" }.exactAmount)

        val settled = mapOf(rahul.key to Settlement(dinner.key, "Rahul"), amit.key to Settlement(dinner.key, "Amit"))
        val after = Classifier.classify(listOf(dinner, rahul, amit), emptyMap(), emptyMap(), emptyList(), shares, settled).associateBy { it.entry.key }
        assertEquals(RowKind.SETTLEMENT, after.getValue(rahul.key).kind)
        assertEquals("Paid back by Rahul", after.getValue(rahul.key).reason)
        val left = Splits.owed(after.values.toList(), shares, settled).associateBy { it.person }
        assertEquals(0L, left.getValue("Rahul").leftPaise)
        assertEquals(300_00L, left.getValue("Amit").leftPaise) // part-paid
        assertEquals(emptyList<Suggestion>(), Splits.suggestions(after.values.toList(), left.values.toList()))
    }

    @Test fun namesMatchLoosely() {
        assertTrue(Splits.namesMatch("Rahul", "RAHUL KUMAR S"))
        assertTrue(Splits.namesMatch("Amit Verma", "AMIT V"))
        assertEquals(false, Splits.namesMatch("Rahul", "ASHA VERMA"))
    }

    @Test fun merchantRefundTakesThePurchaseCategory() {
        val buy = e("AD-ICICIT-S", "INR 1,499.00 spent using ICICI Bank Card XX5678 on 10-Nov-26 on AMAZON PAY IN U. Avl Limit: INR 2,00,000.00.")
        val refund = e("CP-EQUTAS-S", "INR 1,499.00 credited via IMPS to Equitas A/c 4444 -Ref:600000000081 on 20-11-26 from AMAZON SELLER SERVICES.")
        val notes = mapOf(buy.key to RowNote("Groceries"))
        val r = Classifier.classify(listOf(buy, refund), notes, emptyMap(), emptyList()).associateBy { it.entry.key }
        val c = r.getValue(refund.key)
        assertEquals(RowKind.SPEND, c.kind)
        assertEquals("Refund", c.reason)
        assertEquals("Groceries › Other", c.category)
        assertEquals(-1_499_00L, c.budgetPaise)
    }

    @Test fun unknownRefundNeedsACategory() {
        val refund = e("CP-EQUTAS-S", "INR 250.00 credited via UPI to Equitas A/c 4444 -Ref:600000000082 on 20-11-26 from FLIPKART INTERNET.")
        val c = Classifier.classify(listOf(refund), emptyMap(), emptyMap(), emptyList()).single()
        assertEquals(RowKind.SPEND, c.kind)
        // No earlier purchase: Flipkart's own keyword gives the category.
        assertEquals("Shopping › Online shopping", c.category)
    }
}
