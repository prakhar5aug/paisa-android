package app.paisa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import app.paisa.budget.CategoryTree
import app.paisa.budget.RowKind
import app.paisa.sms.LedgerRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Date range shown on the Ledger tab. */
sealed interface DateRange {
    fun bounds(today: LocalDate): Pair<LocalDate, LocalDate>?
    fun label(today: LocalDate): String

    data object ThisMonth : DateRange {
        override fun bounds(today: LocalDate) = YearMonth.from(today).let { it.atDay(1) to it.atEndOfMonth() }
        override fun label(today: LocalDate) = "This month"
    }
    data object LastMonth : DateRange {
        override fun bounds(today: LocalDate) = YearMonth.from(today).minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        override fun label(today: LocalDate) = "Last month"
    }
    data object Last3Months : DateRange {
        override fun bounds(today: LocalDate) = YearMonth.from(today).minusMonths(2).atDay(1) to today
        override fun label(today: LocalDate) = "Last 3 months"
    }
    data object ThisYear : DateRange {
        override fun bounds(today: LocalDate) = today.withDayOfYear(1) to today
        override fun label(today: LocalDate) = "This year"
    }
    data object All : DateRange {
        override fun bounds(today: LocalDate): Pair<LocalDate, LocalDate>? = null
        override fun label(today: LocalDate) = "All dates"
    }
    data class Custom(val from: LocalDate, val to: LocalDate) : DateRange {
        override fun bounds(today: LocalDate) = from to to
        override fun label(today: LocalDate): String {
            val f = DateTimeFormatter.ofPattern("d MMM", IN)
            return "${from.format(f)} – ${to.format(f)}"
        }
    }

    companion object {
        val presets: List<DateRange> = listOf(ThisMonth, LastMonth, Last3Months, ThisYear, All)
    }
}

/** Category filter on the Ledger tab. */
sealed interface CategoryFilter {
    val label: String
    fun matches(r: LedgerRow): Boolean

    data object Any : CategoryFilter {
        override val label = "All categories"
        override fun matches(r: LedgerRow) = true
    }
    data object Needs : CategoryFilter {
        override val label = "Needs category"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SPEND && r.c.category == null
    }
    data object Spends : CategoryFilter {
        override val label = "All spends"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SPEND
    }
    data object Transfers : CategoryFilter {
        override val label = "Transfers"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.TRANSFER
    }
    data object MoneyIn : CategoryFilter {
        override val label = "Money in"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.MONEY_IN
    }
    data object LeftOut : CategoryFilter {
        override val label = "Left out"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.IGNORED
    }
    data object Split : CategoryFilter {
        override val label = "Split with others"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SPEND && r.c.sharePaise != null
    }
    data object Passed : CategoryFilter {
        override val label = "Pass-through"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.PASS_THROUGH || r.c.forOthers
    }
    data object PaidBack : CategoryFilter {
        override val label = "Paid back"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SETTLEMENT
    }
    data object ToConfirm : CategoryFilter {
        override val label = "To confirm"
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SPEND && r.c.toConfirm
    }
    /** Every row in one major, whatever its minor. */
    data class Major(val name: String) : CategoryFilter {
        override val label get() = name
        override fun matches(r: LedgerRow) =
            r.c.kind == RowKind.SPEND && r.c.category?.let { CategoryTree.major(it) }.equals(name, ignoreCase = true)
    }
    /** One minor, given as its path ("Food › Dining out"). */
    data class Minor(val path: String) : CategoryFilter {
        override val label get() = CategoryTree.minor(path).ifEmpty { path }
        val major: String get() = CategoryTree.major(path)
        override fun matches(r: LedgerRow) = r.c.kind == RowKind.SPEND && r.c.category.equals(path, ignoreCase = true)
    }

    companion object {
        val fixed: List<CategoryFilter> = listOf(Any, Needs, ToConfirm, Spends, Split, Transfers, MoneyIn, PaidBack, Passed, LeftOut)
    }
}

internal fun List<LedgerRow>.filtered(range: DateRange, cat: CategoryFilter, today: LocalDate = LocalDate.now()): List<LedgerRow> {
    val b = range.bounds(today)
    return filter { r -> (b == null || r.txn.date in b.first..b.second) && cat.matches(r) }
}

/** A filter another tab asks the Ledger to show, e.g. a tapped Dashboard cell. The Ledger takes it once. */
object LedgerJump {
    var pending by androidx.compose.runtime.mutableStateOf<Pair<DateRange, CategoryFilter>?>(null)
}
