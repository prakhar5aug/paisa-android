package app.paisa.budget

import java.time.YearMonth

/** Needs, wants and savings: the three parts of a 50-30-20 budget. */
enum class Bucket(val label: String, val targetPct: Int) { NEEDS("Needs", 50), WANTS("Wants", 30), SAVINGS("Savings", 20) }

/**
 * 50-30-20 budget presets. Each budget line (a major, or a minor with its own line such as Rent) has a
 * bucket and a share of income. "Fill the rest" keeps the lines the user set by hand, gives every other
 * Needs line its full share, holds Savings at its share, and lets Wants take what is left by its shares.
 * If that leaves Wants below zero, the gap comes out of Savings, and anything still short is a deficit.
 */
object Split {

    val RENT: String = CategoryTree.path("Home & Maintenance", "Rent")
    const val EMI = "Loans & EMI"

    /** A line's default bucket and share of income, in percent. */
    data class Preset(val line: String, val bucket: Bucket, val pct: Double)

    /** From the owner's own plan, scaled to 50-30-20. EMI and Rent share one 29.7% housing share. */
    val PRESETS: List<Preset> = listOf(
        Preset(EMI, Bucket.NEEDS, 29.7), Preset(RENT, Bucket.NEEDS, 29.7),
        Preset("Education", Bucket.NEEDS, 4.8), Preset("Groceries", Bucket.NEEDS, 3.4), Preset("Household help", Bucket.NEEDS, 2.7),
        Preset("Insurance", Bucket.NEEDS, 2.7), Preset("Transport", Bucket.NEEDS, 2.3), Preset("Home & Maintenance", Bucket.NEEDS, 1.6),
        Preset("Health", Bucket.NEEDS, 1.4), Preset("Bills & Utilities", Bucket.NEEDS, 1.1), Preset("Fees & Taxes", Bucket.NEEDS, 0.3),
        Preset("Luxury/Travel", Bucket.WANTS, 14.3), Preset("Entertainment", Bucket.WANTS, 3.1), Preset("Food", Bucket.WANTS, 2.9),
        Preset("Shopping", Bucket.WANTS, 2.9), Preset("Personal care", Bucket.WANTS, 2.9), Preset("Subscriptions", Bucket.WANTS, 1.7),
        Preset("Everyday UPI", Bucket.WANTS, 1.1), Preset("People & Giving", Bucket.WANTS, 1.1),
        Preset("Investments", Bucket.SAVINGS, 20.0),
    )

    /** Minors in a different bucket from their major, though they have no line of their own. */
    val MINOR_BUCKETS: Map<String, Bucket> = mapOf(CategoryTree.path("Health", "Fitness & sports") to Bucket.WANTS)

    /** The budget line a spend in [category] counts against: its own minor's line if there is one, else its major's. */
    fun lineOf(category: String, lines: Collection<String>): String? =
        lines.firstOrNull { it.equals(category, ignoreCase = true) }
            ?: CategoryTree.major(category).let { m -> lines.firstOrNull { it.equals(m, ignoreCase = true) } }

    /** The bucket of a spend in [category], from [buckets] keyed by line, minor path or major. */
    fun bucketOf(category: String, buckets: Map<String, Bucket>): Bucket? {
        val byKey = buckets.mapKeys { it.key.lowercase() }
        return byKey[category.lowercase()] ?: byKey[CategoryTree.major(category).lowercase()]
    }

    /** What filling gave, and what it had to do to balance. */
    data class Fill(val budgets: List<Budget>, val fromSavingsPaise: Long, val deficitPaise: Long, val unplannedPaise: Long)

    /**
     * Budgets for [presets] on [incomePaise] a month. [locked] lines keep their amounts (a yearly line counts
     * its monthly twelfth); lines in neither are left alone. Of the housing pair (EMI, Rent) only [housing]
     * gets the shared share, and neither does when one is locked. Amounts round to ₹100.
     */
    fun fill(incomePaise: Long, presets: List<Preset>, locked: List<Budget>, housing: String = EMI, pair: Set<String> = setOf(EMI, RENT)): Fill {
        fun isLocked(line: String) = locked.any { it.major.equals(line, ignoreCase = true) }
        val housingLocked = presets.any { it.line in pair && isLocked(it.line) }
        val open = presets.filter { !isLocked(it.line) && (it.line !in pair || (!housingLocked && it.line == housing)) }
        fun share(p: Preset) = incomePaise * p.pct / 100
        val lockedSum = locked.sumOf { it.perMonthPaise }
        val needs = open.filter { it.bucket == Bucket.NEEDS }.associate { it.line to share(it) }
        val savings = open.filter { it.bucket == Bucket.SAVINGS }.associate { it.line to share(it) }.toMutableMap()
        val wantsOpen = open.filter { it.bucket == Bucket.WANTS }
        var pool = incomePaise - lockedSum - needs.values.sum() - savings.values.sum()
        var fromSavings = 0.0
        if (pool < 0) {
            val total = savings.values.sum()
            val take = minOf(-pool, total)
            if (take > 0) savings.replaceAll { _, v -> v - take * v / total }
            fromSavings = take
            pool += take
        }
        val deficit = if (pool < 0) -pool else 0.0
        val wantsPool = pool.coerceAtLeast(0.0)
        val wantsPct = wantsOpen.sumOf { it.pct }
        val wants = wantsOpen.associate { it.line to if (wantsPct > 0) wantsPool * it.pct / wantsPct else 0.0 }
        val filled = (needs + savings + wants).map { (line, v) -> Budget(line, round100(v)) }
        val unplanned = if (wantsOpen.isEmpty()) wantsPool else 0.0
        return Fill(locked + filled.filter { it.paise > 0 }, round100(fromSavings), round100(deficit), round100(unplanned))
    }

    private fun round100(paise: Double): Long = Math.round(paise / 100_00) * 100_00

    /** Planned and spent per bucket for [month]. */
    data class BucketLine(val bucket: Bucket, val plannedPaise: Long, val spentPaise: Long)

    fun buckets(rows: List<Classified>, budgets: List<Budget>, buckets: Map<String, Bucket>, month: YearMonth): List<BucketLine> {
        val spent = rows.filter { it.kind == RowKind.SPEND && it.category != null && YearMonth.from(it.txn.date) == month }
            .groupBy { bucketOf(it.category!!, buckets) }.mapValues { (_, v) -> v.sumOf { it.budgetPaise } }
        val planned = budgets.groupBy { bucketOf(it.major, buckets) }.mapValues { (_, v) -> v.sumOf { it.perMonthPaise } }
        return Bucket.entries.map { BucketLine(it, planned[it] ?: 0, spent[it] ?: 0) }
    }
}
