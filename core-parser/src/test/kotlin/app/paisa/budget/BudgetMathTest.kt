package app.paisa.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class BudgetMathTest {

    private val nov = YearMonth.of(2026, 11)
    private fun d(s: String) = LocalDate.parse(s)
    private val food = BudgetLine("Food", 5_000_00, "Equitas")

    @Test fun unspentCarriesForwardAndOverspendCarriesAsMinus() {
        val spends = listOf(
            Spend(d("2026-09-10"), "Food", 3_000_00), // 2,000 left
            Spend(d("2026-10-10"), "Food", 6_000_00), // 1,000 over
            Spend(d("2026-11-05"), "Food", 1_000_00),
        )
        val m = BudgetMath.month(nov, listOf(food), emptyList(), spends, carryFrom = YearMonth.of(2026, 9))
        val f = m.lines.single()
        assertEquals(1_000_00L, f.spentPaise)
        assertEquals(1_000_00L, f.carriedPaise)
        assertEquals(5_000_00L, f.leftPaise)
    }

    @Test fun carryStartsAtCarryFrom() {
        val spends = listOf(Spend(d("2026-09-10"), "Food", 0), Spend(d("2026-10-10"), "Food", 3_000_00))
        val f = BudgetMath.month(nov, listOf(food), emptyList(), spends, carryFrom = YearMonth.of(2026, 10)).lines.single()
        assertEquals(2_000_00L, f.carriedPaise)
    }

    @Test fun emiWithNoSpendsIsAssumedPaid() {
        val loan = BudgetLine("Loan", 1_08_632_00, "HDFC", LineKind.EMI)
        val f = BudgetMath.month(nov, listOf(loan), emptyList(), emptyList(), nov).lines.single()
        assertEquals(true, f.assumed)
        assertEquals(1_08_632_00L, f.spentPaise)
        assertEquals(SignalKind.AS_PLANNED, f.signal.kind)
    }

    @Test fun uncategorisedAndUnbudgetedShowAsExtraLines() {
        val spends = listOf(Spend(d("2026-11-03"), null, 700_00), Spend(d("2026-11-03"), "Pets", 900_00))
        val m = BudgetMath.month(nov, listOf(food), emptyList(), spends, nov)
        assertEquals(setOf("Food", "Uncategorised", "Pets"), m.lines.map { it.category }.toSet())
        assertEquals(1, m.uncategorisedCount)
        assertEquals(1_600_00L, m.spentPaise)
    }

    @Test fun billRowsStayOutOfMonthlyLines() {
        val bill = YearlyBill("b1", "Car insurance", 24_000_00, 8, null, null)
        val spends = listOf(Spend(d("2026-08-15"), Categories.billCategory("b1"), 24_000_00))
        val m = BudgetMath.month(nov, listOf(food), listOf(bill), spends, nov)
        assertEquals(0L, m.spentPaise)
        assertEquals(2_000_00L, m.billsMonthlyPaise)
        val paid = BudgetMath.withLedgerPayments(listOf(bill), spends).single()
        assertEquals(d("2026-08-15"), paid.lastPaidOn)
        assertEquals(24_000_00L, paid.lastPaidPaise)
    }

    @Test fun billFundBuildsMonthlyWithCarry() {
        // 24k a year, paid 22k in Aug: 2k carried, plus 3 months x 2k by November.
        val bill = YearlyBill("b1", "Health policy", 24_000_00, 8, d("2026-08-15"), 22_000_00)
        val f = BudgetMath.funds(listOf(bill), today = d("2026-11-29")).single()
        assertEquals(2_000_00L, f.monthlyPaise)
        assertEquals(2_000_00L, f.carriedPaise)
        assertEquals(8_000_00L, f.balancePaise)
        assertEquals(9, f.monthsLeft)
        assertNull(f.catchUpPaise)
    }

    @Test fun billFundBehindAsksToCatchUp() {
        val bill = YearlyBill("b1", "Policy", 1_20_000_00, 1, d("2026-04-18"), 1_20_000_00)
        val f = BudgetMath.funds(listOf(bill), today = d("2026-11-29")).single()
        // 7 months x 10k = 70k in fund; 2 months left to find 50k.
        assertEquals(70_000_00L, f.balancePaise)
        assertEquals(25_000_00L, f.catchUpPaise)
    }

    @Test fun signalsMatchDashboardRules() {
        assertEquals(SignalKind.LEARNING, BudgetMath.signal(5_000_00, false, listOf(1, 2), 1.0).kind)
        val raise = BudgetMath.signal(5_000_00, false, listOf(8_000_00, 8_100_00, 7_900_00, 8_000_00), 1.0)
        assertEquals(SignalKind.RAISE, raise.kind)
        assertEquals(8_000_00L, raise.suggestPaise)
        assertEquals(SignalKind.LOWER, BudgetMath.signal(5_000_00, false, listOf(1_000_00, 1_000_00, 1_000_00), 1.0).kind)
        assertEquals(SignalKind.ON_TRACK, BudgetMath.signal(5_000_00, false, listOf(5_000_00, 4_900_00, 5_100_00), 1.0).kind)
    }

    @Test fun rupeesUseIndianGrouping() {
        assertEquals("₹1,08,632", BudgetMath.rupees(1_08_632_00.0))
        assertEquals("₹500", BudgetMath.rupees(500_00.0))
    }
}
