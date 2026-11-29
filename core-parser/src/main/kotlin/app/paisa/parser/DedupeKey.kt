package app.paisa.parser

import java.security.MessageDigest
import java.time.LocalDate

/**
 * Dedupe keys shared by the app, the Apps Script dashboard and statement import.
 *
 * Card rows: plain string `card:<last4>:<YYYY-MM-DD>:<paise>`, because card statements carry no SMS
 * reference. The date is the transaction date in IST. A second identical purchase on the same card,
 * day and amount gets `:2`, a third `:3`, in time order.
 *
 * Bank rows: SHA-256 of account + amount + reference, or of sender + body + time when the SMS has no
 * reference.
 */
object DedupeKey {

    fun card(last4: String, date: LocalDate, amountPaise: Long, occurrence: Int = 1): String {
        require(last4.length == 4 && last4.all(Char::isDigit)) { "last4 must be 4 digits" }
        require(amountPaise > 0) { "amount must be positive" }
        require(occurrence >= 1) { "occurrence starts at 1" }
        val base = "card:$last4:$date:$amountPaise"
        return if (occurrence == 1) base else "$base:$occurrence"
    }

    fun bank(accountId: String, amountPaise: Long, reference: String): String =
        sha256("bank|$accountId|$amountPaise|${reference.trim().uppercase()}")

    fun bankWithoutReference(sender: String, body: String, receivedAtEpochMillis: Long): String =
        sha256("raw|${sender.uppercase()}|${body.trim()}|$receivedAtEpochMillis")

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
