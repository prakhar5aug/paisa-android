package app.paisa.budget

import app.paisa.parser.ParseResult
import app.paisa.parser.SmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** A fund purchase confirmation waits for its bank debit SMS, and the user confirms it if none comes. */
class ConfirmationsTest {

    private fun e(sender: String, body: String, day: LocalDate): Entry {
        val t = (SmsParser.parse(sender, body, day) as ParseResult.Txn).txn
        return Entry(t.dedupeKey(), t)
    }

    private val fund = e("AX-SBIINB-S", "Transaction of Rs. 5520.00 for SBI Example Fund with reference no. SB000000000000000001 is Successful-SBI", LocalDate.of(2026, 12, 5))
    private val nach = e("VK-CBSSBI-S", "Dear Customer, Your A/C XXXXX947777 has a debit by NACH of Rs 5,520.00 on 05/12/26. Avl Bal Rs 1,10,789.14. Download YONO - SBI", LocalDate.of(2026, 12, 5))
    private val otherSbi = e("VK-CBSSBI-S", "Dear Customer, Your A/C XXXXX947777 has a debit by NACH of Rs 1,000.00 on 01/12/26. Avl Bal Rs 1,10,789.14. Download YONO - SBI", LocalDate.of(2026, 12, 1))

    @Test fun droppedWhenTheBankDebitArrives() {
        val kept = Confirmations.resolve(listOf(fund, nach))
        assertEquals(listOf(nach.key), kept.map { it.key })
    }

    @Test fun waitsOnTheBanksOnlyAccountAndAsksToConfirm() {
        val kept = Confirmations.resolve(listOf(fund, otherSbi))
        val waiting = kept.single { it.key == fund.key }
        assertEquals("7777", waiting.txn.last4)
        val c = Classifier.classify(kept, emptyMap(), emptyMap(), emptyList()).single { it.entry.key == fund.key }
        assertEquals(RowKind.SPEND, c.kind)
        assertTrue(c.toConfirm)
        assertTrue(c.category!!.startsWith("Investments"))
    }

    @Test fun confirmedByTheUserStopsAsking() {
        val kept = Confirmations.resolve(listOf(fund))
        val c = Classifier.classify(kept, mapOf(fund.key to RowNote("Investments › Mutual fund SIP", null)), emptyMap(), emptyList()).single()
        assertFalse(c.toConfirm)
    }
}
