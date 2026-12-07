package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import java.security.MessageDigest
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** One ledger row to classify. [key] is its dedupe key, which also keys the user's notes. */
data class Entry(val key: String, val txn: SmsTxn)

enum class RowKind {
    /** Money leaving to a merchant, biller, EMI or investment. Counts in the budget. */
    SPEND,
    /** A move between the user's own accounts, or a credit card bill payment. Never counts. */
    TRANSFER,
    /** Money coming in (salary, interest, cashback). Shown, never counted: no income tracking. */
    MONEY_IN,
    /** Marked by the user as not to count. */
    IGNORED,
    /** Someone paying back their share of a split spend. Neither spending nor money in. */
    SETTLEMENT,
    /** Money received for someone else and passed on: neither side is spending or money in. */
    PASS_THROUGH,
}

data class Classified(
    val entry: Entry,
    val kind: RowKind,
    /** Category path ("Food › Dining out"), or null when not yet categorised. Only set for SPEND rows. */
    val category: String?,
    /** Shared by the two sides of a matched transfer; same as the Sheet's transfer_pair_id. */
    val pairId: String?,
    /** The other side of the pair. */
    val pairKey: String?,
    /** Short reason shown in the app, e.g. "Moved to SBI ··7777" or "Card bill payment". */
    val reason: String?,
    /** True when the category was chosen by the user (row or rule), false when guessed. */
    val categoryByUser: Boolean,
    /** The user's own share when the spend is split with others, else null. */
    val sharePaise: Long? = null,
    /** A payment to a person whose category is only a suggestion until the user confirms it. */
    val toConfirm: Boolean = false,
    /** Paid in full for other people: the user's own share is ₹0 (plus anything closed short). */
    val forOthers: Boolean = false,
    /** Shared by a pass-through credit and its onward debits. */
    val linkId: String? = null,
) {
    val txn: SmsTxn get() = entry.txn

    /** Amount this row adds to its category: the user's share of a split; refunds and other credits subtract. */
    val budgetPaise: Long get() = if (txn.direction == Direction.DEBIT) sharePaise ?: txn.amountPaise else -txn.amountPaise
}

/**
 * Classifies ledger rows: pairs own-account transfers, marks card bill payments, and picks categories.
 * Pure function of the rows, the user's notes and rules, and the categories, so it re-runs on every
 * ledger build and the result never drifts from the SMS.
 */
object Classifier {

    /** Default cut-off for small UPI payments to people (tea, auto, a badminton share): ₹300. */
    const val DEFAULT_SMALL_UPI_PAISE = 300_00L

    /** A matched transfer may land up to this many days after it left (NEFT at night, holidays). */
    private const val MAX_DAYS_AFTER = 3L
    /** Banks sometimes date the credit SMS a day before the debit SMS. */
    private const val MAX_DAYS_BEFORE = 1L
    /** Pairs with no shared reference or account digits must be at least this big (₹1,000). */
    private const val WEAK_PAIR_MIN_PAISE = 1_000_00L

    private val TRANSFER_CHANNELS = setOf("IMPS", "NEFT", "RTGS", "UPI", "TRANSFER", "PAYMENT", null)
    private val NOT_TRANSFER_CHANNELS = setOf("INTEREST", "CASHBACK", "REFUND", "CARD", "FASTAG", "ATM")

