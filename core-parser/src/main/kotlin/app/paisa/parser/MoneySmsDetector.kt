package app.paisa.parser

/**
 * Collector mode, used before per-bank templates exist: keeps any SMS that looks like a bank or card
 * transaction, whichever bank sent it. Everything else (personal messages, OTPs, promotions) is
 * rejected and must never be stored.
 */
object MoneySmsDetector {

    // Rs 1,234.50 / Rs.500 / INR 2000 / ₹99
    private val AMOUNT = Regex("(?:\\bRs\\.?|\\bINR|₹)\\s?[0-9][0-9,]*(?:\\.[0-9]{1,2})?", RegexOption.IGNORE_CASE)

    private val TXN_WORDS = Regex(
        "\\b(debited|credited|spent|withdrawn|withdrawal|received|paid|sent|transferred|" +
            "txn|transaction|purchase|refund|reversed|deposited|auto-?debit|emi|bill payment|" +
            "payment of|avl bal|available balance)\\b",
        RegexOption.IGNORE_CASE,
    )

    enum class Verdict { KEEP, NOT_COMMERCIAL_SENDER, PROMO, OTP, NOT_A_TRANSACTION }

    fun check(sender: String, body: String): Verdict {
        if (SenderFilter.dltHeader(sender) == null) return Verdict.NOT_COMMERCIAL_SENDER
        if (sender.trim().uppercase().endsWith("-P")) return Verdict.PROMO
        if (SenderFilter.isOtp(body)) return Verdict.OTP
        if (!AMOUNT.containsMatchIn(body) || !TXN_WORDS.containsMatchIn(body)) return Verdict.NOT_A_TRANSACTION
        return Verdict.KEEP
    }

    fun isTransaction(sender: String, body: String): Boolean = check(sender, body) == Verdict.KEEP
}
