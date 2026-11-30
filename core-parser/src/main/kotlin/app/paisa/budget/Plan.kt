package app.paisa.budget

/**
 * A spending category, as listed in the Google Sheet's Categories tab. [paidFrom] is the bank that pays
 * for it, e.g. "SBM": debits from a bank that pays only one category default to it.
 */
data class CategoryDef(val name: String, val paidFrom: String = "")

/** What the user set on one ledger row by hand. */
enum class RowOverride { TRANSFER, SPEND, IGNORE }

data class RowNote(val category: String? = null, val override: RowOverride? = null)