    fun classify(
        entries: List<Entry>,
        notes: Map<String, RowNote>,
        rules: Map<String, String>,
        categories: List<CategoryDef>,
        splits: Map<String, List<Share>> = emptyMap(),
        settlements: Map<String, Settlement> = emptyMap(),
        /** UPI payments to people up to this amount are suggested as Everyday UPI. */
        smallUpiPaise: Long = DEFAULT_SMALL_UPI_PAISE,
        passLinks: List<PassLink> = emptyList(),
        writeoffs: Map<Settlement, Long> = emptyMap(),
    ): List<Classified> {
        val passKeys = passLinks.flatMap { listOf(it.creditKey, it.debitKey) }.toSet() +
            notes.filterValues { it.override == RowOverride.PASS_THROUGH }.keys
        val byKey = entries.associateBy { it.key }
        val pairs = matchTransfers(entries, notes, settlements.keys + passKeys)
        val tree = CategoryTree.of(categories)
        val defaults = Categories.accountDefaults(tree.defs)
        val first = entries.map { e ->
            val t = e.txn
            val note = notes[e.key]
            val pair = pairs[e.key]
            val settled = settlements[e.key]
            val (kind, reason) = when {
                note?.override == RowOverride.IGNORE -> RowKind.IGNORED to "Left out by you"
                e.key in passKeys -> RowKind.PASS_THROUGH to passReason(e, passLinks, byKey)
                settled != null && t.direction == Direction.CREDIT -> RowKind.SETTLEMENT to "Paid back by ${settled.person}"
                note?.override == RowOverride.TRANSFER -> RowKind.TRANSFER to (pair?.second ?: "Marked as transfer by you")
                note?.override == RowOverride.SPEND -> RowKind.SPEND to null
                pair != null -> RowKind.TRANSFER to pair.second
                t.isCardBillPayment -> RowKind.TRANSFER to "Card bill payment"
                t.direction == Direction.DEBIT && t.instrument != Instrument.CREDIT_CARD &&
                    Categories.isCardBillPayee(t.counterparty) -> RowKind.TRANSFER to "Card bill payment"
                t.direction == Direction.DEBIT -> RowKind.SPEND to null
                // Refunds count against the category of what was bought.
                Splits.isRefund(t) -> RowKind.SPEND to "Refund"
                else -> RowKind.MONEY_IN to null
            }
            var byUser = false
            var toConfirm = false
            val category = if (kind == RowKind.MONEY_IN) {
                val payee = Categories.payeeKey(t.counterparty)
                when {
                    note?.category != null && Income.isIncome(note.category) -> { byUser = true; note.category }
                    payee != null && rules[Income.ruleKey(payee)] != null -> { byUser = true; rules.getValue(Income.ruleKey(payee)) }
                    else -> Income.guess(t)
                }
            } else if (kind != RowKind.SPEND) null else {
                val payee = Categories.payeeKey(t.counterparty)
                val guess = Categories.keywordCategory(t, tree)
                when {
                    note?.category != null -> { byUser = true; tree.normalise(note.category, guess) }
                    payee != null && rules[payee] != null -> { byUser = true; tree.normalise(rules.getValue(payee), guess) }
                    guess != null -> guess
                    Categories.isPersonPayment(t) -> {
                        toConfirm = true
                        Categories.accountDefault(t, defaults)
                            ?: if (t.amountPaise <= smallUpiPaise) tree.resolve(CategoryTree.EVERYDAY_UPI, CategoryTree.OTHER) else null
                    }
                    else -> Categories.accountDefault(t, defaults)
                }
            }
            // A confirmation standing in for a bank debit SMS that hasn't arrived: the user confirms it happened.
            val waiting = kind == RowKind.SPEND && t.confirmationOnly && !byUser
            if (waiting) toConfirm = true
            val shares = if (kind == RowKind.SPEND && t.direction == Direction.DEBIT) splits[e.key]?.takeIf { it.isNotEmpty() } else null
            val mine = shares?.let { Splits.myShare(t.amountPaise, it) }
            val forOthers = mine != null && mine <= 0
            val closedShort = shares?.sumOf { writeoffs[Settlement(e.key, it.person)] ?: 0 } ?: 0
            val share = mine?.let { it.coerceAtLeast(0) + closedShort }
            // Paid for others: whatever does not come back is the user's own gift.
            val cat = if (forOthers && !byUser) tree.resolve("People & Giving", "Gifts & occasions") else category
            val linkId = if (kind == RowKind.PASS_THROUGH) {
                if (t.direction == Direction.CREDIT) PassThrough.linkId(e.key)
                else passLinks.firstOrNull { it.debitKey == e.key }?.let { PassThrough.linkId(it.creditKey) }
            } else null
            Classified(e, kind, if (kind == RowKind.SPEND || kind == RowKind.MONEY_IN) cat else null,
                if (kind == RowKind.TRANSFER) pair?.first else null, if (kind == RowKind.TRANSFER) pair?.third else null,
                if (waiting) "No debit SMS yet: confirm it left your account" else reason, byUser, share, toConfirm && !forOthers, forOthers, linkId)
        }
        // Second pass: a refund takes the category of the purchase it reverses, unless the user chose one.
        return first.map { c ->
            if (c.kind == RowKind.SPEND && !c.categoryByUser && c.txn.direction == Direction.CREDIT) {
                Splits.purchaseCategory(c, first)?.let { c.copy(category = it) } ?: c
            } else c
        }
    }

