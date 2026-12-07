package app.paisa.parser

import app.paisa.parser.Direction.CREDIT
import app.paisa.parser.Direction.DEBIT
import app.paisa.parser.Instrument.ACCOUNT
import app.paisa.parser.Instrument.CREDIT_CARD
import app.paisa.parser.Instrument.DEPOSIT
import app.paisa.parser.Instrument.FASTAG
import app.paisa.parser.Instrument.PREPAID_CARD
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Turns one bank or card SMS into a transaction, using one template per message format.
 * Formats come from the user's own collected SMS (Prakhar, Nov 2026). Add a template when a new
 * format shows up in the "couldn't read" list.
 */
object SmsParser {

    /** Amount: 1,08,632.00 / 4000. / 942.9 */
    /** "Avl Limit: INR 1,16,838.42", "Available credit limit is Rs 50,000". */
    private val LIMIT = Regex("(?:Avl|Avbl|Available)\\.?\\s*(?:Cr(?:edit)?\\.?\\s*)?(?:Limit|Lmt)\\s*(?:is|:)?\\s*(?:INR|Rs\\.?)\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)

    private const val A = "([0-9][0-9,]*(?:\\.[0-9]+)?)\\.?"

    private class Template(
        val senders: Set<String>,
        pattern: String,
        val build: (g: List<String>, received: LocalDate) -> SmsTxn?,
    ) {
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
    }

    private class IgnoreRule(val senders: Set<String>?, pattern: String, val reason: String) {
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
    }

    private val ICICI = setOf("ICICIT", "ICICIB")
    private val HDFC = setOf("HDFCBK")
    private val EQUITAS = setOf("EQUTAS")
    private val SBM = setOf("SBMIND")
    private val SBI = setOf("SBIINB", "CBSSBI", "SBIPSG", "SBIBNK", "ATMSBI")
    private val AU = setOf("AUBANK")
    private val AMEX = setOf("AMEXIN", "MYAMEX")
    private val BOB = setOf("BOBCRD")
    private val INDUSIND = setOf("INDUSB")
    private val CANARA = setOf("CANBNK")
    private val AXIS = setOf("AXISBK")

    /** Senders whose unmatched SMS should be shown for review rather than silently ignored. */
    val BANK_SENDERS: Set<String> = ICICI + HDFC + EQUITAS + SBM + SBI + AU + AMEX + BOB + INDUSIND + CANARA + AXIS

    /** Mutual fund, NPS and EPF senders: not ledger rows, used later on the Wealth tab. */
    private val INVESTMENT_SENDERS = setOf("IPRUMF", "SBIMFD", "NPSCRA", "PTNNPS", "EPFOHO", "ISECLD")

    /** Insurers: premium receipts confirm a payment already counted from the bank or card SMS. */
    private val INSURER_SENDERS = setOf("HDFCLI")

    private val templates = listOf(
        // ---------- ICICI ----------
        Template(ICICI, "ICICI Bank Acc XX(\\d+) debited Rs\\.? $A on (\\S+) Info ?(.+?)\\. ?Avl Bal Rs\\.? $A") { g, _ ->
            SmsTxn("ICICI", ACCOUNT, g[1].takeLast(4), date(g[3]), DEBIT, paise(g[2]), paise(g[5]),
                counterparty = g[4], channel = channelIn(g[4]))
        },
        Template(ICICI, "ICICI Bank Acct XX(\\d+) debited for Rs\\.? $A on (\\S+?); (.+?) credited\\. UPI:(\\d+)") { g, _ ->
            SmsTxn("ICICI", ACCOUNT, g[1].takeLast(4), date(g[3]), DEBIT, paise(g[2]),
                counterparty = g[4], reference = g[5], channel = "UPI")
        },
        Template(ICICI, "ICICI Bank Acct XX(\\d+) debited with Rs\\.? $A on (\\S+) & Acct XX(\\d+) credited\\. ?IMPS:(\\d+)") { g, _ ->
            SmsTxn("ICICI", ACCOUNT, g[1].takeLast(4), date(g[3]), DEBIT, paise(g[2]),
                counterparty = "A/c XX${g[4]}", reference = g[5], channel = "IMPS")
        },
        Template(ICICI, "ICICI Bank Account XX(\\d+) credited: ?Rs\\.? $A on (\\S+?)\\. Info (\\S+?)\\. Available Balance is Rs\\.? $A") { g, _ ->
            val parts = g[4].split("-")
            SmsTxn("ICICI", ACCOUNT, g[1].takeLast(4), date(g[3]), CREDIT, paise(g[2]), paise(g[5]),
                counterparty = parts.getOrNull(2) ?: g[4], reference = parts.getOrNull(1), channel = parts.firstOrNull())
        },
        Template(ICICI, "(?:INR|Rs\\.?) $A spent (?:using|on) ICICI Bank Card XX(\\d+) on (\\S+) (?:on|at) (.+?)\\. Avl (?:Limit|Lmt): (?:INR|Rs\\.?) $A") { g, _ ->
            SmsTxn("ICICI", CREDIT_CARD, g[2].takeLast(4), date(g[3]), DEBIT, paise(g[1]),
                counterparty = g[4], channel = "CARD")
        },
        Template(ICICI, "Rs\\.? $A debited from ICICI Bank Prepaid Card (?:XX)?(\\d+) on (\\S+?)\\. Info- ?(.+?)\\. The Available Balance is Rs\\.? $A") { g, _ ->
            SmsTxn("ICICI", PREPAID_CARD, g[2].takeLast(4), date(g[3]), DEBIT, paise(g[1]), paise(g[5]),
                counterparty = g[4], channel = "CARD")
        },
        Template(ICICI, "(.+?) refund of Rs\\.? $A credited to (?:your )?ICICI Bank Credit Card XX(\\d+) on (\\S+?)\\.?(?:\\s|$)") { g, _ ->
            SmsTxn("ICICI", CREDIT_CARD, g[3].takeLast(4), date(g[4]), CREDIT, paise(g[2]),
                counterparty = clean(g[1].substringAfterLast(". ")), channel = "REFUND")
        },
        // Card standing instruction (auto-pay subscription) after it has gone through
        Template(ICICI, "successfully processed payment of INR $A to Merchant (.+?),? as per Standing Instruction \\S+ on (\\S+) for ICICI Bank Credit Card (\\d+)") { g, _ ->
            SmsTxn("ICICI", CREDIT_CARD, g[4].takeLast(4), date(g[3]), DEBIT, paise(g[1]),
                counterparty = g[2], channel = "AUTOPAY")
        },
        Template(ICICI, "Payment of Rs\\.? ?$A has been received on your ICICI Bank Credit Card XX(\\d+)(?: through .+?)? on (\\S+?)\\.?(?:\\s|$)") { g, _ ->
            SmsTxn("ICICI", CREDIT_CARD, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },
        Template(ICICI, "ICICI Bank Prepaid Card XX(\\d+) is now active and loaded with Rs\\.? $A\\. The Available Balance is Rs\\.? $A") { g, received ->
            SmsTxn("ICICI", PREPAID_CARD, g[1].takeLast(4), received, CREDIT, paise(g[2]), paise(g[3]),
                counterparty = "Card load", channel = "LOAD")
        },
        Template(ICICI, "Rs\\.? ?$A paid at (.+?) for (\\S+) on (\\d{2}-\\d{2}-\\d{4}) [0-9:]+ with ICICI Bank FASTag\\. Bal Rs\\.? ?$A") { g, _ ->
            SmsTxn("ICICI", FASTAG, null, date(g[4]), DEBIT, paise(g[1]), paise(g[5]),
                counterparty = g[2], channel = "FASTAG")
        },

        // ---------- HDFC ----------
        Template(HDFC, "Spent Rs\\.? ?$A On HDFC Bank Card (\\d+) At (.+?) On (\\d{4}-\\d{2}-\\d{2})") { g, _ ->
            SmsTxn("HDFC", CREDIT_CARD, g[2].takeLast(4), date(g[4]), DEBIT, paise(g[1]),
                counterparty = g[3], channel = "CARD")
        },
        Template(HDFC, "PAYMENT OF Rs\\.? ?$A RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH (\\d+) ON (\\S+?)\\.") { g, _ ->
            SmsTxn("HDFC", CREDIT_CARD, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },
        Template(HDFC, "Online Payment of Rs\\.? ?$A vide Ref# ?(\\S+) was credited to your card ending (\\d+) On ([^_ ]+)") { g, _ ->
            // Same payment as the "PAYMENT OF Rs... RECEIVED" SMS; the shared card key dedupes them.
            SmsTxn("HDFC", CREDIT_CARD, g[3].takeLast(4), date(g[4]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },
        Template(HDFC, "INR $A deposited in HDFC Bank A/c XX(\\d+) on (\\S+) for (.+?)\\. ?Avl bal INR $A") { g, _ ->
            val parts = g[4].split("-")
            SmsTxn("HDFC", ACCOUNT, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]), paise(g[5]),
                counterparty = parts.getOrNull(2)?.trim() ?: g[4], reference = parts.lastOrNull()?.trim(),
                channel = channelIn(g[4]))
        },
        Template(HDFC, "INR $A debited from HDFC Bank XX(\\d+) on (\\S+?)\\. Info: ?(.+?)\\. Avl bal: ?INR $A") { g, _ ->
            SmsTxn("HDFC", ACCOUNT, g[2].takeLast(4), date(g[3]), DEBIT, paise(g[1]), paise(g[5]),
                counterparty = g[4].substringAfter("- ").substringBeforeLast("-").trim().ifEmpty { g[4] },
                reference = g[4].substringAfterLast("-").trim(), channel = channelIn(g[4]))
        },
        Template(HDFC, "Received! INR $A in HDFC Bank A/c xx(\\d+) On (\\S+) For (\\S+) -(.+?)- (\\d+) Avl bal INR $A") { g, _ ->
            SmsTxn("HDFC", ACCOUNT, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]), paise(g[7]),
                counterparty = g[5].trim(), reference = g[6], channel = g[4].uppercase())
        },

        // ---------- Equitas ----------
        Template(EQUITAS, "INR $A credited via (\\S+) to Equitas A/c (\\d+) -Ref:(\\S+) on (\\S+) from (.+?)\\.(?: Avl Bal is INR $A)?") { g, _ ->
            SmsTxn("EQUITAS", ACCOUNT, g[3].takeLast(4), date(g[5]), CREDIT, paise(g[1]), g[7].ifEmpty { null }?.let(::paise),
                counterparty = g[6], reference = g[4], channel = g[2].uppercase())
        },
        Template(EQUITAS, "INR $A debited from Equitas-(\\d+) via (\\S+) -Ref:(\\S+) to (.+?) on (\\S+?)\\. ?Bal INR $A") { g, _ ->
            SmsTxn("EQUITAS", ACCOUNT, g[2].takeLast(4), date(g[6]), DEBIT, paise(g[1]), paise(g[7]),
                counterparty = g[5], reference = g[4], channel = g[3].uppercase())
        },
        Template(EQUITAS, "The interest amount INR $A for Term Deposit X*(\\d+)/\\d+ is paid on (\\S+?)\\.") { g, _ ->
            SmsTxn("EQUITAS", DEPOSIT, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "FD interest", channel = "INTEREST")
        },

        // ---------- SBM ----------
        Template(SBM, "Your account X*(\\d+) is credited with INR $A on (\\S+?)\\. Info: ?(.+?)\\. ?The Curr bal is\\s+$A") { g, _ ->
            val info = g[4]
            val interest = info.contains("Int.Pd", ignoreCase = true)
            val (channel, ref, who) = sbmInfo(info)
            SmsTxn("SBM", ACCOUNT, g[1].takeLast(4), date(g[3]), CREDIT, paise(g[2]), paise(g[5]),
                counterparty = if (interest) "Interest" else who,
                reference = if (interest) null else ref,
                channel = if (interest) "INTEREST" else channel)
        },
        Template(SBM, "Your account X*(\\d+) is debited with INR $A on (\\d{4}-\\d{2}-\\d{2}) [0-9:]+ infor ?:(.+?)\\. The curr bal is INR $A") { g, _ ->
            val (channel, ref, who) = sbmInfo(g[4])
            SmsTxn("SBM", ACCOUNT, g[1].takeLast(4), date(g[3]), DEBIT, paise(g[2]), paise(g[5]),
                counterparty = who, reference = ref, channel = channel)
        },

        // ---------- SBI ----------
        Template(SBI, "INR $A credited to your A/c No XX(\\d+) on (\\S+) through (\\S+) with UTR (\\S+) by ([^,:]+)") { g, _ ->
            SmsTxn("SBI", ACCOUNT, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = g[6].trim(), reference = g[5], channel = g[4].uppercase())
        },
        Template(SBI, "Your a/c no\\. X*(\\d+) is debited for Rs\\.? ?$A on (\\S+) and a/c X*(\\d+) credited \\(IMPS Ref no (\\d+)\\)") { g, _ ->
            SmsTxn("SBI", ACCOUNT, g[1].takeLast(4), date(g[3]), DEBIT, paise(g[2]),
                counterparty = "A/c XX${g[4]}", reference = g[5], channel = "IMPS")
        },
        Template(SBI, "Your A/C X*(\\d+) has a (debit|credit) by NACH(?:- ?(.+?))? of Rs\\.? $A on (\\S+?)\\. Avl Bal Rs\\.? $A") { g, _ ->
            SmsTxn("SBI", ACCOUNT, g[1].takeLast(4), date(g[5]), if (g[2].equals("debit", true)) DEBIT else CREDIT,
                paise(g[4]), paise(g[6]), counterparty = g[3].ifEmpty { null }, channel = "NACH")
        },
        // UPI and account transfers: "your A/c X2708-credited by Rs.20000 on 04Dec26 transfer from NAME Ref No 801..."
        Template(SBI, "A/c X*(\\d+)-? ?(credited|debited) by Rs\\.? ?$A on (\\S+) (?:transfer )?(?:from|to) (.+?) Ref No (\\d+)") { g, _ ->
            SmsTxn("SBI", ACCOUNT, g[1].takeLast(4), date(g[4]), if (g[2].equals("debited", true)) DEBIT else CREDIT,
                paise(g[3]), counterparty = g[5].trim(), reference = g[6], channel = "TRANSFER")
        },
        // Mutual fund purchase confirmation: no account or date in the text, so it waits for the bank debit SMS.
        Template(SBI, "Transaction of Rs\\.? ?$A for (.+?) with reference no\\. (\\S+) is Successful") { g, received ->
            SmsTxn("SBI", ACCOUNT, null, received, DEBIT, paise(g[1]), counterparty = g[2].trim(), reference = g[3],
                channel = "MF", confirmationOnly = true)
        },
        Template(SBI, "Your A/C X*(\\d+) Credited INR $A on (\\S+) -(.+?)\\. Avl Bal INR $A") { g, _ ->
            SmsTxn("SBI", ACCOUNT, g[1].takeLast(4), date(g[3]), CREDIT, paise(g[2]), paise(g[5]),
                counterparty = g[4].substringAfter(" from ").trim(), channel = "TRANSFER")
        },

        // ---------- AU Small Finance Bank card ----------
        Template(AU, "INR $A spent at (.+?) on AU Bank Credit Card x(\\d+) (\\d{2}-\\d{2}-\\d{4})") { g, _ ->
            SmsTxn("AU", CREDIT_CARD, g[3].takeLast(4), date(g[4]), DEBIT, paise(g[1]),
                counterparty = g[2], channel = "CARD")
        },
        Template(AU, "Payment of INR $A was credited to your Card xx(\\d+) on (\\S+?)\\.") { g, _ ->
            SmsTxn("AU", CREDIT_CARD, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },

        // ---------- Amex ----------
        Template(AMEX, "You'?ve spent INR $A on your AMEX card \\*+ ?(\\d+) at (.+?) on (\\d{1,2} [A-Za-z]+ \\d{4})") { g, _ ->
            SmsTxn("AMEX", CREDIT_CARD, g[2].takeLast(4), date(g[4]), DEBIT, paise(g[1]),
                counterparty = g[3], channel = "CARD")
        },
        Template(AMEX, "A transaction of INR $A was made on your Card ending (\\d+) at (.+?) on (\\d{2}-\\d{2}-\\d{4})") { g, _ ->
            SmsTxn("AMEX", CREDIT_CARD, g[2].takeLast(4), date(g[4]), DEBIT, paise(g[1]),
                counterparty = g[3], channel = "CARD")
        },

        Template(AMEX, "a payment of INR $A was received on your Amex Card (?:ending )?\\*?(\\d+) on (\\d{2}/\\d{2}/\\d{4})") { g, _ ->
            SmsTxn("AMEX", CREDIT_CARD, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },

        // ---------- Bank of Baroda card ----------
        Template(BOB, "INR $A is spent on your BOBCARD ending (\\d+) at (.+?) on (\\d{2}-\\d{2}-\\d{4})") { g, _ ->
            val upi = g[3].startsWith("Upi-", ignoreCase = true)
            SmsTxn("BOB", CREDIT_CARD, g[2].takeLast(4), date(g[4]), DEBIT, paise(g[1]),
                counterparty = if (upi) g[3].substring(4).trim() else g[3], channel = if (upi) "UPI" else "CARD")
        },
        Template(BOB, "Payment of Rs\\.? ?$A received for your BOBCARD ending (\\d+) on (\\d{4}-\\d{2}-\\d{2})") { g, _ ->
            SmsTxn("BOB", CREDIT_CARD, g[2].takeLast(4), date(g[3]), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },

        // ---------- IndusInd card (payment SMS has no card digits) ----------
        Template(INDUSIND, "INR $A spent on IndusInd Card XX(\\d+) on (\\d{2}-\\d{2}-\\d{4})[^.]*? at (.+?)\\. Avl Lmt") { g, _ ->
            SmsTxn("INDUSIND", CREDIT_CARD, g[2].takeLast(4), date(g[3]), DEBIT, paise(g[1]),
                counterparty = g[4], channel = "CARD")
        },
        Template(INDUSIND, "Payment of INR $A towards your IndusInd Bank Credit Card on (\\S+)") { g, _ ->
            SmsTxn("INDUSIND", CREDIT_CARD, null, date(g[2].trimEnd('.')), CREDIT, paise(g[1]),
                counterparty = "Card bill payment", channel = "PAYMENT", isCardBillPayment = true)
        },

        // ---------- Canara ----------
        Template(CANARA, "An amount of INR $A has been DEBITED (?:from|to) your account X*(\\d+) on (\\S+?)(?: towards (.+?))?\\. Total Avail\\.bal INR $A") { g, _ ->
            SmsTxn("CANARA", ACCOUNT, g[2].takeLast(4), date(g[3]), DEBIT, paise(g[1]), paise(g[5]),
                counterparty = g[4].ifEmpty { null }, channel = if (g[4].contains("cheque", true)) "CHEQUE" else null)
        },

        // ---------- Axis card cashback ----------
        Template(AXIS, "Cashback of INR $A has been credited to your .*?Credit Card XX(\\d+)") { g, received ->
            SmsTxn("AXIS", CREDIT_CARD, g[2].takeLast(4), received, CREDIT, paise(g[1]),
                counterparty = "Cashback", channel = "CASHBACK")
        },
    )

    private val ignoreRules = listOf(
        IgnoreRule(null, "\\bdeclined\\b|Decline alert", "declined transaction"),
        IgnoreRule(null, "statement (?:is sent|has been generated|for .* has been generated)|Your statement for", "card statement"),
        IgnoreRule(ICICI, "has been credited to the beneficiary account", "NEFT confirmation (already counted as a debit)"),
        IgnoreRule(SBI, "bill (?:for|of) .*(?:is due|is generated)|Bill of .* is generated", "mutual fund bill reminder"),
        IgnoreRule(INDUSIND, "EMI option", "EMI offer"),
        IgnoreRule(null, "to be debited from .* as per Standing Instruction|is due by .*Standing Instruction", "upcoming auto-pay notice (the real debit SMS follows)"),
        IgnoreRule(null, "(?:Pay )?Total Amount Due of .* (?:by|before) |Minimum Amount Due of .* by ", "card bill due reminder"),
        IgnoreRule(null, "requested for|requesting a payment|To make a payment|complete your .* transaction|Pay now|click on the link", "payment request link"),
    )

    /** Parses one SMS. [received] is the SMS arrival date, used when the text has no date. */
    fun parse(sender: String, body: String, received: LocalDate): ParseResult {
        val header = SenderFilter.dltHeader(sender)?.let(::canonical) ?: return ParseResult.Ignored("not a commercial sender")
        val text = normalise(body)
        for (t in templates) {
            if (header !in t.senders) continue
            val m = t.regex.find(text) ?: continue
            val txn = runCatching { t.build(m.groupValues, received) }.getOrNull() ?: continue
            if (txn.amountPaise <= 0) continue
            val limit = if (txn.instrument == Instrument.CREDIT_CARD) LIMIT.find(text)?.let { runCatching { paise(it.groupValues[1]) }.getOrNull() } else null
            return ParseResult.Txn(txn.copy(counterparty = txn.counterparty?.let(::clean), availableLimitPaise = limit))
        }
        for (r in ignoreRules) {
            if (r.senders != null && header !in r.senders) continue
            if (r.regex.containsMatchIn(text)) return ParseResult.Ignored(r.reason)
        }
        if (header in INVESTMENT_SENDERS) return ParseResult.Ignored("investment update")
        if (header in INSURER_SENDERS) return ParseResult.Ignored("insurance premium receipt (the bank or card debit is counted)")
        if (header in BANK_SENDERS) return ParseResult.Unrecognised
        // An unknown sender that still talks about an account or card number is shown for review, so a new
        // bank header never makes a transaction disappear silently.
        if (MoneySmsDetector.isTransaction(sender, body) && ACCOUNT_MENTION.containsMatchIn(text)) return ParseResult.Unrecognised
        return ParseResult.Ignored("merchant or service message")
    }

    private val ACCOUNT_MENTION = Regex("\\b(?:a/c|acct|account|card)(?: no\\.?)? ?(?:ending ?)?[xX*]+ ?\\d{3,}", RegexOption.IGNORE_CASE)

    /**
     * Banks send from many DLT headers (SBI alone uses SBIINB, SBIUPI, CBSSBI, ATMSBI and more), so any header
     * naming a known bank is mapped to that bank's main header before templates are matched.
     */
    private fun canonical(header: String): String = when {
        header in INVESTMENT_SENDERS || header in INSURER_SENDERS -> header
        header in BANK_SENDERS -> header
        "SBI" in header -> "SBIINB"
        "ICICI" in header -> "ICICIB"
        "HDFC" in header -> "HDFCBK"
        "AXIS" in header -> "AXISBK"
        else -> header
    }

    // ---------- helpers ----------

    /** SBM info is "UPI/P2P/<ref>/<name>/..." or "NEFT/<ref>/<name>". Returns channel, reference, name. */
    private fun sbmInfo(info: String): Triple<String?, String?, String?> {
        val parts = info.split("/").map { it.trim() }
        val shift = if (parts.getOrNull(1)?.uppercase() in setOf("P2P", "P2M")) 1 else 0
        return Triple(
            parts.firstOrNull()?.uppercase(),
            parts.getOrNull(1 + shift)?.ifEmpty { null },
            parts.getOrNull(2 + shift)?.ifEmpty { null },
        )
    }

    private fun normalise(body: String): String =
        body.replace("&#39;", "'").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace('’', '\'').replace(Regex("\\s+"), " ").trim()

    private fun clean(s: String): String = s.trim().trim('.', ',', '-', ' ').replace(Regex("\\s+"), " ")

    internal fun paise(amount: String): Long =
        BigDecimal(amount.replace(",", "").trimEnd('.')).movePointRight(2).toLong()

    private fun channelIn(info: String): String? =
        listOf("UPI", "NEFT", "IMPS", "RTGS", "ACH", "NACH").firstOrNull { info.contains(it, ignoreCase = true) }

    private val datePatterns: List<DateTimeFormatter> = listOf(
        "dd-MMM-yy", "d-MMM-yy", "ddMMMyy", "dd-MMM-yyyy", "dd/MMM/yyyy",
        "dd/MM/yyyy", "d/M/yyyy", "dd/MM/yy",
        "dd-MM-yyyy", "d-M-yyyy", "dd-MM-yy",
        "yyyy-MM-dd", "d MMMM yyyy", "d MMM yyyy",
    ).map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH)
    }

    internal fun date(text: String): LocalDate {
        val s = text.trim().trimEnd('.', ',', ';')
        for (f in datePatterns) {
            runCatching { return LocalDate.parse(s, f) }
        }
        throw IllegalArgumentException("Unknown date format: $text")
    }
}
