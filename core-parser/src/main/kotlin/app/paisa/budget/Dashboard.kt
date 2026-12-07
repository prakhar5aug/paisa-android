package app.paisa.budget

import java.time.YearMonth

/** A budget for one major: a monthly amount, or a yearly one (e.g. a health policy) spread over 12 months. */
data class Budget(val major: String, val paise: Long, val yearly: Boolean = false) {
    /** What one month gets: the monthly amount, or a twelfth of the yearly one. */
    val perMonthPaise: Long get() = if (yearly) paise / 12 else paise
}

/** How a budget stands in [month]. */
data class BudgetStatus(val budget: Budget, val budgetPaise: Long, val spentPaise: Long) {
    val leftPaise: Long get() = budgetPaise - spentPaise
}

/**
 * The Dashboard tab's numbers, worked out from classified ledger rows with the same rules as the Ledger:
 * only SPEND rows count as money out (the user's own share, refunds subtract), only MONEY_IN rows as money
 * in. Transfers, card bills, pass-through, repayments and ignored rows count on neither side.
 */
object Dashboard {

    /** Row label for spends with no category yet. */
    const val NOT_SORTED = "Not sorted"

    data class InOut(val inPaise: Long, val outPaise: Long) {
        val netPaise: Long get() = inPaise - outPaise
    }

    /**
     * [salaryEarly]: salary that lands in the last 7 days of a month pays for the next one, so it counts as
     * that next month's money in (as on the web dashboard).
     */
    fun inOut(rows: List<Classified>, month: YearMonth, salaryEarly: Boolean = false): InOut = InOut(
        inPaise = rows.filter { it.kind == RowKind.MONEY_IN && moneyInMonth(it, salaryEarly) == month }.sumOf { it.txn.amountPaise },
        outPaise = rows.filter { it.kind == RowKind.SPEND && YearMonth.from(it.txn.date) == month }.sumOf { it.budgetPaise },
    )

    fun isSalary(r: Classified): Boolean =
        r.kind == RowKind.MONEY_IN && r.category?.let { Income.isIncome(it) && CategoryTree.minor(it).equals("Salary", ignoreCase = true) } == true

    /** The month a money-in row counts for. */
    fun moneyInMonth(r: Classified, salaryEarly: Boolean): YearMonth {
        val d = r.txn.date
        val m = YearMonth.from(d)
        return if (salaryEarly && isSalary(r) && m.lengthOfMonth() - d.dayOfMonth < 7) m.plusMonths(1) else m
    }

    /** The last [count] months up to [latest], newest first. */
    fun months(latest: YearMonth, count: Int = 6): List<YearMonth> = (0 until count).map { latest.minusMonths(it.toLong()) }

    /** One line of the spend matrix: a major, or a minor under it. [byMonth] holds only months with spends. */
    data class Line(val major: String, val minor: String?, val byMonth: Map<YearMonth, Long>) {
        val path: String get() = if (minor == null) major else CategoryTree.path(major, minor)
        fun at(m: YearMonth): Long = byMonth[m] ?: 0
        fun total(months: List<YearMonth>): Long = months.sumOf { at(it) }
    }

    data class Group(val line: Line, val minors: List<Line>)

    /**
     * Spends per major (and per minor under it) per month, for [months]. Majors follow the tree's order,
     * then any others found in rows; spends with no category go last under [NOT_SORTED]. Majors with no
     * spends in these months are left out.
     */
    fun matrix(rows: List<Classified>, months: List<YearMonth>, tree: CategoryTree): List<Group> {
        val wanted = months.toSet()
        val spends = rows.filter { it.kind == RowKind.SPEND && YearMonth.from(it.txn.date) in wanted }
        val byMajor = spends.groupBy { it.category?.let { c -> CategoryTree.major(c) } ?: NOT_SORTED }
        val order = tree.majors.map { it.lowercase() }
        val majors = byMajor.keys.sortedWith(compareBy({ it == NOT_SORTED }, { order.indexOf(it.lowercase()).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it }))
        return majors.map { major ->
            val list = byMajor.getValue(major)
            val minors = if (major == NOT_SORTED) emptyList() else
                list.groupBy { CategoryTree.minor(it.category!!).ifEmpty { CategoryTree.OTHER } }
                    .map { (minor, r) -> Line(major, minor, sumByMonth(r)) }
                    .sortedByDescending { it.total(months) }
            Group(Line(major, null, sumByMonth(list)), minors)
        }
    }

    private fun sumByMonth(rows: List<Classified>): Map<YearMonth, Long> =
        rows.groupBy { YearMonth.from(it.txn.date) }.mapValues { (_, r) -> r.sumOf { it.budgetPaise } }

    /**
     * Where each budget stands in [month]. A monthly budget compares that month's spends with its amount. A
     * yearly budget carries forward over the calendar year: it has built up a twelfth for each month from
     * January to [month], less everything spent in those months.
     */
    fun budgets(rows: List<Classified>, budgets: List<Budget>, month: YearMonth): List<BudgetStatus> {
        val spends = rows.filter { it.kind == RowKind.SPEND && it.category != null }
        return budgets.filter { it.paise > 0 }.map { b ->
            val from = if (b.yearly) month.withMonth(1) else month
            val spent = spends.filter {
                CategoryTree.major(it.category!!).equals(b.major, ignoreCase = true) && YearMonth.from(it.txn.date) in from..month
            }.sumOf { it.budgetPaise }
            val built = if (b.yearly) b.perMonthPaise * month.monthValue else b.paise
            BudgetStatus(b, built, spent)
        }
    }

    // ---------- starter budgets ----------

    /** Income the starter budgets assume until a salary is seen. */
    const val STARTER_INCOME_PAISE = 1_00_000_00L

    /** Share of monthly income per group, in percent, from the owner's own plan (adds up to 100). */
    val STARTER_SHARES: List<Pair<String, Int>> = listOf(
        "Loans & EMI" to 41, "Investments" to 21, "Luxury/Travel" to 10, "Education" to 7, "Groceries" to 5,
        "Household help" to 4, "Transport" to 3, "Home & Maintenance" to 2, "Entertainment" to 2, "Health" to 2,
        "Food" to 2, "Bills & Utilities" to 1,
    )

    /** Monthly budgets that split [incomePaise] by [STARTER_SHARES], rounded to ₹100. */
    fun starterBudgets(incomePaise: Long): List<Budget> =
        STARTER_SHARES.map { (major, pct) -> Budget(major, Math.round(incomePaise * pct / 100.0 / 100_00) * 100_00) }

    /**
     * Salary for the latest month that has any, counting late-month salary for the next month when
     * [salaryEarly] is on, or null when no salary has been seen.
     */
    fun latestSalary(rows: List<Classified>, salaryEarly: Boolean): Long? =
        rows.filter { isSalary(it) }.groupBy { moneyInMonth(it, salaryEarly) }
            .maxByOrNull { it.key }?.value?.sumOf { it.txn.amountPaise }
}
