package app.paisa.budget

import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/**
 * Reads a budget plan pasted as text, one item per line, fields split by commas or tabs (so rows
 * copied from a Google Sheet work):
 *
 *     Budget, Groceries, 12500, Equitas, Expense
 *     Yearly, Car insurance, 20000, August, 2026-08-15, 20000
 *
 * Budget fields: category, monthly amount, paid from (optional), kind Expense/EMI/Investment (optional).
 * Yearly fields: name, yearly amount, due month (optional), last paid on (optional), last paid amount (optional).
 */
object PlanImport {

    data class Result(val lines: List<BudgetLine>, val bills: List<YearlyBill>, val errors: List<String>)

    fun parse(text: String, newId: () -> String): Result {
        val lines = ArrayList<BudgetLine>()
        val bills = ArrayList<YearlyBill>()
        val errors = ArrayList<String>()
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, raw ->
            val f = (if ('\t' in raw) raw.split('\t') else splitCommas(raw)).map { it.trim() }
            val type = f[0].lowercase()
            runCatching {
                when {
                    type.startsWith("budget") -> {
                        require(f.size >= 3) { "needs a name and an amount" }
                        lines += BudgetLine(f[1], paise(f[2]), f.getOrElse(3) { "" }, LineKind.parse(f.getOrNull(4)))
                    }
                    type.startsWith("yearly") || type.startsWith("policy") || type.startsWith("bill") -> {
                        require(f.size >= 3) { "needs a name and an amount" }
                        bills += YearlyBill(
                            id = newId(),
                            name = f[1],
                            annualPaise = paise(f[2]),
                            dueMonth = f.getOrNull(3)?.takeIf { it.isNotEmpty() }?.let(::month),
                            lastPaidOn = f.getOrNull(4)?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                            lastPaidPaise = f.getOrNull(5)?.takeIf { it.isNotEmpty() }?.let(::paise),
                        )
                    }
                    else -> error("start the line with Budget or Yearly")
                }
            }.onFailure { errors += "Line ${i + 1}: ${it.message}" }
        }
        return Result(lines, bills, errors)
    }

    /** Commas split fields, except inside an amount like 1,08,632. */
    private fun splitCommas(s: String): List<String> {
        val parts = s.split(',').map { it.trim() }
        val out = ArrayList<String>()
        for (p in parts) {
            val last = out.lastOrNull()
            if (last != null && p.matches(Regex("\\d{2,3}(\\.\\d+)?")) && last.matches(Regex("₹?\\d{1,3}(,\\d{2,3})*"))) out[out.lastIndex] = "$last,$p"
            else out += p
        }
        return out
    }

    internal fun paise(s: String): Long {
        val clean = s.replace(Regex("[₹,\\s]|Rs\\.?|INR", RegexOption.IGNORE_CASE), "")
        require(clean.matches(Regex("\\d+(\\.\\d{1,2})?"))) { "\"$s\" is not an amount" }
        return BigDecimal(clean).movePointRight(2).toLong()
    }

    internal fun month(s: String): Int {
        s.toIntOrNull()?.let { require(it in 1..12) { "month must be 1 to 12" }; return it }
        return Month.entries.firstOrNull {
            it.getDisplayName(TextStyle.FULL, Locale.ENGLISH).startsWith(s.take(3), ignoreCase = true)
        }?.value ?: error("\"$s\" is not a month")
    }
}
