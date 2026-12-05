package app.paisa.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WealthTest {

    private val asOf = LocalDate.of(2026, 4, 1)
    private val today = LocalDate.of(2026, 12, 5)

    @Test fun epfAddsTheMonthlyContributionForEachFullMonth() {
        val epf = Asset("1", AssetKind.EPF, "EPF", 10_00_000_00, asOf, monthlyPaise = 15_000_00)
        assertEquals((10_00_000 + 8 * 15_000) * 100L, epf.estimate(today))
        assertEquals(10_00_000_00L, epf.estimate(asOf))
    }

    @Test fun propertyGrowsAndOtherAssetsStayAsTyped() {
        val home = Asset("2", AssetKind.PROPERTY, "Home", 1_00_00_000_00, LocalDate.of(2025, 12, 5), growthPct = 5.0)
        val v = home.estimate(today)
        assertTrue(v in 1_04_99_000_00..1_05_01_000_00)
        assertEquals(5_00_000_00L, Asset("3", AssetKind.INVESTMENT, "MF", 5_00_000_00, asOf, monthlyPaise = 1).estimate(today))
    }

    @Test fun loanIsPaidDownByEachEmi() {
        val loan = Loan("h", "Home", 50_00_000_00, 50_000_00, 8.4, asOf)
        val one = loan.estimate(asOf.plusMonths(1))
        assertEquals(Math.round(50_00_000_00 * (1 + 0.084 / 12)) - 50_000_00, one)
        assertTrue(loan.estimate(today) < one)
        val s = loan.schedule(loan.estimate(today))!!
        assertTrue(s.months in 100..200)
        val (saved, interest) = loan.payoff(5_00_000_00, today)!!
        assertTrue(saved > 0 && interest > 0)
    }

    @Test fun emiBelowInterestHasNoSchedule() {
        assertNull(Loan("x", "X", 50_00_000_00, 10_000_00, 8.4, asOf).schedule(50_00_000_00))
    }

    @Test fun netWorthIsBanksPlusAssetsLessLoans() {
        val nw = Wealth.netWorth(1_00_000_00, listOf(Asset("1", AssetKind.OTHER, "Gold", 2_00_000_00, asOf)),
            listOf(Loan("c", "Car", 50_000_00, 0, 0.0, asOf)), today)
        assertEquals(2_50_000_00L, nw.totalPaise)
    }
}
