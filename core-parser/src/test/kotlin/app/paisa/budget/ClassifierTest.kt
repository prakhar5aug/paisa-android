package app.paisa.budget

import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import app.paisa.parser.SmsTxn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Transfer pairing and categories, driven through the real parser with anonymised SMS shaped like the
 * user's own (names, digits, references and amounts changed).
 */
class ClassifierTest {

    private val day = LocalDate.of(2026, 11, 29)

    private fun e(sender: String, body: String): Entry {
        val t = (SmsParser.parse(sender, body, day) as ParseResult.Txn).txn
        return Entry(t.dedupeKey(), t)
    }

    private val lines = listOf(
        CategoryDef("MF", "SBI"),
        CategoryDef("Loan", "HDFC"),
        CategoryDef("Groceries", "Equitas"),
        CategoryDef("Food", "Equitas"),
        CategoryDef("Health", "Equitas"),
        CategoryDef("Luxury/Travel", "SBM"),
    )

    private fun run(vararg es: Entry, notes: Map<String, RowNote> = emptyMap(), rules: Map<String, String> = emptyMap()) =
        Classifier.classify(es.toList(), notes, rules, lines).associateBy { it.entry.key }

    // ICICI salary hub -> SBI over IMPS: the debit names the SBI account's digits.
    private val iciciToSbi = e("AD-ICICIT-S", "ICICI Bank Acct XX111 debited with Rs 55,000.00 on 01-Nov-26 &amp; Acct XX7777 credited.IMPS:600000000002. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766")
    private val sbiIn = e("AD-SBIINB-S", "Dear Customer, INR 55,000.00 credited to your A/c No XX7777 on 01/11/2026 through IMPS with UTR 600000000002 by ASHA VERMA, INFO: TRANSFER-SBI")

    @Test fun ownAccountTransferPairsAndIsNotSpend() {
        val r = run(iciciToSbi, sbiIn)
        val d = r.getValue(iciciToSbi.key)
        val c = r.getValue(sbiIn.key)
        assertEquals(RowKind.TRANSFER, d.kind)
        assertEquals(RowKind.TRANSFER, c.kind)
        assertNotNull(d.pairId)
        assertEquals(d.pairId, c.pairId)
        assertEquals(sbiIn.key, d.pairKey)
        assertEquals("Moved to SBI ··7777", d.reason)
    }

    @Test fun neftToEquitasNextDayPairsOnAmount() {
        val out = e("AD-ICICIT-S", "ICICI Bank Acc XX111 debited Rs. 55,000.00 on 31-Oct-26 Info NEFT-ICICN00000000000000001-ASHA VERMA. Avl Bal Rs. 1,45,000.00")
        val inn = e("CP-EQUTAS-S", "INR 55,000.00 credited via NEFT to Equitas A/c 4444 -Ref:ICICN00000000000000001 on 01-11-26 from ASHA VERMA.")
        val r = run(out, inn)
        assertEquals(RowKind.TRANSFER, r.getValue(out.key).kind)
        assertEquals(r.getValue(out.key).pairId, r.getValue(inn.key).pairId)
    }

