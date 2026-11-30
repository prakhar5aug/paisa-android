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

    /** "ICICI account ··111", "HDFC card ··4321": the Account column in the Sheet and the app. */
    fun account(t: app.paisa.parser.SmsTxn): String {
        val kind = when (t.instrument) {
            app.paisa.parser.Instrument.ACCOUNT -> "account"
            app.paisa.parser.Instrument.CREDIT_CARD -> "card"
            app.paisa.parser.Instrument.PREPAID_CARD -> "prepaid card"
            app.paisa.parser.Instrument.FASTAG -> "FASTag"
            app.paisa.parser.Instrument.DEPOSIT -> "FD"
        }
        return "${display(t.bank)} $kind" + (t.last4?.let { " ··$it" } ?: "")
    }
}
