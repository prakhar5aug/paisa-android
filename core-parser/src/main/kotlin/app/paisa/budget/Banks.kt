package app.paisa.budget

/** How a bank's short code from the parser is written for people. */
object Banks {
    private val names = mapOf(
        "ICICI" to "ICICI", "HDFC" to "HDFC", "SBI" to "SBI", "SBM" to "SBM", "AU" to "AU", "BOB" to "BOB",
        "AMEX" to "Amex", "AXIS" to "Axis", "EQUITAS" to "Equitas", "INDUSIND" to "IndusInd", "CANARA" to "Canara",
        "IDFC" to "IDFC FIRST",
    )

    fun display(bank: String): String =
        names[bank.uppercase()] ?: bank.lowercase().replaceFirstChar { it.uppercase() }.let { if (it.length <= 4) it.uppercase() else it }
}