    @Test fun smallSameAmountUpiIsNotATransfer() {
        val shop = e("CP-EQUTAS-S", "INR 500.00 debited from Equitas-4444 via UPI -Ref:600000000005 to RAMESH STORES on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        val friend = e("VA-SBMIND-S", "Your account XX6666 is credited with INR 500.00 on 30-10-2026. Info:UPI/P2P/600000000009/200000000.The Curr bal is  83977.05. SBM BANK (INDIA).")
        val r = run(shop, friend)
        assertEquals(RowKind.SPEND, r.getValue(shop.key).kind)
        assertEquals(RowKind.MONEY_IN, r.getValue(friend.key).kind)
        assertNull(r.getValue(shop.key).pairId)
    }

    @Test fun merchantDebitNeverPairs() {
        val zepto = e("CP-EQUTAS-S", "INR 2,000.00 debited from Equitas-4444 via UPI -Ref:600000000015 to ZEPTO MARKETPLACE on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        val inn = e("VA-SBMIND-S", "Your account XX6666 is credited with INR 2000.00 on 30-10-2026. Info:UPI/P2P/600000000019/200000000.The Curr bal is  83977.05. SBM BANK (INDIA).")
        val r = run(zepto, inn)
        assertEquals(RowKind.SPEND, r.getValue(zepto.key).kind)
        assertEquals("Groceries › Quick commerce", r.getValue(zepto.key).category)
    }

    @Test fun cardBillPaidViaCredFromEquitasPairsWithCardCredit() {
        val cred = e("CP-EQUTAS-S", "INR 4,491.00 debited from Equitas-4444 via UPI -Ref:600000000021 to CRED Club on 13-10-26.Bal INR 7,031.19.Not U?SMS BLOCK UPI to 7045030000")
        val card = e("VM-HDFCBK-S", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 4491.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 14-10-2026.YOUR AVAILABLE LIMIT IS RS. 116838.42")
        val r = run(cred, card)
        assertEquals(RowKind.TRANSFER, r.getValue(cred.key).kind)
        assertEquals("Paid HDFC card ··4321 bill", r.getValue(cred.key).reason)
        assertEquals(RowKind.TRANSFER, r.getValue(card.key).kind)
        assertEquals(r.getValue(cred.key).pairId, r.getValue(card.key).pairId)
    }

    @Test fun credPaymentWithoutCardSmsIsStillATransfer() {
        // Amex sends no payment SMS: the CRED debit alone is enough.
        val cred = e("CP-EQUTAS-S", "INR 12,000.00 debited from Equitas-4444 via UPI -Ref:600000000022 to CRED on 13-10-26.Bal INR 7,031.19.Not U?SMS BLOCK UPI to 7045030000")
        val r = run(cred)
        assertEquals(RowKind.TRANSFER, r.getValue(cred.key).kind)
        assertEquals("Card bill payment", r.getValue(cred.key).reason)
        assertNull(r.getValue(cred.key).category)
    }

    @Test fun cardSpendIsSpendWithKeywordCategory() {
        val swiggy = e("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?")
        val r = run(swiggy)
        assertEquals(RowKind.SPEND, r.getValue(swiggy.key).kind)
        assertEquals("Food › Food delivery", r.getValue(swiggy.key).category)
    }

    @Test fun accountJobGivesDefaultCategory() {
        val sbm = e("CP-SBMIND-S", "Your account XX6666 is debited with INR 8000.00 on 2026-11-02 10:11:12 infor :UPI/P2M/600000000031/SOME KAYAK PVT/. The curr bal is INR 47150.00. SBM BANK (INDIA).")
        val r = run(sbm)
        assertEquals("Luxury/Travel › Other", r.getValue(sbm.key).category)
        val nach = e("AD-SBIINB-S", "Dear Customer, Your A/C XXXXX7777 has a debit by NACH of Rs 25,000.00 on 05/11/26. Avl Bal Rs 30,000.00.-SBI")
        assertEquals("Investments › Other", run(nach).getValue(nach.key).category)
    }

    @Test fun userRuleAndRowNoteWin() {
        val swiggy = e("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?")
        assertEquals("Groceries › Other", run(swiggy, rules = mapOf("SWIGGY" to "Groceries")).getValue(swiggy.key).category)
        val r = run(swiggy, notes = mapOf(swiggy.key to RowNote(category = "Health")), rules = mapOf("SWIGGY" to "Groceries"))
        assertEquals("Health › Other", r.getValue(swiggy.key).category)
        assertEquals(true, r.getValue(swiggy.key).categoryByUser)
    }

    @Test fun userCanUnpairAndMarkTransfer() {
        val r = run(iciciToSbi, sbiIn, notes = mapOf(iciciToSbi.key to RowNote(override = RowOverride.SPEND)))
        assertEquals(RowKind.SPEND, r.getValue(iciciToSbi.key).kind)
        assertEquals(RowKind.MONEY_IN, r.getValue(sbiIn.key).kind)

        val rent = e("CP-EQUTAS-S", "INR 300.00 debited from Equitas-4444 via UPI -Ref:600000000041 to ASHA VERMA on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        assertEquals(RowKind.TRANSFER, run(rent, notes = mapOf(rent.key to RowNote(override = RowOverride.TRANSFER))).getValue(rent.key).kind)
        assertEquals(RowKind.IGNORED, run(rent, notes = mapOf(rent.key to RowNote(override = RowOverride.IGNORE))).getValue(rent.key).kind)
    }

    @Test fun refundOffsetsItsCategory() {
        val refund = e("AD-ICICIT-S", "Orange Health refund of Rs 1,599.00 credited to your ICICI Bank Credit Card XX1234 on 08-NOV-26.")
        val c = run(refund).getValue(refund.key)
        assertEquals(RowKind.SPEND, c.kind)
        assertEquals("Health › Lab tests", c.category)
        assertEquals(-1_599_00L, c.budgetPaise)
    }

    @Test fun eachRowPairsOnce() {
        val a = e("AD-ICICIT-S", "ICICI Bank Acct XX111 debited with Rs 10,000.00 on 01-Nov-26 &amp; Acct XX222 credited.IMPS:600000000051. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766")
        val b = e("AD-ICICIT-S", "ICICI Bank Acct XX111 debited with Rs 10,000.00 on 01-Nov-26 &amp; Acct XX222 credited.IMPS:600000000052. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766")
        val c = e("VA-SBMIND-S", "Your account XX6666 is credited with INR 10000.00 on 01-11-2026. Info:NEFT/IN12000000000001/ASHAVERMA.The Curr bal is  80150.00. SBM BANK (INDIA).")
        val r = run(a, b, c)
        assertEquals(1, listOf(a, b).count { r.getValue(it.key).kind == RowKind.TRANSFER })
    }

    @Suppress("unused")
    private fun SmsTxn.k() = dedupeKey()

    @Test fun billPaidThroughCredIsThatBill() {
        val gas = e("CP-EQUTAS-S", "INR 950.50 debited from Equitas-4444 via UPI -Ref:600000000061 to IOCL INDANE CRED on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        val c = run(gas).getValue(gas.key)
        assertEquals(RowKind.SPEND, c.kind)
        assertEquals("Bills & Utilities › Cooking gas", c.category)
        val sage = e("CP-EQUTAS-S", "INR 48,338.71 debited from Equitas-4444 via UPI -Ref:600000000062 to SAVESAGE SOLUTIO on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        assertEquals(RowKind.TRANSFER, run(sage).getValue(sage.key).kind)
    }

    @Test fun personPaymentsAreSuggestionsToConfirm() {
        val tea = e("CP-EQUTAS-S", "INR 60.00 debited from Equitas-4444 via UPI -Ref:600000000071 to KAPIL ARORA on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        val big = e("CP-EQUTAS-S", "INR 1,200.00 debited from Equitas-4444 via UPI -Ref:600000000072 to UDIT KUMAR on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        val r = run(tea, big)
        assertEquals("Everyday UPI › Other", r.getValue(tea.key).category)
        assertEquals(true, r.getValue(tea.key).toConfirm)
        assertNull(r.getValue(big.key).category)
        assertEquals(true, r.getValue(big.key).toConfirm)
        // A lower cut-off leaves the ₹60 blank; confirming (a row note) clears "to confirm".
        val low = Classifier.classify(listOf(tea), emptyMap(), emptyMap(), lines, smallUpiPaise = 50_00).single()
        assertNull(low.category)
        val done = run(tea, notes = mapOf(tea.key to RowNote("Everyday UPI › Tea & snacks"))).getValue(tea.key)
        assertEquals("Everyday UPI › Tea & snacks", done.category)
        assertEquals(false, done.toConfirm)
        // A shop is not a person.
        val shop = e("CP-EQUTAS-S", "INR 60.00 debited from Equitas-4444 via UPI -Ref:600000000073 to RAMESH STORES on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000")
        assertEquals(false, run(shop).getValue(shop.key).toConfirm)
    }

    @Test fun oldCategoriesMoveIntoTheTree() {
        val petro = e("AD-HDFCBK-S", "Spent Rs.3500 On HDFC Bank Card 4321 At SPR PETRO On 2026-10-04:20:57:43.Not You?")
        assertEquals("Transport › Fuel", run(petro).getValue(petro.key).category)
        assertEquals("Transport › Fuel", run(petro, notes = mapOf(petro.key to RowNote("Utility & Fuel"))).getValue(petro.key).category)
        val district = e("AD-HDFCBK-S", "Spent Rs.6699 On HDFC Bank Card 4321 At DISTRICT DIN On 2026-10-04:20:57:43.Not You?")
        assertEquals("Food › Dining out", run(district).getValue(district.key).category)
        val tree = CategoryTree.of(lines)
        assertEquals("Transport › Fuel", tree.normalise("Fuel"))
        assertEquals("Investments › Other", tree.normalise("MF"))
        assertEquals("Shopping › Electronics & accessories", tree.normalise("Bills & Utilities › Electronics & accessories"))
        assertEquals("Food › Dining out", tree.normalise("food › dining out"))
        val seed = CategoryTree.seed(lines)
        assertEquals("SBM", seed.single { it.path == "Luxury/Travel › Other" }.paidFrom)
        assertEquals("HDFC", seed.single { it.path == "Loans & EMI › Other" }.paidFrom)
    }
}