    private fun passReason(e: Entry, links: List<PassLink>, byKey: Map<String, Entry>): String {
        fun who(k: String) = byKey[k]?.txn?.counterparty ?: "someone"
        return if (e.txn.direction == Direction.CREDIT) {
            val out = links.filter { it.creditKey == e.key }.map { who(it.debitKey) }
            if (out.isEmpty()) "Holding for others" else "Passed on to " + out.joinToString(", ")
        } else {
            val from = links.filter { it.debitKey == e.key }.map { who(it.creditKey) }
            if (from.isEmpty()) "Passed on" else "Passed on, from " + from.joinToString(", ")
        }
    }

    /**
     * Pairs a debit from one own account with a credit of the same amount on another own account
     * within a few days. Strong signs (same reference, the other account's digits in the SMS, a card
     * bill payment) win; plain same-amount pairs must be at least ₹1,000 so a ₹500 UPI to a shop never
     * pairs with an unrelated ₹500 received. Each row pairs at most once, best match first.
     *
     * Returns dedupe key -> (pair id, reason, other key).
     */
    fun matchTransfers(entries: List<Entry>, notes: Map<String, RowNote>, settled: Set<String> = emptySet()): Map<String, Triple<String, String, String>> {
        val usable = entries.filter {
            val o = notes[it.key]?.override
            o != RowOverride.SPEND && o != RowOverride.IGNORE && it.key !in settled
        }
        val debits = usable.filter { it.txn.direction == Direction.DEBIT && it.txn.instrument != Instrument.CREDIT_CARD && it.txn.channel !in NOT_TRANSFER_CHANNELS }
        val credits = usable.filter {
            it.txn.direction == Direction.CREDIT && it.txn.channel !in NOT_TRANSFER_CHANNELS &&
                (it.txn.isCardBillPayment || !Splits.isRefund(it.txn)) &&
                (it.txn.instrument != Instrument.CREDIT_CARD || it.txn.isCardBillPayment)
        }
        val byAmount = credits.groupBy { it.txn.amountPaise }

        data class Cand(val d: Entry, val c: Entry, val score: Int, val days: Long)
        val cands = ArrayList<Cand>()
        for (d in debits) {
            for (c in byAmount[d.txn.amountPaise].orEmpty()) {
                if (c.txn.accountKey == d.txn.accountKey) continue
                val days = ChronoUnit.DAYS.between(d.txn.date, c.txn.date)
                if (days > MAX_DAYS_AFTER || days < -MAX_DAYS_BEFORE) continue
                val s = score(d.txn, c.txn, notes[d.key]?.override == RowOverride.TRANSFER || notes[c.key]?.override == RowOverride.TRANSFER)
                    ?: continue
                cands += Cand(d, c, s - 5 * abs(days).toInt(), abs(days))
            }
        }
        cands.sortWith(compareByDescending<Cand> { it.score }.thenBy { it.days }.thenBy { it.d.key }.thenBy { it.c.key })
        val out = HashMap<String, Triple<String, String, String>>()
        for (k in cands) {
            if (k.d.key in out || k.c.key in out) continue
            val id = pairId(k.d.key, k.c.key)
            val cardPay = k.c.txn.isCardBillPayment
            out[k.d.key] = Triple(id, if (cardPay) "Paid ${label(k.c.txn)} bill" else "Moved to ${label(k.c.txn)}", k.c.key)
            out[k.c.key] = Triple(id, if (cardPay) "Bill paid from ${label(k.d.txn)}" else "Moved from ${label(k.d.txn)}", k.d.key)
        }
        return out
    }

