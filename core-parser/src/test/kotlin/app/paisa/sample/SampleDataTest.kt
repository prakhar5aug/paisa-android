package app.paisa.sample

import app.paisa.budget.Classifier
import app.paisa.budget.Entry
import app.paisa.budget.PassThrough
import app.paisa.budget.RowKind
import app.paisa.budget.Splits
import app.paisa.parser.Direction
import app.paisa.parser.ParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SampleDataTest {

    private val today = LocalDate.of(2026, 12, 18)
    private val sample = SampleData.build(today)

    private fun classified(s: SampleData.Sample = sample) = s.sms.mapNotNull { (SampleData.parse(it.sender, it.body) as? ParseResult.Txn)?.txn }
        .map { Entry(it.dedupeKey(), it) }
        .let { Classifier.classify(it, s.notes, emptyMap(), emptyList(), s.splits, s.settlements, Classifier.DEFAULT_SMALL_UPI_PAISE, s.passLinks) }

    @Test fun sameStoryEveryTime() {
        assertEquals(sample, SampleData.build(today))
    }

    @Test fun encodeDecodeRoundTrip() {
        val txns = sample.sms.filter { it.sender == SampleData.SENDER }.map { SampleData.decode(it.body)!! }
        txns.forEach { assertEquals(it, SampleData.decode(SampleData.encode(it))) }
        assertTrue(txns.size in 200..400)
    }

    @Test fun datesStayInTheLastThreeMonths() {
        val dates = sample.sms.mapNotNull { SampleData.decode(it.body)?.date }
        assertTrue(dates.all { !it.isAfter(today) && !it.isBefore(LocalDate.of(2026, 10, 1)) })
    }

    @Test fun noDuplicateRows() {
        val keys = sample.sms.mapNotNull { SampleData.decode(it.body)?.dedupeKey() }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun everyStateShowsUp() {
        val rows = classified()
        val kinds = rows.map { it.kind }.toSet()
        assertTrue(kinds.containsAll(listOf(RowKind.SPEND, RowKind.TRANSFER, RowKind.MONEY_IN, RowKind.SETTLEMENT, RowKind.PASS_THROUGH)))
        assertTrue("needs category", rows.any { it.kind == RowKind.SPEND && it.category == null && !it.toConfirm })
        assertTrue("to confirm, suggested", rows.any { it.toConfirm && it.category != null })
        assertTrue("to confirm, blank", rows.any { it.toConfirm && it.category == null })
        assertTrue("refund", rows.any { it.kind == RowKind.SPEND && it.txn.direction == Direction.CREDIT && it.category != null })
        assertTrue("card bill", rows.any { it.txn.isCardBillPayment && it.kind == RowKind.TRANSFER })
        assertTrue("paid for someone", rows.any { it.forOthers })
        assertTrue("split share", rows.any { it.sharePaise != null && it.sharePaise!! > 0 })
        val majors = rows.mapNotNull { it.category?.substringBefore(" › ") }.toSet()
        assertTrue("most majors used: $majors", majors.size >= 15)

        val owed = Splits.owed(rows, sample.splits, sample.settlements)
        assertTrue(owed.any { it.leftPaise > 0 })
        assertTrue(owed.any { it.leftPaise == 0L })
        assertTrue(PassThrough.holdings(rows, sample.passLinks).any { it.heldPaise > 0 })
    }

    @Test fun ownTransfersArePaired() {
        val rows = classified()
        val transfers = rows.filter { it.kind == RowKind.TRANSFER && it.pairId != null }
        assertTrue(transfers.size >= 12)
    }

    @Test fun workedOnTheFirstOfAMonthToo() {
        val early = SampleData.build(LocalDate.of(2027, 1, 1))
        assertTrue(early.sms.size > 100)
        assertTrue(classified(early).isNotEmpty())
    }

    @Test fun unreadMessageGoesToCouldntRead() {
        val unread = sample.sms.single { it.sender == SampleData.UNREAD_SENDER }
        assertEquals(ParseResult.Unrecognised, SampleData.parse(unread.sender, unread.body))
    }
}
