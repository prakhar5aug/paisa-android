package app.paisa.budget

import java.math.BigDecimal

/**
 * The phone side of what the old Apps Script did inside the sheet: merges the rows the app sends into
 * the Spends tab and reads the Categories tab. Used when the app writes to the sheet itself through the
 * Google Sheets API (signed in with Google), so no script is needed.
 *
 * Cells are plain values: a String, a BigDecimal, or null for empty. Dates in the Date column must
 * already be "yyyy-MM-dd" text.
 */
object SheetMerge {

    const val SPENDS = "Spends"
    const val CATEGORIES = "Categories"
    val BASE = listOf("Date", "Account", "Description", "Amount", "Category")
    val EXTRA = listOf(
        "Major", "Confirmed", "Dedupe key", "Source", "Transfer pair id", "Full amount", "Person", "Owed to me", "Holding",
        "Link id", "Direction", "Owner", "Balance after", "Available limit",
    )
    val HEADERS = BASE + EXTRA
    val CATEGORY_HEADERS = listOf("Minor", "Major", "Paid from")

    /** One row the app sends. Empty optional numbers are "" (left blank in the sheet). */
    data class Row(
        val key: String,
        val date: String,
        val account: String,
        val description: String,
        val amount: BigDecimal,
        /** "Major › Minor" as the app has it now. */
        val category: String,
        val minor: String,
        val major: String,
        val confirmed: Boolean,
        val full: Any,
        val person: String,
        val owed: Any,
        val holding: Any,
        val link: String,
        val dir: String,
        val owner: String,
        val bal: Any,
        val limit: Any,
        /** Category last sent for this row, or null when never sent. */
        val prev: String?,
        val pair: String,
    )

    data class Result(
        /** The header row after adding missing columns. */
        val head: List<String>,
        val headChanged: Boolean,
        /** Changed rows: index into the data rows (0 = sheet row 2) to the whole new row. */
        val updates: Map<Int, List<Any?>>,
        /** New rows, written after the last data row. */
        val appends: List<List<Any?>>,
        /** Data row indexes to delete, highest first. */
        val deletes: List<Int>,
        /** Category edited in the sheet, by dedupe key. */
        val changed: Map<String, String>,
    ) {
        val added get() = appends.size
        val updated get() = updates.size
        val removed get() = deletes.size
    }

    private const val SEP = " › "

    /** "Major › Minor" from the two columns, or just the one that is filled. */
    fun joinCat(major: Any?, minor: Any?): String {
        val ma = text(major).trim()
        val mi = text(minor).trim()
        if (ma.isEmpty()) return mi
        if (mi.isEmpty() || mi.equals(ma, ignoreCase = true)) return ma
        return ma + SEP + mi
    }

    /** How a cell compares: numbers without trailing zeros, everything else as text. */
    fun text(v: Any?): String = when (v) {
        null -> ""
        is BigDecimal -> v.stripTrailingZeros().toPlainString()
        is Number -> BigDecimal(v.toString()).stripTrailingZeros().toPlainString()
        is Boolean -> v.toString().uppercase()
        else -> v.toString()
    }

