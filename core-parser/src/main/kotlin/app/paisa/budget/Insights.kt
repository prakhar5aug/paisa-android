package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** Budget advice, pace, policies and per-account figures for the Dashboard and Wealth tabs. */
object Insights {

    // ---------- budget signals (same rule as the web dashboard) ----------

    enum class Signal { NO_BUDGET, LEARNING, ON_TRACK, SPIKE, RAISE, LOWER, CONTROL }

    data class Advice(val signal: Signal, val text: String, val detail: String, val suggestPaise: Long? = null)

    /** Signal sensitivity: a wider or narrower band around the usual monthly swing. */
    enum class Sensitivity(val label: String, val factor: Double) { RELAXED("Relaxed", 1.6), NORMAL("Normal", 1.0), STRICT("Strict", 0.6) }

    /**
     * Advice for a monthly budget from [history], the group's spends per month, oldest first, ending with
     * the month shown. The band is the usual month-to-month swing (at least 3% of the budget) times the
     * sensitivity; the level is the average of the last 3 months.
     */
    fun advise(history: List<Long>, budgetPaise: Long, sens: Sensitivity = Sensitivity.NORMAL): Advice {
        val b = budgetPaise.toDouble()
        if (budgetPaise <= 0) return Advice(Signal.NO_BUDGET, "No budget yet", "Set one with Edit budgets")
        if (history.size < 3) return Advice(Signal.LEARNING, "Learning", "Needs 3 months of spends (has ${history.size})")
        val h = history.map { it.toDouble() }
        val diffs = h.zipWithNext { a, c -> c - a }
        val band = maxOf(sd(diffs) / sqrt(2.0), b * 0.03) * sens.factor
        val level = h.takeLast(3).average()
        val slope = slope(h.takeLast(6))
        if (level - b > band) {
            if (slope > maxOf(band / 2, b * 0.03)) return Advice(Signal.CONTROL, "Control spending", "Climbing ${r(slope)} a month")
            val v = roundUp500(level)
            return Advice(Signal.RAISE, "Raise budget to ${r(v.toDouble())}", "Steady about ${r(level - b)} over", v)
        }
        if (b - level > 2 * band) {
            val v = roundUp500(level + band)
            return Advice(Signal.LOWER, "Lower budget to ${r(v.toDouble())}", "Using ${(level / b * 100).toInt()}% for 3 months", v)
        }
        if (h.last() > b + band) return Advice(Signal.SPIKE, "Spike this month", "Above its usual swing once")
        return Advice(Signal.ON_TRACK, "On track", "Usual swing ±${r(band)}")
    }

    /** One budget line's spends for each month from [from] to [to], oldest first. [lines] are all the budget lines. */
    fun history(rows: List<Classified>, major: String, from: YearMonth, to: YearMonth, lines: Collection<String> = listOf(major)): List<Long> {
        val by = rows.filter { it.kind == RowKind.SPEND && it.category?.let { c -> Split.lineOf(c, lines) }.equals(major, ignoreCase = true) }
            .groupBy { YearMonth.from(it.txn.date) }.mapValues { (_, v) -> v.sumOf { it.budgetPaise } }
        val out = ArrayList<Long>()
        var m = from
        while (m <= to) { out += by[m] ?: 0; m = m.plusMonths(1) }
        return out
    }

    private fun sd(a: List<Double>): Double {
        if (a.isEmpty()) return 0.0
        val m = a.average()
        return sqrt(a.sumOf { (it - m) * (it - m) } / a.size)
    }

    private fun slope(a: List<Double>): Double {
        val mx = (a.size - 1) / 2.0
        val my = a.average()
        var p = 0.0; var q = 0.0
        a.forEachIndexed { x, y -> p += (x - mx) * (y - my); q += (x - mx) * (x - mx) }
        return if (q == 0.0) 0.0 else p / q
    }

    private fun roundUp500(paise: Double): Long = (ceil(paise / 500_00) * 500_00).toLong()

    private fun r(paise: Double): String = "₹" + "%,d".format(Math.round(abs(paise) / 100))

    // ---------- pace ----------

    /** Spends in monthly-budgeted groups so far this month, against an even line to their total budget. */
    data class Pace(val budgetPaise: Long, val day: Int, val days: Int, val cumulative: List<Long>) {
        val spentPaise: Long get() = cumulative.lastOrNull() ?: 0
        /** Where an even line to the budget would be today. */
        val evenPaise: Long get() = budgetPaise * day / days
        /** Month-end spend at today's rate. */
        val projectedPaise: Long get() = if (day == 0) 0 else spentPaise * days / day
        /** Days left in the month, today included. */
        val daysLeft: Int get() = days - day + 1
        /** What can still go out each day, today included, to end on budget. Below zero once over. */
        val perDayPaise: Long get() = (budgetPaise - spentPaise) / daysLeft
    }

