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

    /** Sheet major for money that only passed through the user's hands; the dashboard leaves it out. */
    const val PASS_THROUGH = "Pass-through"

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
        /** Full transaction amount when it differs from [amountPaise] (split, paid for others, pass-through). */
        val fullPaise: Long? = null,
        /** Other people on the row: who owes for it, or who the money came from or went to. */
        val person: String = "",
        /** Still owed to the user on a debit paid for others. */
        val owedPaise: Long = 0,
        /** Received for others and not yet passed on (pass-through credit). */
        val holdingPaise: Long = 0,
        /** Shared by a pass-through credit and its onward debits. */
        val linkId: String? = null,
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
    fun outgoing(
        rows: List<Classified>,
        synced: Map<String, String>,
        from: LocalDate? = null,
        owed: List<Owed> = emptyList(),
        holdings: List<Holding> = emptyList(),
        links: List<PassLink> = emptyList(),
    ): Outgoing {
        val out = ArrayList<OutRow>()
        val keep = HashSet<String>()
        val owedBy = owed.groupBy { it.debitKey }
        val held = holdings.associateBy { it.creditKey }
        val byKey = rows.associateBy { it.entry.key }
        for (c in rows) {
            val t = c.txn
            if (from != null && t.date < from) { keep += c.entry.key; continue }
            val category = when {
                c.kind == RowKind.SPEND && c.forOthers && c.budgetPaise == 0L -> CategoryTree.path(PASS_THROUGH, "Paid for someone")
                c.kind == RowKind.SPEND -> c.category ?: ""
                c.kind == RowKind.TRANSFER && t.direction == Direction.DEBIT -> Categories.TRANSFER
                c.kind == RowKind.PASS_THROUGH -> CategoryTree.path(PASS_THROUGH, if (t.direction == Direction.CREDIT) "Received" else "Passed on")
                else -> null
            } ?: continue
            val people = when (c.kind) {
                RowKind.PASS_THROUGH -> {
                    val other = if (t.direction == Direction.CREDIT) links.filter { it.creditKey == c.entry.key }.map { it.debitKey }
                    else links.filter { it.debitKey == c.entry.key }.map { it.creditKey }
                    other.mapNotNull { byKey[it]?.txn?.counterparty }.joinToString(", ")
                }
                else -> owedBy[c.entry.key].orEmpty().joinToString(", ") { it.person }
            }
            keep += c.entry.key
            out += OutRow(
                key = c.entry.key,
                date = t.date.toString(),
                account = Banks.account(t),
                description = (t.counterparty ?: t.channel ?: "") +
                    when {
                        c.forOthers -> " (paid for $people)"
                        c.sharePaise != null -> " (split of ₹${groupIndian(t.amountPaise / 100)}, your share)"
                        else -> ""
                    },
                amountPaise = if (c.kind == RowKind.PASS_THROUGH) 0 else c.budgetPaise,
                category = category,
                confirmed = !c.toConfirm,
                prev = synced[c.entry.key],
                pairId = c.pairId,
                fullPaise = if (c.kind == RowKind.PASS_THROUGH || c.sharePaise != null) t.amountPaise else null,
                person = people,
                owedPaise = owedBy[c.entry.key].orEmpty().sumOf { it.leftPaise },
                holdingPaise = held[c.entry.key]?.heldPaise ?: 0,
                linkId = c.linkId,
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
