package app.paisa.budget

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Budget signal, same rules as the web dashboard's "Budget vs actual". */
enum class SignalKind { NO_BUDGET, AS_PLANNED, LEARNING, CONTROL, RAISE, LOWER, SPIKE, ON_TRACK }

data class Signal(val kind: SignalKind, val title: String, val detail: String, val bandPaise: Long, val suggestPaise: Long? = null)

data class LineMonth(
    val category: String,
    val budgetPaise: Long,
    val spentPaise: Long,
    /** Unspent budget carried into this month from earlier months (negative when overspent). */
    val carriedPaise: Long,
    val paidFrom: String,
    val kind: LineKind,
    /** EMI or investment line with no spends seen: assumed paid as planned. */
    val assumed: Boolean,
    /** A category with spends but no budget line. */
    val extra: Boolean,
    val signal: Signal,
    /** Spend per month from the first month with data to this month, for the trend line. */
    val history: List<Long>,
) {
    /** Left to spend this month, counting what was carried in. */
    val leftPaise: Long get() = budgetPaise + carriedPaise - spentPaise
}

data class BillFund(
    val bill: YearlyBill,
    val monthlyPaise: Long,
    /** In the fund now, or null when the last payment date is not known. */
    val balancePaise: Long?,
    /** Difference between the premium and what was last paid, carried into the fund. */
    val carriedPaise: Long,
    val monthsLeft: Int?,
    /** Monthly amount needed to reach the premium by the due month when behind, else null. */
    val catchUpPaise: Long?,
)

data class BudgetMonth(
    val month: YearMonth,
    val lines: List<LineMonth>,
    val spentPaise: Long,
    val budgetPaise: Long,
    val billsMonthlyPaise: Long,
    val carriedPaise: Long,
    val carryFrom: YearMonth,
    val uncategorisedCount: Int,
)

/** A spend after classification: month, category (null = uncategorised) and amount (refunds negative). */
data class Spend(val date: LocalDate, val category: String?, val paise: Long)

object BudgetMath {

