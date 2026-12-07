package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.SmsTxn
import kotlin.math.abs

/**
 * Confirmation-only SMS (a fund purchase "is Successful") name no account. Each one stands in for its bank
 * debit until that SMS arrives: then it is dropped so the money counts once.
 */
object Confirmations {

    /** The bank debit may be dated a few days either side of the confirmation. */
    private const val MAX_DAYS = 3L

    /** Returns the entries to keep, with each remaining confirmation placed on the bank's only account if it has one. */
    fun resolve(entries: List<Entry>): List<Entry> {
        val real = entries.filterNot { it.txn.confirmationOnly }
        return entries.mapNotNull { e ->
            val t = e.txn
            if (!t.confirmationOnly) return@mapNotNull e
            if (real.any { matches(t, it.txn) }) return@mapNotNull null
            val accounts = real.map { it.txn }.filter { it.bank == t.bank && it.instrument == t.instrument && it.last4 != null }
                .map { it.last4 }.distinct()
            if (t.last4 == null && accounts.size == 1) e.copy(txn = t.copy(last4 = accounts.single())) else e
        }
    }

    private fun matches(c: SmsTxn, t: SmsTxn): Boolean =
        t.bank == c.bank && t.instrument == c.instrument && t.direction == Direction.DEBIT &&
            t.amountPaise == c.amountPaise && (c.last4 == null || t.last4 == c.last4) &&
            abs(t.date.toEpochDay() - c.date.toEpochDay()) <= MAX_DAYS
}
