package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class InsightsTest {

    private var n = 0
    private fun row(
        date: String, rupees: Long, kind: RowKind = RowKind.SPEND, category: String? = "Food › Dining out",
        dir: Direction = Direction.DEBIT, bank: String = "HDFC", inst: Instrument = Instrument.CREDIT_CARD, last4: String = "4321",
        balance: Long? = null, limit: Long? = null, payee: String? = null,
    ): Classified {
        val t = SmsTxn(bank, inst, last4, LocalDate.parse(date), dir, rupees * 100, balancePaise = balance?.times(100),
            reference = "r${n++}", availableLimitPaise = limit?.times(100), counterparty = payee)
        return Classified(Entry(t.dedupeKey(), t), kind, category, null, null, null, false)
    }

    private fun rs(v: Long) = v * 100

    @Test fun adviceFollowsTheWebDashboardRule() {
        assertEquals(Insights.Signal.NO_BUDGET, Insights.advise(listOf(rs(100)), 0).signal)
        assertEquals(Insights.Signal.LEARNING, Insights.advise(listOf(rs(100), rs(100)), rs(5000)).signal)
        assertEquals(Insights.Signal.ON_TRACK, Insights.advise(listOf(rs(4900), rs(5100), rs(5000), rs(4950)), rs(5000)).signal)
        val raise = Insights.advise(listOf(rs(6000), rs(6100), rs(5900), rs(6000)), rs(5000))
        assertEquals(Insights.Signal.RAISE, raise.signal)
        assertEquals(rs(6000), raise.suggestPaise)
        val lower = Insights.advise(listOf(rs(2000), rs(2100), rs(1900), rs(2000)), rs(5000))
        assertEquals(Insights.Signal.LOWER, lower.signal)
        assertEquals(rs(2500), lower.suggestPaise) // 2000 + 3% band of 5000 = 2150, up to the next 500
        assertEquals(Insights.Signal.CONTROL, Insights.advise(listOf(rs(4000), rs(5000), rs(6000), rs(7000), rs(8000)), rs(5000)).signal)
        assertEquals(Insights.Signal.SPIKE, Insights.advise(listOf(rs(4000), rs(4000), rs(4000), rs(6500)), rs(5000)).signal)
    }

    @Test fun historyHasEveryMonthEvenWithoutSpends() {
        val rows = listOf(row("2026-09-03", 100), row("2026-11-03", 300), row("2026-11-04", 50, category = "Transport › Fuel"))
        assertEquals(listOf(rs(100), 0L, rs(300)), Insights.history(rows, "Food", YearMonth.of(2026, 9), YearMonth.of(2026, 11)))
    }

    @Test fun paceCountsOnlyMonthlyBudgetedGroups() {
        val rows = listOf(row("2026-11-02", 300), row("2026-11-05", 200), row("2026-11-05", 999, category = "Insurance › Health"), row("2026-10-30", 700))
        val p = Insights.pace(rows, listOf(Budget("Food", rs(3000)), Budget("Insurance", rs(24000), yearly = true)), LocalDate.of(2026, 11, 10))!!
        assertEquals(rs(500), p.spentPaise)
        assertEquals(rs(1000), p.evenPaise) // 3000 x 10/30
        assertEquals(rs(1500), p.projectedPaise)
        assertEquals(10, p.cumulative.size)
        assertEquals(rs(300), p.cumulative[1])
        assertNull(Insights.pace(rows, emptyList(), LocalDate.of(2026, 11, 10)))
    }

    @Test fun safeToSpendSplitsWhatIsLeftOverTheDaysLeft() {
        val rows = listOf(row("2026-11-02", 1000))
        val p = Insights.pace(rows, listOf(Budget("Food", rs(3000))), LocalDate.of(2026, 11, 11))!!
        assertEquals(20, p.daysLeft) // 11th to 30th
        assertEquals(rs(100), p.perDayPaise) // 2000 left / 20 days
        val over = Insights.pace(rows + row("2026-11-03", 2500), listOf(Budget("Food", rs(3000))), LocalDate.of(2026, 11, 30))!!
        assertEquals(1, over.daysLeft)
        assertEquals(-rs(500), over.perDayPaise)
    }

    @Test fun payeesRankTheMonthsSpendByName() {
        val rows = listOf(
            row("2026-11-02", 300, payee = "Swiggy"), row("2026-11-09", 200, payee = " SWIGGY "),
            row("2026-11-04", 400, payee = "Uber"), row("2026-11-05", 50, payee = "Chai"),
            row("2026-11-06", 900), // no name
            row("2026-10-30", 5000, payee = "Amazon"), // other month
            row("2026-11-07", 7000, RowKind.TRANSFER, null, payee = "Self"),
        )
        val top = Insights.payees(rows, YearMonth.of(2026, 11), top = 2)
        assertEquals(listOf(Insights.Payee("Swiggy", rs(500), 2), Insights.Payee("Uber", rs(400), 1)), top)
    }

    @Test fun policyIsDueOnceAYearAndBuildsUpMonthly() {
        val p = Insights.Policy("Health", rs(24000), 3)
        assertEquals(YearMonth.of(2027, 3), Insights.nextDue(p, LocalDate.of(2026, 12, 5)))
        assertEquals(rs(18000), Insights.setAside(p, LocalDate.of(2026, 12, 5))) // Apr..Dec = 9 months
        assertEquals(rs(24000), Insights.setAside(p, LocalDate.of(2026, 3, 1)))
        assertEquals(rs(2000), Insights.setAside(p, LocalDate.of(2026, 4, 1)))
    }

    @Test fun accountsShowLatestBalanceLimitAndMonthFlows() {
        val rows = listOf(
            row("2026-11-01", 55000, RowKind.TRANSFER, null, bank = "ICICI", inst = Instrument.ACCOUNT, last4 = "111", balance = 20000),
            row("2026-11-03", 80000, RowKind.MONEY_IN, null, Direction.CREDIT, bank = "ICICI", inst = Instrument.ACCOUNT, last4 = "111", balance = 100000),
            row("2026-11-04", 100, RowKind.IGNORED, null, bank = "ICICI", inst = Instrument.ACCOUNT, last4 = "111", balance = 1),
            row("2026-11-05", 378, limit = 120000),
            row("2026-10-05", 500),
        )
        val a = Insights.accounts(rows, YearMonth.of(2026, 11))
        assertEquals(listOf(false, true), a.map { it.isCard })
        val bank = a.first()
        // A row left out of totals still reports the bank's live balance.
        assertEquals(rs(1), bank.balancePaise)
        assertEquals(LocalDate.of(2026, 11, 4), bank.balanceOn)
        assertEquals(rs(80000), bank.inPaise)
        assertEquals(rs(55000), bank.outPaise)
        val card = a.last()
        assertEquals(rs(120000), card.limitPaise)
        assertEquals(rs(378), card.outPaise)
    }

    @Test fun balanceComesFromTheNewestSmsWhateverTheOrder() {
        fun icici(date: String, rupees: Long, dir: Direction, bal: Long) =
            row(date, rupees, if (dir == Direction.CREDIT) RowKind.MONEY_IN else RowKind.SPEND, null, dir, bank = "ICICI", inst = Instrument.ACCOUNT, last4 = "111", balance = bal)
        // The Ledger keeps rows newest first; an old row must not win.
        val rows = listOf(icici("2026-12-01", 500, Direction.DEBIT, 40000), icici("2025-06-01", 100, Direction.DEBIT, 999))
        assertEquals(rs(40000), Insights.accounts(rows, YearMonth.of(2026, 12)).single().balancePaise)
        assertEquals(rs(40000), Insights.accounts(rows.reversed(), YearMonth.of(2026, 12)).single().balancePaise)
        // Same day: 10,000 -> debit 500 -> 9,500 -> credit 2,000 -> 11,500, listed in a muddled order.
        val day = listOf(
            icici("2026-12-02", 500, Direction.DEBIT, 9500),
            icici("2026-12-02", 2000, Direction.CREDIT, 11500),
            icici("2026-12-01", 100, Direction.DEBIT, 10000),
        )
        assertEquals(rs(11500), Insights.accounts(day, YearMonth.of(2026, 12)).single().balancePaise)
    }
}
