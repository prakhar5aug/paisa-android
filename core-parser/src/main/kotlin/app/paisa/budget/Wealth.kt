package app.paisa.budget

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Things the user owns that SMS doesn't report, typed in on the Wealth tab. */
enum class AssetKind(val label: String, val monthly: Boolean, val grows: Boolean) {
    EPF("EPF", true, false),
    NPS("NPS", true, false),
    PPF("PPF", true, false),
    INVESTMENT("Mutual funds and stocks", false, false),
    PROPERTY("Property", false, true),
    OTHER("Other", false, false),
}

/**
 * [valuePaise] on [asOf]. EPF, NPS and PPF add [monthlyPaise] for each full month since then; property
 * grows by [growthPct] a year and can name the loan taken for it.
 */
data class Asset(
    val id: String, val kind: AssetKind, val name: String, val valuePaise: Long, val asOf: LocalDate,
    val monthlyPaise: Long = 0, val growthPct: Double = 0.0, val loanId: String? = null,
) {
    fun estimate(today: LocalDate): Long {
        val months = ChronoUnit.MONTHS.between(asOf, today).coerceAtLeast(0)
        return when {
            kind.monthly -> valuePaise + monthlyPaise * months
            kind.grows && growthPct != 0.0 -> {
                val years = ChronoUnit.DAYS.between(asOf, today).coerceAtLeast(0) / 365.25
                Math.round(valuePaise * (1 + growthPct / 100).pow(years))
            }
            else -> valuePaise
        }
    }
}

/** A loan's [outstandingPaise] on [asOf], paid down by [emiPaise] a month at [ratePct] a year. */
data class Loan(val id: String, val name: String, val outstandingPaise: Long, val emiPaise: Long, val ratePct: Double, val asOf: LocalDate) {

    private val monthlyRate get() = ratePct / 100 / 12

    /** Outstanding today, after each full month's EMI since [asOf]. */
    fun estimate(today: LocalDate): Long {
        var bal = outstandingPaise.toDouble()
        repeat(ChronoUnit.MONTHS.between(asOf, today).coerceIn(0, 1200).toInt()) {
            if (bal <= 0) return 0
            bal = bal * (1 + monthlyRate) - emiPaise
        }
        return Math.round(bal.coerceAtLeast(0.0))
    }

    /** Months and interest left from [fromPaise], or null when the EMI doesn't cover the interest. */
    data class Schedule(val months: Int, val interestPaise: Long)

    fun schedule(fromPaise: Long): Schedule? {
        var bal = fromPaise.toDouble()
        var interest = 0.0
        var n = 0
        while (bal > 0.5) {
            val i = bal * monthlyRate
            if (emiPaise <= i || n >= 1200) return null
            interest += i
            bal = bal + i - emiPaise
            n++
        }
        return Schedule(n, Math.round(interest))
    }

    /** Months and interest saved by paying [extraPaise] once today. */
    fun payoff(extraPaise: Long, today: LocalDate): Pair<Int, Long>? {
        val now = estimate(today)
        val base = schedule(now) ?: return null
        val after = schedule((now - extraPaise).coerceAtLeast(0)) ?: return null
        return (base.months - after.months) to (base.interestPaise - after.interestPaise)
    }
}

object Wealth {
    data class NetWorth(val bankPaise: Long, val assetsPaise: Long, val loansPaise: Long) {
        val totalPaise: Long get() = bankPaise + assetsPaise - loansPaise
    }

    fun netWorth(bankPaise: Long, assets: List<Asset>, loans: List<Loan>, today: LocalDate) =
        NetWorth(bankPaise, assets.sumOf { it.estimate(today) }, loans.sumOf { it.estimate(today) })
}
