package app.paisa.budget

import app.paisa.parser.Direction
import java.time.LocalDate

/**
 * What the app sends to the Google Sheet's Spends tab and how category edits made in the Sheet come
 * back. The Sheet is where categories are fixed up; the app is where the rows come from.
 *
 * Rows sent: every spend (refunds as a minus amount) and the sending side of every transfer, with
 * category "Transfer" so the web dashboard skips it. Money in and rows left out are not sent; a row
 * sent before that has since become one of those is removed from the Sheet.
 *
 * Category conflicts: the app remembers the category it last sent for each row. If the Sheet now
 * holds something else, the user changed it there, and the Sheet's value wins.
 */
object SheetSync {

    data class OutRow(
        val key: String,
        val date: String,
        val account: String,
        val description: String,
        /** Rupees; refunds are negative. */
        val amountPaise: Long,
        /** Category path; the Sheet gets [major] and [minor] in their own columns. */
        val category: String,
        /** False for a payment to a person not yet confirmed by the user. */
        val confirmed: Boolean,
        /** Category last sent for this row, or null if it was never sent. */
        val prev: String?,
        val pairId: String?,
    ) {
        /** Sheet "Major" column: the major, "Transfer", or blank for a category with no major. */
        val major: String get() = when {
            category == Categories.TRANSFER -> category
            CategoryTree.SEP.trim() in category -> CategoryTree.major(category)
            else -> ""
        }

        /** Sheet "Category" column: the minor (or the whole name when there is no major). */
        val minor: String get() = if (CategoryTree.SEP.trim() in category) CategoryTree.minor(category) else category
    }

    data class Outgoing(val rows: List<OutRow>, val remove: List<String>)

    /**
     * Rows to send. Rows dated before [from] are not sent; ones already in the Sheet from an earlier,
     * wider sync stay there untouched.
     */
    fun outgoing(rows: List<Classified>, synced: Map<String, String>, from: LocalDate? = null): Outgoing {
        val out = ArrayList<OutRow>()
        val keep = HashSet<String>()
        for (c in rows) {
            val t = c.txn
            if (from != null && t.date < from) { keep += c.entry.key; continue }
            val category = when {
                c.kind == RowKind.SPEND -> c.category ?: ""
                c.kind == RowKind.TRANSFER && t.direction == Direction.DEBIT -> Categories.TRANSFER
                else -> null
            } ?: continue
            keep += c.entry.key
            out += OutRow(
                key = c.entry.key,
                date = t.date.toString(),
                account = Banks.account(t),
                description = (t.counterparty ?: t.channel ?: "") +
                    (c.sharePaise?.let { " (split of ₹${groupIndian(t.amountPaise / 100)}, your share)" } ?: ""),
                amountPaise = c.budgetPaise,
                category = category,
                confirmed = !c.toConfirm,
                prev = synced[c.entry.key],
                pairId = c.pairId,
            )
        }
        return Outgoing(out, synced.keys.filter { it !in keep }.sorted())
    }

    /**
     * Turns categories changed in the Sheet into row notes. [changed] maps dedupe key to the Sheet's
     * category, "Major › Minor" when the Major column is filled. Returns the notes to save (rows not in the ledger are skipped).
     */
    fun incoming(changed: Map<String, String>, rows: List<Classified>, notes: Map<String, RowNote>): Map<String, RowNote> {
        val byKey = rows.associateBy { it.entry.key }
        val out = HashMap<String, RowNote>()
        for ((key, raw) in changed) {
            val c = byKey[key] ?: continue
            val v = raw.trim()
            val existing = notes[key]
            out[key] = when {
                v.equals(Categories.TRANSFER, ignoreCase = true) -> RowNote(null, RowOverride.TRANSFER)
                v.isEmpty() -> RowNote(null, if (c.kind == RowKind.SPEND) existing?.override else RowOverride.SPEND)
                else -> RowNote(v, if (c.kind == RowKind.SPEND) existing?.override else RowOverride.SPEND)
            }
        }
        return out
    }

    /** 108632 -> "1,08,632". */
    internal fun groupIndian(rupees: Long): String {
        val d = rupees.toString()
        if (d.length <= 3) return d
        return d.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + d.takeLast(3)
    }
}
