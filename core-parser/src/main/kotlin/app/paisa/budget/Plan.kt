package app.paisa.budget

/**
 * One row of the Google Sheet's Categories tab: a minor category [name] under its [major]. [paidFrom] is
 * the bank that pays for it, e.g. "SBM": debits from a bank that pays only one category default to it.
 * Rows from before majors existed have an empty [major].
 */
data class CategoryDef(val name: String, val paidFrom: String = "", val major: String = "") {
    /** "Food › Dining out", or just the name when there is no major. */
    val path: String get() = CategoryTree.path(major, name)
}

/** What the user set on one ledger row by hand. */
enum class RowOverride { TRANSFER, SPEND, IGNORE,
    /** Money received for someone else, to be passed on. */
    PASS_THROUGH }

data class RowNote(val category: String? = null, val override: RowOverride? = null)
