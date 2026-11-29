package app.paisa.budget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PlanImportTest {

    private var n = 0
    private fun parse(s: String) = PlanImport.parse(s) { "id${++n}" }

    @Test fun readsBudgetAndYearlyLines() {
        val r = parse(
            """
            Budget, Groceries, 12500, Equitas, Expense
            Budget, Loan, 1,08,632, HDFC, EMI
            Budget	Luxury/Travel	25000	SBM
            Yearly, Car insurance, 20000, August, 2026-08-15, 20000
            Yearly, Scooter insurance, 2000, 10
            """.trimIndent(),
        )
        assertEquals(emptyList<String>(), r.errors)
        assertEquals(BudgetLine("Groceries", 12_500_00, "Equitas", LineKind.EXPENSE), r.lines[0])
        assertEquals(BudgetLine("Loan", 1_08_632_00, "HDFC", LineKind.EMI), r.lines[1])
        assertEquals("SBM", r.lines[2].paidFrom)
        assertEquals(YearlyBill("id1", "Car insurance", 20_000_00, 8, LocalDate.of(2026, 8, 15), 20_000_00), r.bills[0])
        assertEquals(10, r.bills[1].dueMonth)
        assertEquals(2_000_00L, r.bills[1].annualPaise)
    }

    @Test fun reportsBadLines() {
        val r = parse("Budget, Food\nhello\nBudget, Food, lots")
        assertEquals(3, r.errors.size)
        assertEquals(0, r.lines.size)
    }
}