    fun merge(head0: List<String>, data: List<List<Any?>>, rows: List<Row>, remove: List<String>): Result {
        val head = head0.map { it.trim() }.toMutableList()
        var headChanged = head0.isEmpty()
        HEADERS.forEach { h -> if (h !in head) { head += h; headChanged = true } }
        val col = HashMap<String, Int>()
        head.forEachIndexed { i, h -> if (h.isNotEmpty() && h !in col) col[h] = i }
        fun cell(line: List<Any?>, h: String): Any? = line.getOrNull(col.getValue(h))

        val at = HashMap<String, Int>()
        data.forEachIndexed { i, r -> val k = text(cell(r, "Dedupe key")); if (k.isNotEmpty()) at[k] = i }

        val changed = LinkedHashMap<String, String>()
        val updates = LinkedHashMap<Int, List<Any?>>()
        val appends = ArrayList<List<Any?>>()
        for (r in rows) {
            val i = at[r.key]
            val line: MutableList<Any?> = if (i == null) MutableList(head.size) { null }
            else data[i].toMutableList().also { while (it.size < head.size) it += null }
            var edited = false
            if (i != null) {
                val s = joinCat(cell(line, "Major"), cell(line, "Category"))
                edited = if (r.prev == null) s.isNotEmpty() && s != r.category else s != r.prev
                if (edited) changed[r.key] = s
            }
            val want = linkedMapOf<String, Any?>(
                "Date" to r.date, "Account" to r.account, "Description" to r.description, "Amount" to r.amount,
                "Confirmed" to if (r.confirmed) "Yes" else "No", "Dedupe key" to r.key, "Source" to "sms",
                "Transfer pair id" to r.pair, "Full amount" to r.full, "Person" to r.person, "Owed to me" to r.owed,
                "Holding" to r.holding, "Link id" to r.link, "Direction" to r.dir, "Owner" to r.owner,
                "Balance after" to r.bal, "Available limit" to r.limit,
            )
            // A category edited in the sheet stays as typed; the app takes it on and sends it back tidied next time.
            if (!edited) { want["Category"] = r.minor; want["Major"] = r.major }
            else if (!r.confirmed) want["Confirmed"] = "Yes"
            var diff = false
            want.forEach { (h, v) ->
                val c = col.getValue(h)
                if (text(line[c]) != text(v)) { line[c] = v?.takeUnless { it == "" }; diff = true }
            }
            if (i == null) appends += line
            else if (diff) updates[i] = line
        }
        val deletes = remove.mapNotNull { at[it] }.distinct().sortedDescending()
        return Result(head, headChanged, updates, appends, deletes, changed)
    }

    /**
     * The category list from the Categories tab (Minor, Major, Paid from). When the tab has no Major
     * column, [seedWanted] tells the caller to write [seed] there. With no tab and no seed, the
     * categories are read from the Spends rows.
     */
    data class Categories(val list: List<CategoryDef>, val seedWanted: Boolean)

    fun categories(
        catTab: List<List<Any?>>?,
        seed: List<CategoryDef>?,
        spendsHead: List<String>,
        spendsData: List<List<Any?>>,
    ): Categories {
        val head = catTab?.firstOrNull()?.map { text(it).trim().lowercase() }.orEmpty()
        if ("major" !in head && !seed.isNullOrEmpty()) return Categories(seed, true)
        if (catTab != null && catTab.size > 1) {
            val mi = maxOf(head.indexOf("minor"), head.indexOf("category"), 0)
            val ma = head.indexOf("major")
            val pf = if (head.indexOf("paid from") >= 0) head.indexOf("paid from") else if (ma >= 0) -1 else 1
            return Categories(
                catTab.drop(1).filter { text(it.getOrNull(mi)).trim().isNotEmpty() }.map {
                    CategoryDef(
                        text(it.getOrNull(mi)).trim(),
                        if (pf >= 0) text(it.getOrNull(pf)).trim() else "",
                        if (ma >= 0) text(it.getOrNull(ma)).trim() else "",
                    )
                },
                false,
            )
        }
        val ci = spendsHead.indexOf("Category")
        val mj = spendsHead.indexOf("Major")
        if (ci < 0) return Categories(emptyList(), false)
        val seen = LinkedHashMap<String, CategoryDef>()
        spendsData.forEach { r ->
            val c = text(r.getOrNull(ci)).trim()
            val m = if (mj >= 0) text(r.getOrNull(mj)).trim() else ""
            if (c.isNotEmpty() && !c.equals("transfer", ignoreCase = true)) seen.putIfAbsent("$m\u0000$c", CategoryDef(c, "", m))
        }
        return Categories(seen.values.toList(), false)
    }
}
