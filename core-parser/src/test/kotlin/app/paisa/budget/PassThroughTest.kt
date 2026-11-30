package app.paisa.budget

import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PassThroughTest {

    private fun e(sender: String, body: String): Entry {
        val t = (SmsParser.parse(sender, body, LocalDate.of(2026, 11, 29)) as ParseResult.Txn).txn
        return Entry(t.dedupeKey(), t)
    }

    // A friend sends ₹5,000; two days later the user books the offer for them on the card.
    private val got = e("CP-EQUTAS-S", "INR 5,000.00 credited via UPI to Equitas A/c 4444 -Ref:600000000081 on 03-11-26 from RAHUL KUMAR S. Avl Bal is INR 12,242.19.")
    private val booked = e("AD-HDFCBK-S", "Spent Rs.4950 On HDFC Bank Card 4321 At MAKEMYTRIP On 2026-11-05:20:57:43.Not You?")
    private val other = e("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-11-05:21:57:43.Not You?")

    @Test fun heldCreditSuggestsTheOnwardPaymentThenBothLeaveSpending() {
        val notes = mapOf(got.key to RowNote(override = RowOverride.PASS_THROUGH))
        val rows = Classifier.classify(listOf(got, booked, other), notes, emptyMap(), emptyList())
        val byKey = rows.associateBy { it.entry.key }
        assertEquals(RowKind.PASS_THROUGH, byKey.getValue(got.key).kind)
        assertEquals("Holding for others", byKey.getValue(got.key).reason)
        val holdings = PassThrough.holdings(rows, emptyList())
        assertEquals(5000_00L, holdings.single().heldPaise)
        assertEquals(booked.key, PassThrough.suggestions(rows, emptyList(), holdings).first().debitKey)

        val links = listOf(PassLink(got.key, booked.key))
        val after = Classifier.classify(listOf(got, booked, other), notes, emptyMap(), emptyList(), passLinks = links)
        val a = after.associateBy { it.entry.key }
        assertEquals(RowKind.PASS_THROUGH, a.getValue(booked.key).kind)
        assertEquals("Passed on, from RAHUL KUMAR S", a.getValue(booked.key).reason)
        assertEquals(a.getValue(got.key).linkId, a.getValue(booked.key).linkId)
        assertEquals(50_00L, PassThrough.holdings(after, links).single().heldPaise)

        val out = SheetSync.outgoing(after, emptyMap(), null, emptyList(), PassThrough.holdings(after, links), links).rows.associateBy { it.key }
        val credit = out.getValue(got.key)
        assertEquals("Pass-through", credit.major)
        assertEquals("Received", credit.minor)
        assertEquals(0L, credit.amountPaise)
        assertEquals(5000_00L, credit.fullPaise)
        assertEquals(50_00L, credit.holdingPaise)
        assertEquals("MAKEMYTRIP", credit.person)
        assertEquals("Passed on", out.getValue(booked.key).minor)
        assertEquals(credit.linkId, out.getValue(booked.key).linkId)
        assertNull(out.getValue(other.key).linkId)
    }

    @Test fun paidForSomeoneCountsNothingUntilClosedShort() {
        val splits = mapOf(booked.key to listOf(Share("Rahul", 4950_00)))
        val repaid = e("CP-EQUTAS-S", "INR 4,500.00 credited via UPI to Equitas A/c 4444 -Ref:600000000082 on 06-11-26 from RAHUL KUMAR S. Avl Bal is INR 12,242.19.")
        val settled = mapOf(repaid.key to Settlement(booked.key, "Rahul"))
        val rows = Classifier.classify(listOf(booked, repaid), emptyMap(), emptyMap(), emptyList(), splits, settled)
        val c = rows.first { it.entry.key == booked.key }
        assertEquals(true, c.forOthers)
        assertEquals(0L, c.budgetPaise)
        assertEquals("People & Giving › Gifts & occasions", c.category)
        val owed = Splits.owed(rows, splits, settled)
        assertEquals(450_00L, owed.single().leftPaise)
        val row = SheetSync.outgoing(rows, emptyMap(), null, owed).rows.single()
        assertEquals("Pass-through", row.major)
        assertEquals("Paid for someone", row.minor)
        assertEquals(450_00L, row.owedPaise)
        assertEquals("MAKEMYTRIP (paid for Rahul)", row.description)

        // Closed short: the ₹450 gap becomes the user's own spend under People & Giving.
        val off = mapOf(Settlement(booked.key, "Rahul") to 450_00L)
        val closed = Classifier.classify(listOf(booked, repaid), emptyMap(), emptyMap(), emptyList(), splits, settled, writeoffs = off)
        val cc = closed.first { it.entry.key == booked.key }
        assertEquals(450_00L, cc.budgetPaise)
        val owed2 = Splits.owed(closed, splits, settled, off)
        assertEquals(0L, owed2.single().leftPaise)
        val row2 = SheetSync.outgoing(closed, emptyMap(), null, owed2).rows.single()
        assertEquals("People & Giving", row2.major)
        assertEquals(450_00L, row2.amountPaise)
        assertEquals(0L, row2.owedPaise)
    }
}
