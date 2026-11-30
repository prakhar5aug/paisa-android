package app.paisa.budget

import app.paisa.parser.Direction
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** A credit received for someone else, linked to a debit that passed (part of) it on. */
data class PassLink(val creditKey: String, val debitKey: String)

/** Money received for others and not yet passed on. */
data class Holding(val creditKey: String, val heldPaise: Long, val passedOn: List<String>)

/** A debit that looks like the onward payment of a pass-through credit. */
data class PassSuggestion(val creditKey: String, val debitKey: String)

/**
 * Pass-through money: someone sends the user money that the user pays onward (a card offer booked for
 * a friend, a bill paid on someone's behalf). Both sides are left out of spending, like a transfer.
 */
object PassThrough {

    /** Onward payments are looked for from a day before the credit to this many days after. */
    private const val DAYS_AFTER = 7L

    /** The link id shared by a pass-through credit and its onward debits. */
    fun linkId(creditKey: String): String = "pt-" + Classifier.pairId(creditKey, "pass").removePrefix("tp-")

    fun holdings(rows: List<Classified>, links: List<PassLink>): List<Holding> {
        val byKey = rows.associateBy { it.entry.key }
        return rows.filter { it.kind == RowKind.PASS_THROUGH && it.txn.direction == Direction.CREDIT }.map { c ->
            val out = links.filter { it.creditKey == c.entry.key }.map { it.debitKey }.filter { it in byKey }
            Holding(c.entry.key, (c.txn.amountPaise - out.sumOf { byKey.getValue(it).txn.amountPaise }).coerceAtLeast(0), out)
        }
    }

    /**
     * Debits that may pass on a held credit: not yet linked or a transfer, dated from a day before to a
     * week after, no bigger than what is held (allowing ₹100 or 5% over). Closest amount first.
     */
    fun suggestions(rows: List<Classified>, links: List<PassLink>, holdings: List<Holding>): List<PassSuggestion> {
        val linked = links.map { it.debitKey }.toSet()
        val byKey = rows.associateBy { it.entry.key }
        val debits = rows.filter {
            it.txn.direction == Direction.DEBIT && it.entry.key !in linked &&
                (it.kind == RowKind.SPEND || it.kind == RowKind.MONEY_IN)
        }
        val out = ArrayList<PassSuggestion>()
        for (h in holdings) {
            if (h.heldPaise <= 0) continue
            val credit = byKey[h.creditKey] ?: continue
            val slack = maxOf(100_00L, h.heldPaise / 20)
            debits.filter { d ->
                val days = ChronoUnit.DAYS.between(credit.txn.date, d.txn.date)
                days in -1..DAYS_AFTER && d.txn.amountPaise <= h.heldPaise + slack
            }.sortedWith(compareBy<Classified> { abs(it.txn.amountPaise - h.heldPaise) }
                .thenBy { abs(ChronoUnit.DAYS.between(credit.txn.date, it.txn.date)) })
                .take(3)
                .forEach { out += PassSuggestion(h.creditKey, it.entry.key) }
        }
        return out
    }
}