    /**
     * The budget for [month]. Unspent budget carries forward month to month from [carryFrom]; an
     * overspend carries as a minus. Months come from the first month with any spend (or [carryFrom],
     * whichever is earlier) up to [month], so signals learn from the whole history.
     */
    fun month(
        month: YearMonth,
        lines: List<BudgetLine>,
        bills: List<YearlyBill>,
        spends: List<Spend>,
        carryFrom: YearMonth,
        sensitivity: Double = 1.0,
        today: LocalDate = LocalDate.now(),
    ): BudgetMonth {
        val monthly = spends.filter { Categories.billId(it.category) == null }
        val first = (monthly.minOfOrNull { YearMonth.from(it.date) } ?: month).let { minOf(it, carryFrom, month) }
        val months = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= month }.toList()
        val byCat = HashMap<String, HashMap<YearMonth, Long>>()
        val names = HashMap<String, String>()
        var uncategorised = 0
        for (s in monthly) {
            val name = s.category ?: Categories.UNCATEGORISED
            if (s.category == null && YearMonth.from(s.date) == month) uncategorised++
            val k = name.lowercase()
            names.putIfAbsent(k, name)
            val m = byCat.getOrPut(k) { HashMap() }
            m[YearMonth.from(s.date)] = (m[YearMonth.from(s.date)] ?: 0) + s.paise
        }
        val out = ArrayList<LineMonth>()
        val seen = HashSet<String>()
        for (l in lines) {
            val k = l.category.trim().lowercase()
            if (k.isEmpty() || !seen.add(k)) continue
            val by = byCat[k]
            val assumed = l.kind != LineKind.EXPENSE && by == null
            val a = months.map { if (assumed) l.monthlyPaise else by?.get(it) ?: 0L }
            out += line(l.category.trim(), l.monthlyPaise, l.paidFrom, l.kind, assumed, false, a, months, carryFrom, sensitivity)
        }
        for ((k, by) in byCat) {
            if (k in seen) continue
            val a = months.map { by[it] ?: 0L }
            out += line(names.getValue(k), 0, "", LineKind.EXPENSE, false, true, a, months, carryFrom, sensitivity)
        }
        val billsMonthly = bills.sumOf { it.annualPaise } / 12
        return BudgetMonth(
            month = month,
            lines = out,
            spentPaise = out.sumOf { it.spentPaise },
            budgetPaise = out.sumOf { it.budgetPaise },
            billsMonthlyPaise = billsMonthly,
            carriedPaise = out.sumOf { it.carriedPaise },
            carryFrom = carryFrom,
            uncategorisedCount = uncategorised,
        )
    }

    private fun line(
        name: String, b: Long, paidFrom: String, kind: LineKind, assumed: Boolean, extra: Boolean,
        a: List<Long>, months: List<YearMonth>, carryFrom: YearMonth, sens: Double,
    ): LineMonth {
        val i = a.lastIndex
        // Carried in = what was left over in every earlier month since carryFrom.
        val carried = if (b == 0L) 0L else months.indices.filter { it < i && months[it] >= carryFrom }.sumOf { b - a[it] }
        val firstData = a.indexOfFirst { it != 0L }.let { if (it < 0) i else it }
        val history = a.subList(firstData, a.size)
        return LineMonth(name, b, a[i], carried, paidFrom, kind, assumed, extra, signal(b, assumed, history, sens), history)
    }

    /** Port of the web dashboard's analyse(): usual swing from month-to-month changes, 3-month level and 6-month slope. */
    fun signal(b: Long, assumed: Boolean, h: List<Long>, sens: Double): Signal {
        if (b == 0L) return Signal(SignalKind.NO_BUDGET, "No budget", "Add a budget line for it", 0)
        if (assumed) return Signal(SignalKind.AS_PLANNED, "As planned", "No spends seen; assumed paid in full", 0)
        val floor = b * 0.03
        if (h.size < 3) return Signal(SignalKind.LEARNING, "Learning", "Needs 3 months of spends (has ${h.size})", floor.toLong())
        val diffs = h.zipWithNext { x, y -> (y - x).toDouble() }
        val band = max(sd(diffs) / sqrt(2.0), floor) * sens
        val level = h.takeLast(3).sum() / 3.0
        val slope = slope(h.takeLast(6).map { it.toDouble() })
        if (level - b > band) {
            if (slope > max(band / 2, floor)) return Signal(SignalKind.CONTROL, "Control spending", "Climbing ${rupees(slope)} a month", band.toLong())
            val v = roundUp500(level)
            return Signal(SignalKind.RAISE, "Raise budget to ${rupees(v.toDouble())}", "Steady about ${rupees(level - b)} over", band.toLong(), v)
        }
        if (b - level > 2 * band) {
            val v = roundUp500(level + band)
            return Signal(SignalKind.LOWER, "Lower budget to ${rupees(v.toDouble())}", "Using ${(level / b * 100).toInt()}% for 3 months", band.toLong(), v)
        }
        if (h.last() > b + band) return Signal(SignalKind.SPIKE, "Spike this month", "Above its usual swing once", band.toLong())
        return Signal(SignalKind.ON_TRACK, "On track", "Usual swing ±${rupees(band)}", band.toLong())
    }

    /**
     * Yearly bill funds, same as the web dashboard: each bill gets premium/12 a month from the month it
     * was last paid. What the last payment left over (or went over) carries forward.
     */
    fun funds(bills: List<YearlyBill>, today: LocalDate = LocalDate.now()): List<BillFund> = bills.map { b ->
        val m = b.annualPaise / 12
        val now = YearMonth.from(today)
        val carried = if (b.lastPaidOn != null && (b.lastPaidPaise ?: 0) > 0) b.annualPaise - b.lastPaidPaise!! else 0L
        val bal = b.lastPaidOn?.let {
            val elapsed = max(0L, (now.year * 12L + now.monthValue) - (it.year * 12L + it.monthValue))
            carried + elapsed * m
        }
        val left = b.dueMonth?.let { dm -> ((dm - now.monthValue + 12) % 12).let { if (it == 0) 12 else it } }
        val need = if (bal != null && left != null) (b.annualPaise - bal) / left else null
        BillFund(b, m, bal, carried, left, need?.takeIf { it > m * 11 / 10 })
    }

    /**
     * Ledger rows the user put on a yearly bill count as that bill's payment: the latest one (all rows
     * that day added up) replaces the typed "last paid" when it is newer.
     */
    fun withLedgerPayments(bills: List<YearlyBill>, spends: List<Spend>): List<YearlyBill> = bills.map { b ->
        val mine = spends.filter { Categories.billId(it.category) == b.id }
        val day = mine.maxOfOrNull { it.date } ?: return@map b
        if (b.lastPaidOn != null && b.lastPaidOn > day) return@map b
        b.copy(lastPaidOn = day, lastPaidPaise = mine.filter { it.date == day }.sumOf { it.paise })
    }

    private fun sd(a: List<Double>): Double {
        if (a.isEmpty()) return 0.0
        val m = a.average()
        return sqrt(a.sumOf { (it - m) * (it - m) } / a.size)
    }

    private fun slope(a: List<Double>): Double {
        val n = a.size
        val mx = (n - 1) / 2.0
        val my = a.average()
        var p = 0.0
        var q = 0.0
        a.forEachIndexed { x, y -> p += (x - mx) * (y - my); q += (x - mx) * (x - mx) }
        return if (q == 0.0) 0.0 else p / q
    }

    /** Rounds paise up to the next ₹500. */
    private fun roundUp500(paise: Double): Long = (ceil(paise / 50_000.0) * 50_000).toLong()

    internal fun rupees(paise: Double): String {
        val r = abs(Math.round(paise / 100.0))
        val s = r.toString()
        val grouped = if (s.length <= 3) s else {
            val head = s.dropLast(3)
            head.reversed().chunked(2).joinToString(",").reversed() + "," + s.takeLast(3)
        }
        return (if (paise < 0) "−" else "") + "₹" + grouped
    }
}
