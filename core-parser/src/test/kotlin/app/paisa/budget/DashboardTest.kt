package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class DashboardTest {

    private var n = 0
    private fun row(
        date: String, rupees: Long, kind: RowKind, category: String? = null,
        dir: Direction = Direction.DEBIT, share: Long? = null,
    ): Classified {
        val t = SmsTxn("HDFC", Instrument.CREDIT_CARD, "4321", LocalDate.parse(date), dir, rupees * 100, reference = "r${n++}")
        return Classified(Entry(t.dedupeKey(), t), kind, category, null, null, null, false, sharePaise = share?.times(100))
    }

    private val nov = YearMonth.of(2026, 11)
    private val oct = YearMonth.of(2026, 10)

    private val rows = listOf(
        row("2026-11-02", 500, RowKind.SPEND, "Food › Dining out"),
        row("2026-11-03", 300, RowKind.SPEND, "Food › Food delivery"),
        row("2026-11-04", 1000, RowKind.SPEND, "Food › Dining out", share = 250), // split: own share ₹250
        row("2026-11-05", 100, RowKind.SPEND, "Food › Dining out", dir = Direction.CREDIT), // refund
        row("2026-11-06", 2000, RowKind.SPEND, null), // not sorted yet
        row("2026-11-07", 80000, RowKind.MONEY_IN, dir = Direction.CREDIT),
        row("2026-11-08", 55000, RowKind.TRANSFER),
        row("2026-11-08", 55000, RowKind.TRANSFER, dir = Direction.CREDIT),
        row("2026-11-09", 5000, RowKind.PASS_THROUGH, dir = Direction.CREDIT),
        row("2026-11-10", 400, RowKind.SETTLEMENT, dir = Direction.CREDIT),
        row("2026-11-11", 900, RowKind.IGNORED),
        row("2026-10-20", 1200, RowKind.SPEND, "Transport › Fuel"),
        row("2026-10-21", 24000, RowKind.SPEND, "Insurance › Health"),
    )

    @Test fun moneyInAndOutCountOnlySpendsAndMoneyIn() {
        val io = Dashboard.inOut(rows, nov)
        assertEquals(80000_00L, io.inPaise)
        assertEquals((500 + 300 + 250 - 100 + 2000) * 100L, io.outPaise)
        assertEquals(io.inPaise - io.outPaise, io.netPaise)
    }

    @Test fun matrixTotalsMatchTheLedgerSpendsForEachMonth() {
        val months = Dashboard.months(nov, 6)
        assertEquals(listOf(nov, oct), months.take(2))
        val m = Dashboard.matrix(rows, months, CategoryTree.builtIn)
        assertEquals(listOf("Food", "Transport", "Insurance", Dashboard.NOT_SORTED), m.map { it.line.major })
        for (month in months) {
            assertEquals(Dashboard.inOut(rows, month).outPaise, m.sumOf { it.line.at(month) })
        }
        val food = m.first { it.line.major == "Food" }
        assertEquals((500 + 250 - 100) * 100L, food.minors.first { it.minor == "Dining out" }.at(nov))
        assertEquals(food.line.at(nov), food.minors.sumOf { it.at(nov) })
        assertEquals("Food › Food delivery", food.minors.first { it.minor == "Food delivery" }.path)
        assertEquals(emptyList<Dashboard.Line>(), m.last().minors)
    }

    @Test fun monthlyBudgetComparesOneMonth() {
        val s = Dashboard.budgets(rows, listOf(Budget("Food", 1000_00)), nov).single()
        assertEquals(1000_00L, s.budgetPaise)
        assertEquals(950_00L, s.spentPaise)
        assertEquals(50_00L, s.leftPaise)
    }

    @Test fun yearlyBudgetBuildsUpAMonthAtATimeAndCarriesForward() {
        val b = Budget("Insurance", 24000_00, yearly = true)
        assertEquals(2000_00L, b.perMonthPaise)
        val oct = Dashboard.budgets(rows, listOf(b), oct).single()
        assertEquals(20000_00L, oct.budgetPaise) // Jan..Oct
        assertEquals(-4000_00L, oct.leftPaise)
        val nov = Dashboard.budgets(rows, listOf(b), nov).single()
        assertEquals(22000_00L, nov.budgetPaise)
        assertEquals(24000_00L, nov.spentPaise)
        assertEquals(-2000_00L, nov.leftPaise)
    }

    @Test fun zeroBudgetsAreLeftOut() {
        assertEquals(emptyList<BudgetStatus>(), Dashboard.budgets(rows, listOf(Budget("Food", 0)), nov))
    }

    @Test fun salaryInTheLastWeekCountsForTheNextMonthWhenAsked() {
        val salary = row("2026-10-28", 150000, RowKind.MONEY_IN, "Income › Salary", dir = Direction.CREDIT)
        val interest = row("2026-10-29", 50, RowKind.MONEY_IN, "Income › Interest", dir = Direction.CREDIT)
        val early = row("2026-10-20", 1000, RowKind.MONEY_IN, "Income › Salary", dir = Direction.CREDIT)
        val all = listOf(salary, interest, early)
        assertEquals(151050_00L, Dashboard.inOut(all, oct).inPaise)
        assertEquals(1050_00L, Dashboard.inOut(all, oct, salaryEarly = true).inPaise)
        assertEquals(150000_00L, Dashboard.inOut(all, nov, salaryEarly = true).inPaise)
    }

    @Test fun latestSalaryAndSalaryInAMonth() {
        assertEquals(null, Dashboard.latestSalary(rows, salaryEarly = true))
        val sal = listOf(
            row("2026-09-30", 140000, RowKind.MONEY_IN, "Income › Salary", dir = Direction.CREDIT),
            row("2026-10-29", 150000, RowKind.MONEY_IN, "Income › Salary", dir = Direction.CREDIT),
        )
        assertEquals(150000_00L, Dashboard.latestSalary(sal, salaryEarly = true))
        assertEquals(150000_00L, Dashboard.salaryIn(sal, nov, salaryEarly = true))
        assertEquals(150000_00L, Dashboard.salaryIn(sal, oct, salaryEarly = false))
    }

    @Test fun rentHasItsOwnLineApartFromItsMajor() {
        val r = listOf(
            row("2026-11-01", 30000, RowKind.SPEND, "Home & Maintenance › Rent"),
            row("2026-11-02", 800, RowKind.SPEND, "Home & Maintenance › Repairs & electrician"),
        )
        val s = Dashboard.budgets(r, listOf(Budget("Home & Maintenance", 2000_00), Budget(Split.RENT, 30000_00)), nov)
        assertEquals(listOf(800_00L, 30000_00L), s.map { it.spentPaise })
        // Without a Rent line, rent counts under its major.
        assertEquals(30800_00L, Dashboard.budgets(r, listOf(Budget("Home & Maintenance", 2000_00)), nov).single().spentPaise)
    }
}