    fun pace(rows: List<Classified>, budgets: List<Budget>, today: LocalDate): Pace? {
        val monthly = budgets.filter { !it.yearly && it.paise > 0 }
        if (monthly.isEmpty()) return null
        val majors = monthly.map { it.major.lowercase() }.toSet()
        val lines = budgets.filter { it.paise > 0 }.map { it.major }
        val month = YearMonth.from(today)
        val byDay = rows.filter {
            it.kind == RowKind.SPEND && YearMonth.from(it.txn.date) == month &&
                it.category?.let { c -> Split.lineOf(c, lines)?.lowercase() in majors } == true
        }.groupBy { it.txn.date.dayOfMonth }.mapValues { (_, v) -> v.sumOf { it.budgetPaise } }
        var run = 0L
        val cumulative = (1..today.dayOfMonth).map { d -> run += byDay[d] ?: 0; run }
        return Pace(monthly.sumOf { it.paise }, today.dayOfMonth, month.lengthOfMonth(), cumulative)
    }

    // ---------- payees ----------

    data class Payee(val name: String, val paise: Long, val count: Int)

    /** The month's biggest payees by spend, by the name in the SMS (case ignored). Rows without a name are left out. */
    fun payees(rows: List<Classified>, month: YearMonth, top: Int = 5): List<Payee> =
        rows.filter { it.kind == RowKind.SPEND && YearMonth.from(it.txn.date) == month }
            .mapNotNull { r -> r.txn.counterparty?.trim()?.takeIf { it.isNotEmpty() }?.let { it to r } }
            .groupBy { it.first.lowercase() }
            .map { (_, v) -> Payee(v.first().first, v.sumOf { it.second.budgetPaise }, v.size) }
            .filter { it.paise > 0 }
            .sortedByDescending { it.paise }
            .take(top)

    // ---------- yearly policies ----------

    data class Policy(val name: String, val premiumPaise: Long, val dueMonth: Int)

    /** The next month this policy falls due, this month included. */
    fun nextDue(p: Policy, today: LocalDate): YearMonth {
        val m = YearMonth.of(today.year, p.dueMonth.coerceIn(1, 12))
        return if (m < YearMonth.from(today)) m.plusYears(1) else m
    }

    /** What should be put aside by now: a twelfth for each month since it was last due, all of it in the due month. */
    fun setAside(p: Policy, today: LocalDate): Long {
        val untilDue = java.time.temporal.ChronoUnit.MONTHS.between(YearMonth.from(today), nextDue(p, today)).toInt()
        return p.premiumPaise * (12 - untilDue) / 12
    }

    // ---------- accounts from SMS ----------

    data class AccountLine(
        val key: String, val label: String, val isCard: Boolean,
        val balancePaise: Long?, val balanceOn: LocalDate?,
        val limitPaise: Long?, val inPaise: Long, val outPaise: Long,
    )

    /**
     * One line per account seen in SMS: its latest reported balance (bank) or available limit (card),
     * and money in and out of it in [month], transfers included. Every row counts for the balance, since the
     * bank's latest figure is live whatever the user left out; only [counted] rows count for in and out.
     */
    fun accounts(rows: List<Classified>, month: YearMonth, counted: (Classified) -> Boolean = { it.kind != RowKind.IGNORED }): List<AccountLine> =
        rows.groupBy { it.txn.accountKey }.map { (key, list) ->
            val t = list.first().txn
            val bal = latest(list) { it.balancePaise }?.txn
            val inMonth = list.filter { YearMonth.from(it.txn.date) == month && counted(it) }
            AccountLine(
                key = key,
                label = Banks.account(t),
                isCard = t.instrument == Instrument.CREDIT_CARD,
                balancePaise = bal?.balancePaise,
                balanceOn = bal?.date,
                limitPaise = latest(list) { it.availableLimitPaise }?.txn?.availableLimitPaise,
                inPaise = inMonth.filter { it.txn.direction == Direction.CREDIT }.sumOf { it.txn.amountPaise },
                outPaise = inMonth.filter { it.txn.direction == Direction.DEBIT }.sumOf { it.txn.amountPaise },
            )
        }.sortedWith(compareBy({ it.isCard }, { it.label }))

    /**
     * The newest row that reports [field], by transaction date. SMS dates have no time, so when several on
     * that day report it, follow the chain (as the web dashboard does): each row's figure before the
     * transaction (after + debit, or after − credit) is an earlier row's figure after it, and the row no
     * other row continues from is the latest. If the chain doesn't settle it, the row that arrived last wins.
     * [rows] are newest first, as the Ledger keeps them.
     */
    internal fun latest(rows: List<Classified>, field: (app.paisa.parser.SmsTxn) -> Long?): Classified? {
        val with = rows.filter { field(it.txn) != null }
        val top = with.maxOfOrNull { it.txn.date } ?: return null
        val day = with.filter { it.txn.date == top }
        if (day.size > 1) {
            fun before(r: Classified) = field(r.txn)!! + if (r.txn.direction == Direction.CREDIT) -r.txn.amountPaise else r.txn.amountPaise
            val ends = day.filter { r -> day.none { o -> o !== r && before(o) == field(r.txn) } }
            if (ends.size == 1) return ends.single()
        }
        return day.first()
    }
}
