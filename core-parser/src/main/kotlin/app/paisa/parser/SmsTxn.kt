package app.paisa.parser

import java.time.LocalDate

/** What kind of money instrument an SMS is about. */
enum class Instrument { ACCOUNT, CREDIT_CARD, PREPAID_CARD, FASTAG, DEPOSIT }

/** One money movement read from a bank or card SMS. */
data class SmsTxn(
    /** Short bank name, e.g. "ICICI", "HDFC", "SBI". */
    val bank: String,
    val instrument: Instrument,
    /** Last digits shown in the SMS (up to 4), or null when the SMS doesn't say. */
    val last4: String?,
    val date: LocalDate,
    val direction: Direction,
    val amountPaise: Long,
    val balancePaise: Long? = null,
    /** Merchant, payee, payer or the other own account, as written in the SMS. */
    val counterparty: String? = null,
    /** UPI RRN, IMPS/NEFT/UTR reference or similar. */
    val reference: String? = null,
    /** UPI, NEFT, IMPS, RTGS, NACH, ACH, CARD, CHEQUE, INTEREST... */
    val channel: String? = null,
    /** True for a payment received towards a credit card bill: a Transfer, never income. */
    val isCardBillPayment: Boolean = false,
    /** Credit card only: the available limit the SMS reports, if any. Not part of the dedupe key. */
    val availableLimitPaise: Long? = null,
    /**
     * A confirmation that names no account (e.g. a mutual fund purchase "is Successful"). It stands in for the
     * bank debit until that SMS arrives, is dropped when it does, and asks the user to confirm meanwhile.
     */
    val confirmationOnly: Boolean = false,
) {
    /** Stable id of the account this belongs to, e.g. "ICICI-CREDIT_CARD-6002". */
    val accountKey: String get() = "$bank-$instrument-${last4 ?: "NA"}"

    /** Shared dedupe key (see [DedupeKey]). */
    fun dedupeKey(): String = when {
        instrument == Instrument.CREDIT_CARD && last4 != null && last4.length == 4 ->
            DedupeKey.card(last4, date, amountPaise)
        reference != null -> DedupeKey.bank(accountKey, amountPaise, reference)
        else -> DedupeKey.bank(accountKey, amountPaise, "$date|$direction|${balancePaise ?: ""}|${counterparty ?: ""}")
    }
}

sealed interface ParseResult {
    data class Txn(val txn: SmsTxn) : ParseResult
    /** A bank or merchant SMS that is deliberately not a transaction (statement, reminder, decline...). */
    data class Ignored(val reason: String) : ParseResult
    /** A bank SMS no template understands yet: kept for review. */
    data object Unrecognised : ParseResult
}
