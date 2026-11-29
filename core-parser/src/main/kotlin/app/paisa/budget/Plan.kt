package app.paisa.budget

import java.time.LocalDate

/** How a budget line behaves. EMI and Investment lines with no spends seen are assumed paid as planned. */
enum class LineKind(val label: String) { EXPENSE("Expense"), EMI("EMI"), INVESTMENT("Investment");
    companion object {
        fun parse(s: String?): LineKind = entries.firstOrNull { it.label.equals(s?.trim(), ignoreCase = true) || it.name.equals(s?.trim(), ignoreCase = true) } ?: EXPENSE
    }
}

/** One monthly budget line, same fields as "Budget and controls" on the web dashboard. */
data class BudgetLine(
    val category: String,
    val monthlyPaise: Long,
    /** The bank that pays for this line, e.g. "Equitas". Debits from a bank that pays only one line default to it. */
    val paidFrom: String = "",
    val kind: LineKind = LineKind.EXPENSE,
)

/** A yearly payment (insurance, policy) budgeted as a fixed monthly share in its own fund. */
data class YearlyBill(
    val id: String,
    val name: String,
    val annualPaise: Long,
    /** 1 to 12, or null when not known. */
    val dueMonth: Int?,
    val lastPaidOn: LocalDate?,
    val lastPaidPaise: Long?,
)

/** What the user set on one ledger row by hand. */
enum class RowOverride { TRANSFER, SPEND, IGNORE }

data class RowNote(val category: String? = null, val override: RowOverride? = null)
