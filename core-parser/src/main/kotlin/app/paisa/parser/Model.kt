package app.paisa.parser

import java.time.LocalDate

/** Money moving in or out of an account, as seen by the account holder. */
enum class Direction { DEBIT, CREDIT }

/** Where a ledger row came from. Matches the `source` column in the Sheet. */
enum class Source(val sheetValue: String) {
    SMS("sms"),
    EMAIL("email"),
    STATEMENT("statement"),
    MANUAL("manual"),
}

/** Kind of account, used to pick the dedupe key format. */
enum class AccountKind { BANK, CARD, LOAN, INVESTMENT }

/**
 * One account the user owns. [last4] is the last four digits shown in SMS and statements.
 * [senderIds] are the 6-letter DLT sender headers that belong to this account's bank or card issuer,
 * taken from the user's own SMS (never hard-coded guesses).
 */
data class Account(
    val id: String,
    val name: String,
    val kind: AccountKind,
    val last4: String?,
    val senderIds: Set<String>,
)

/**
 * A parsed money movement before it is saved. Column names follow the shared Sheet schema
 * agreed with the dashboard plan (row_id and status are added when the row is stored).
 */
data class ParsedTxn(
    val date: LocalDate,
    val accountId: String,
    val direction: Direction,
    /** Amount in paise, so no floating point rounding ever touches money. */
    val amountPaise: Long,
    val balanceAfterPaise: Long?,
    val counterparty: String?,
    val reference: String?,
    val source: Source,
)
