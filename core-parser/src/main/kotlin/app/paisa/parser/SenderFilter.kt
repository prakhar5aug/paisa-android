package app.paisa.parser

/**
 * Decides on the phone whether an SMS may be kept. Anything that fails here is dropped in memory and
 * never written to disk or synced, which is what Google Play's SMS policy expects.
 */
class SenderFilter(accounts: List<Account>) {

    private val allowed: Set<String> = accounts.flatMap { it.senderIds }.map { it.uppercase() }.toSet()

    /** Returns the account-holder-visible verdict for one message. */
    fun check(sender: String, body: String): Verdict {
        val header = dltHeader(sender) ?: return Verdict.DROP_UNKNOWN_SENDER
        if (header !in allowed) return Verdict.DROP_UNKNOWN_SENDER
        if (isOtp(body)) return Verdict.DROP_OTP
        if (isPromo(sender)) return Verdict.DROP_PROMO
        return Verdict.KEEP
    }

    enum class Verdict { KEEP, DROP_UNKNOWN_SENDER, DROP_OTP, DROP_PROMO }

    companion object {
        // Indian commercial SMS arrive as XX-HEADER or XX-HEADER-S/T/P/G (DLT suffix). Some phones and
        // roaming carriers drop the XX- prefix, so a bare 6-character header with a letter is accepted too.
        private val DLT = Regex("^(?:[A-Z]{2}-)?((?=[A-Z0-9]*[A-Z])[A-Z0-9]{6})(?:-([STPG]))?$")

        /** Extracts the 6-character header from a DLT sender, or null for phone numbers and others. */
        fun dltHeader(sender: String): String? =
            DLT.matchEntire(sender.trim().uppercase())?.groupValues?.get(1)

        private fun isPromo(sender: String): Boolean =
            DLT.matchEntire(sender.trim().uppercase())?.groupValues?.get(2) == "P"

        private val OTP_WORDS = Regex(
            "\\b(OTP|one[ -]time password|verification code|do not share)\\b",
            RegexOption.IGNORE_CASE,
        )

        fun isOtp(body: String): Boolean = OTP_WORDS.containsMatchIn(body)
    }
}
