package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import java.time.temporal.ChronoUnit

/** Someone else's part of a spend the user paid for. */
data class Share(val person: String, val paise: Long)

/** A credit linked as [person] paying back their share of the spend [debitKey]. */
data class Settlement(val debitKey: String, val person: String)

/** What one person still owes for one split spend. */
data class Owed(
    val debitKey: String,
    val person: String,
    val sharePaise: Long,
    val paidPaise: Long,
    /** Keys of the credits linked as repayments. */
    val paidBy: List<String>,
    /** Closed short by the user: this much will not come back and counts as the user's own spend. */
    val writtenOffPaise: Long = 0,
) {
    val leftPaise: Long get() = (sharePaise - paidPaise - writtenOffPaise).coerceAtLeast(0)
}

/** A credit that looks like someone paying back their share. */
data class Suggestion(val creditKey: String, val owed: Owed, val exactAmount: Boolean)

/**
 * Splitwise-style splits. A split spend counts only the user's own share in its category; the other
 * shares are owed by those people. Credits linked as repayments are neither spending nor money in.
 */
object Splits {

    /** Repayments are looked for up to this many days after the spend. */
    private const val SUGGEST_DAYS = 60L

    /** The user's own share of a split spend. */
    fun myShare(amountPaise: Long, shares: List<Share>): Long = amountPaise - shares.sumOf { it.paise }

    /** Equal shares for [people] plus the user, any odd paise left with the user. */
    fun equal(amountPaise: Long, people: List<String>): List<Share> {
        val each = amountPaise / (people.size + 1)
        return people.map { Share(it, each) }
    }

    fun owed(
        rows: List<Classified>,
        splits: Map<String, List<Share>>,
        settlements: Map<String, Settlement>,
        writeoffs: Map<Settlement, Long> = emptyMap(),
    ): List<Owed> {
        val byKey = rows.associateBy { it.entry.key }
        val paid = settlements.entries.groupBy({ it.value }, { it.key })
        return splits.flatMap { (debitKey, shares) ->
            if (debitKey !in byKey) return@flatMap emptyList()
            shares.map { s ->
                val credits = paid[Settlement(debitKey, s.person)].orEmpty().filter { it in byKey }
                Owed(debitKey, s.person, s.paise, credits.sumOf { byKey.getValue(it).txn.amountPaise }, credits,
                    writeoffs[Settlement(debitKey, s.person)] ?: 0)
            }
        }
    }

    /**
     * Credits that may be repayments: money in after the spend, within 60 days, from someone whose
     * name loosely matches a person still owing, or of exactly the amount still owed. Best first; each
     * credit is suggested once.
     */
    fun suggestions(rows: List<Classified>, owed: List<Owed>): List<Suggestion> {
        val open = owed.filter { it.leftPaise > 0 }
        if (open.isEmpty()) return emptyList()
        val byKey = rows.associateBy { it.entry.key }
        val credits = rows.filter { it.kind == RowKind.MONEY_IN && it.txn.instrument == Instrument.ACCOUNT && it.txn.channel != "INTEREST" }
        val out = ArrayList<Pair<Int, Suggestion>>()
        for (c in credits) {
            var best: Pair<Int, Suggestion>? = null
            for (o in open) {
                val spend = byKey[o.debitKey] ?: continue
                val days = ChronoUnit.DAYS.between(spend.txn.date, c.txn.date)
                if (days < 0 || days > SUGGEST_DAYS) continue
                val name = namesMatch(o.person, c.txn.counterparty)
                val exact = c.txn.amountPaise == o.leftPaise
                if (!name && !exact) continue
                if (c.txn.amountPaise > o.leftPaise && !name) continue
                val score = (if (name) 2 else 0) + (if (exact) 1 else 0)
                if (best == null || score > best.first) best = score to Suggestion(c.entry.key, o, exact)
            }
            best?.let { out += it }
        }
        return out.sortedByDescending { it.first }.map { it.second }
    }

    /** Loose name match: any word of 3+ letters shared, ignoring case ("Rahul" vs "RAHUL KUMAR S"). */
    fun namesMatch(person: String, counterparty: String?): Boolean {
        if (counterparty == null) return false
        fun words(s: String) = s.uppercase().split(Regex("[^A-Z]+")).filter { it.length >= 3 }.toSet()
        val a = words(person)
        val b = words(counterparty)
        return a.any { w -> b.any { it == w || (w.length >= 4 && it.startsWith(w)) || (it.length >= 4 && w.startsWith(it)) } }
    }

    // ---------- refunds ----------

    /** Merchants and payment gateways whose credits into a bank account are refunds, not income. */
    private val refundPayer = Regex(
        "REFUND|REVERSAL|\\bREV[- ]|\\bRETURN|AMAZON|FLIPKART|MYNTRA|\\bAJIO|NYKAA|MEESHO|TATA ?CLIQ|SWIGGY|ZOMATO|" +
            "ZEPTO|BLINKIT|BIG ?BASKET|INSTAMART|JIOMART|RAZORPAY|\\bPAYU|CASHFREE|BILLDESK|CCAVENUE|JUSPAY|" +
            "MAKEMYTRIP|GOIBIBO|CLEARTRIP|IRCTC|INDIGO|AIR ?INDIA|AKASA|\\bUBER\\b|\\bOLA\\b|BOOKMYSHOW|DECATHLON|" +
            "RELIANCE ?DIGITAL|CROMA|LENSKART|PHARMEASY|\\b1MG\\b|APOLLO",
        RegexOption.IGNORE_CASE,
    )

    /** True for a credit that gives back money spent: a card credit that isn't a bill payment or cashback, or a merchant credit. */
    fun isRefund(t: app.paisa.parser.SmsTxn): Boolean {
        if (t.direction != Direction.CREDIT || t.isCardBillPayment) return false
        if (t.channel == "REFUND") return true
        if (t.channel == "CASHBACK" || t.channel == "INTEREST" || t.channel == "LOAD") return false
        if (t.instrument == Instrument.CREDIT_CARD) return true
        return t.counterparty != null && refundPayer.containsMatchIn(t.counterparty)
    }

    /**
     * The category of the purchase a refund reverses: the latest earlier spend (up to 90 days) with the
     * same merchant, preferring one of the same amount.
     */
    fun purchaseCategory(refund: Classified, spends: List<Classified>): String? {
        val merchant = merchantWord(refund.txn.counterparty) ?: return null
        val before = spends.filter {
            it.kind == RowKind.SPEND && it.category != null && it.txn.direction == Direction.DEBIT &&
                merchantWord(it.txn.counterparty) == merchant &&
                ChronoUnit.DAYS.between(it.txn.date, refund.txn.date) in 0..90
        }
        return (before.filter { it.txn.amountPaise == refund.txn.amountPaise }.maxByOrNull { it.txn.date }
            ?: before.maxByOrNull { it.txn.date })?.category
    }

    /** First real word of a merchant name ("AMAZON PAY IN U" -> "AMAZON"), skipping refund words. */
    internal fun merchantWord(counterparty: String?): String? =
        counterparty?.uppercase()?.split(Regex("[^A-Z0-9]+"))
            ?.firstOrNull { it.length >= 3 && it !in setOf("REFUND", "REV", "REVERSAL", "UPI", "NEFT", "IMPS", "FROM", "THE", "FOR") }
}