    /** Null when the two rows must not pair. */
    private fun score(d: SmsTxn, c: SmsTxn, userSaysTransfer: Boolean): Int? {
        var s = 10
        var strong = userSaysTransfer
        if (d.reference != null && c.reference != null && d.reference.equals(c.reference, ignoreCase = true)) { s += 100; strong = true }
        if (mentions(d.counterparty, c.last4) || mentions(c.counterparty, d.last4)) { s += 50; strong = true }
        if (c.isCardBillPayment) { s += 30; strong = true }
        if (c.isCardBillPayment && Categories.isCardBillPayee(d.counterparty)) s += 30
        if (d.channel in TRANSFER_CHANNELS && c.channel in TRANSFER_CHANNELS) s += 5
        // A debit to a known merchant is a purchase, whatever happens to arrive elsewhere that day.
        if (!strong && Categories.keywordGuess(d) != null) return null
        if (!strong && d.amountPaise < WEAK_PAIR_MIN_PAISE) return null
        if (userSaysTransfer) s += 20
        return s
    }

    /** True when [text] shows the account digits [last4] (e.g. "A/c XX222" for account ending 222). */
    private fun mentions(text: String?, last4: String?): Boolean {
        if (text == null || last4 == null || last4.length < 3) return false
        return Regex("\\d{3,}").findAll(text).any { m ->
            val v = m.value
            v.endsWith(last4) || (v.length >= 3 && last4.endsWith(v))
        }
    }

    private fun label(t: SmsTxn): String {
        val kind = when (t.instrument) {
            Instrument.CREDIT_CARD -> " card"
            Instrument.PREPAID_CARD -> " prepaid card"
            Instrument.DEPOSIT -> " FD"
            else -> ""
        }
        return Banks.display(t.bank) + kind + (t.last4?.let { " ··$it" } ?: "")
    }

    fun pairId(a: String, b: String): String {
        val (x, y) = if (a < b) a to b else b to a
        val h = MessageDigest.getInstance("SHA-256").digest("$x|$y".toByteArray())
        return "tp-" + h.take(6).joinToString("") { "%02x".format(it) }
    }
}

/** Money coming in: shown and synced, never counted as spending. Paths are under the "Income" major. */
object Income {
    const val MAJOR = "Income"
    val minors = listOf("Salary", "Interest", "Cashback", "Other income")
    private val salary = Regex("\\bSAL(ARY)?\\b|\\bSALARY|PAYROLL", RegexOption.IGNORE_CASE)

    fun isIncome(category: String): Boolean = CategoryTree.major(category).equals(MAJOR, ignoreCase = true)

    fun path(minor: String) = CategoryTree.path(MAJOR, minor)

    /** "Always" rules for money in are kept apart from spending rules, so paying and being paid by the same person don't clash. */
    fun ruleKey(payee: String) = "MONEY IN · $payee"

    /** Salary when the SMS says so (SAL, SALARY, PAYROLL); interest and cashback by channel; else other income. */
    fun guess(t: SmsTxn): String = when {
        t.channel == "INTEREST" -> path("Interest")
        t.channel == "CASHBACK" -> path("Cashback")
        listOfNotNull(t.counterparty, t.reference, t.channel).any { salary.containsMatchIn(it) } -> path("Salary")
        else -> path("Other income")
    }
}
