package app.paisa.sample

import app.paisa.budget.PassLink
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.budget.Settlement
import app.paisa.budget.Share
import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.ParseResult
import app.paisa.parser.SmsTxn
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/**
 * Made-up data for "Try sample data": three months of a fictional household, built so every screen and
 * state of the app shows up (categories, needs category, to confirm, splits, owed to you, pass-through,
 * holding for others, refunds, transfers, card bills, balances, couldn't read).
 *
 * It is only ever written to the separate sample database, never to the real one. Account names are
 * generic ("Salary account", "Travel card"), people and merchants are invented, and the same seed gives
 * the same story every time. Dates count back from [build]'s `today`, so it always looks current.
 */
object SampleData {

    /** Sender of sample transactions. Real SMS senders always have a DLT header, so this never clashes. */
    const val SENDER = "SAMPLE"
    /** Sender of the one sample message that shows in "Couldn't read". */
    const val UNREAD_SENDER = "SAMPLE-BANK"

    private const val SEP = '\t'
    private const val VERSION = "paisa-sample-1"

    data class SampleSms(val sender: String, val body: String, val receivedAt: Long)

    /** Everything the sample database holds. Keys of the maps are dedupe keys of sample rows. */
    data class Sample(
        val sms: List<SampleSms>,
        val notes: Map<String, RowNote>,
        val splits: Map<String, List<Share>>,
        val settlements: Map<String, Settlement>,
        val passLinks: List<PassLink>,
        val owner: String,
    )

    fun isSample(sender: String): Boolean = sender == SENDER || sender == UNREAD_SENDER

    /** Reads a sample message the way [app.paisa.parser.SmsParser] reads a real one. */
    fun parse(sender: String, body: String): ParseResult = when (sender) {
        SENDER -> decode(body)?.let { ParseResult.Txn(it) } ?: ParseResult.Unrecognised
        else -> ParseResult.Unrecognised
    }

    fun encode(t: SmsTxn): String = listOf(
        VERSION, t.bank, t.instrument.name, t.last4.orEmpty(), t.date.toString(), t.direction.name, t.amountPaise.toString(),
        t.balancePaise?.toString().orEmpty(), t.counterparty.orEmpty(), t.reference.orEmpty(), t.channel.orEmpty(),
        if (t.isCardBillPayment) "1" else "", t.availableLimitPaise?.toString().orEmpty(),
    ).joinToString(SEP.toString())

    fun decode(body: String): SmsTxn? {
        val f = body.split(SEP)
        if (f.size != 13 || f[0] != VERSION) return null
        return runCatching {
            SmsTxn(
                bank = f[1],
                instrument = Instrument.valueOf(f[2]),
                last4 = f[3].ifEmpty { null },
                date = LocalDate.parse(f[4]),
                direction = Direction.valueOf(f[5]),
                amountPaise = f[6].toLong(),
                balancePaise = f[7].ifEmpty { null }?.toLong(),
                counterparty = f[8].ifEmpty { null },
                reference = f[9].ifEmpty { null },
                channel = f[10].ifEmpty { null },
                isCardBillPayment = f[11] == "1",
                availableLimitPaise = f[12].ifEmpty { null }?.toLong(),
            )
        }.getOrNull()
    }

    // ---------- the story ----------

    private class Acct(val bank: String, val instrument: Instrument, val last4: String?, var balance: Long, val limit: Long? = null)

    private val SALARY = Acct("Salary", Instrument.ACCOUNT, "4821", 2_10_000_00)
    private val SAVINGS = Acct("Savings", Instrument.ACCOUNT, "3307", 3_45_000_00)
    private val SPENDS = Acct("Spends", Instrument.ACCOUNT, "6610", 38_000_00)
    private val JOINT = Acct("Joint", Instrument.ACCOUNT, "7734", 52_000_00)
    private val TRAVEL = Acct("Travel", Instrument.CREDIT_CARD, "9012", 0, limit = 4_00_000_00)
    private val SHOPPING = Acct("Shopping", Instrument.CREDIT_CARD, "5560", 0, limit = 2_50_000_00)
    private val FASTAG = Acct("Highway", Instrument.FASTAG, null, 2_500_00)

    private const val DINING = "Food › Dining out"

    fun build(today: LocalDate, zone: ZoneId = ZoneId.of("Asia/Kolkata")): Sample = Builder(today, zone).run()

    private class Builder(val today: LocalDate, val zone: ZoneId) {
        val rnd = Random(20261203)
        val start: LocalDate = today.withDayOfMonth(1).minusMonths(2)
        val accts = listOf(SALARY, SAVINGS, SPENDS, JOINT, TRAVEL, SHOPPING, FASTAG).map {
            Acct(it.bank, it.instrument, it.last4, it.balance, it.limit)
        }.associateBy { it.bank }
        val txns = ArrayList<SmsTxn>()
        val notes = LinkedHashMap<String, RowNote>()
        val splits = LinkedHashMap<String, List<Share>>()
        val settlements = LinkedHashMap<String, Settlement>()
        val passLinks = ArrayList<PassLink>()
        val cardKeys = HashSet<String>()
        var ref = 600_100_000_000L

        fun a(name: String) = accts.getValue(name)

        fun nextRef(): String = (ref++).toString()

        /** Adds one row and returns its dedupe key, or null when the date is in the future. */
        fun add(
            acct: Acct, day: LocalDate, dir: Direction, rupees: Long, who: String?, channel: String?,
            reference: String? = if (acct.instrument == Instrument.ACCOUNT) nextRef() else null,
            cardBill: Boolean = false, paise: Long = 0,
        ): String? {
            if (day.isAfter(today) || day.isBefore(start)) return null
            var amount = rupees * 100 + paise
            val isCard = acct.instrument == Instrument.CREDIT_CARD
            // Card rows are keyed by card, day and amount: keep same-day amounts apart.
            if (isCard) while (!cardKeys.add("${acct.last4}|$day|$amount")) amount += 100
            val t = SmsTxn(
                bank = acct.bank,
                instrument = acct.instrument,
                last4 = acct.last4,
                date = day,
                direction = dir,
                amountPaise = amount,
                counterparty = who,
                reference = reference,
                channel = channel,
                isCardBillPayment = cardBill,
            )
            txns += t
            return t.dedupeKey()
        }

        fun spend(acct: Acct, day: LocalDate, rupees: Long, who: String, channel: String? = null, category: String? = null): String? {
            val ch = channel ?: if (acct.instrument == Instrument.ACCOUNT) "UPI" else "CARD"
            val key = add(acct, day, Direction.DEBIT, rupees, who, ch) ?: return null
            if (category != null) notes[key] = RowNote(category)
            return key
        }

        fun transfer(from: Acct, to: Acct, day: LocalDate, rupees: Long) {
            val r = nextRef()
            add(from, day, Direction.DEBIT, rupees, "${to.bank.uppercase()} A/C XX${to.last4}", "IMPS", reference = r)
            add(to, day, Direction.CREDIT, rupees, "${from.bank.uppercase()} A/C XX${from.last4}", "IMPS", reference = r)
        }

        /** Pays last month's card spends in full from the salary account. */
        fun payCard(card: Acct, month: LocalDate, day: LocalDate) {
            val inMonth = txns.filter { it.bank == card.bank && it.date.year == month.year && it.date.month == month.month }
            val due = (inMonth.filter { it.direction == Direction.DEBIT }.sumOf { it.amountPaise } -
                inMonth.filter { it.direction == Direction.CREDIT }.sumOf { it.amountPaise }) / 100
            if (due <= 0 || day.isAfter(today)) return
            add(a("Salary"), day, Direction.DEBIT, due, "CREDIT CARD PAYMENT XX${card.last4}", "NEFT")
            add(card, day, Direction.CREDIT, due, "PAYMENT RECEIVED", null, cardBill = true)
        }

        /** Running balances (accounts, FASTag) and available limits (cards), in date order. */
        fun withBalances(rows: List<SmsTxn>): List<SmsTxn> = rows.sortedBy { it.date }.map { t ->
            val acct = accts.getValue(t.bank)
            val sign = if (t.direction == Direction.DEBIT) -1 else 1
            if (acct.instrument == Instrument.CREDIT_CARD) {
                acct.balance -= sign * t.amountPaise
                t.copy(availableLimitPaise = acct.limit?.let { it - acct.balance })
            } else {
                acct.balance += sign * t.amountPaise
                t.copy(balancePaise = acct.balance)
            }
        }

        fun dayIn(month: LocalDate, d: Int): LocalDate = month.withDayOfMonth(minOf(d, month.lengthOfMonth()))

        fun run(): Sample {
            for (m in 0..2) {
                val month = start.plusMonths(m.toLong())
                val latest = m == 2
                monthly(month, latest)
                everyday(month, latest)
            }
            oneOffs()
            for (m in 0..1) {
                val month = start.plusMonths(m.toLong())
                payCard(a("Travel"), month, dayIn(month.plusMonths(1), 6))
                payCard(a("Shopping"), month, dayIn(month.plusMonths(1), 8))
            }
            val owner = "Aarav"
            val sms = withBalances(txns).mapIndexed { i, t ->
                val at = t.date.atTime(9, 0).plusMinutes((i % 600).toLong()).atZone(zone).toInstant().toEpochMilli()
                SampleSms(SENDER, encode(t), at)
            } + SampleSms(
                UNREAD_SENDER,
                "Dear customer, a standing instruction on a/c XX6610 for Rs 1,250 is due on " +
                    today.minusDays(3) + ". Ref SI0091. This message could not be read as a transaction.",
                today.minusDays(3).atTime(8, 15).atZone(zone).toInstant().toEpochMilli(),
            )
            return Sample(sms, notes, splits, settlements, passLinks, owner)
        }

        fun monthly(month: LocalDate, latest: Boolean) {
            add(a("Salary"), dayIn(month, 1), Direction.CREDIT, 1_85_000, "ACME SOFTWARE PVT LTD SALARY", "NEFT")
            transfer(a("Salary"), a("Spends"), dayIn(month, 2), 45_000)
            transfer(a("Salary"), a("Savings"), dayIn(month, 2), 60_000)
            transfer(a("Salary"), a("Joint"), dayIn(month, 3), 40_000)
            spend(a("Joint"), dayIn(month, 4), 28_000, "SHREE HOMES RENT")
            spend(a("Savings"), dayIn(month, 5), 32_500, "HOME LOAN EMI XX2207", "NACH")
            spend(a("Savings"), dayIn(month, 7), 14_200, "CAR LOAN EMI XX5518", "NACH")
            spend(a("Savings"), dayIn(month, 10), 15_000, "INDIAN CLEARING CORP MUTUAL FUND SIP", "NACH")
            spend(a("Savings"), dayIn(month, 10), 5_000, "PROTEAN NPS CONTRIBUTION", "NACH")
            spend(a("Spends"), dayIn(month, 12), 2_340 + rnd.nextLong(0, 600), "CITY ELECTRICITY BOARD", "BBPS")
            spend(a("Spends"), dayIn(month, 14), 1_179, "SPEEDNET BROADBAND")
            spend(a("Travel"), dayIn(month, 15), 649, "STREAMBOX SUBSCRIPTION", category = "Subscriptions › Streaming")
            spend(a("Shopping"), dayIn(month, 16), 299, "CLOUDVAULT STORAGE", category = "Subscriptions › Cloud & storage")
            spend(a("Spends"), dayIn(month, 17), 999, "FITZONE GYM")
            spend(a("Spends"), dayIn(month, 28), 3_500, "GREENWOOD SOCIETY MAINTENANCE")
            // The maid is paid by UPI to a person: confirmed in earlier months, waiting in To confirm this month.
            val maid = spend(a("Joint"), dayIn(month, 25), 4_000, "SUNITA DEVI")
            if (maid != null && !latest) notes[maid] = RowNote("Household help › Maid")
        }

        fun everyday(month: LocalDate, latest: Boolean) {
            val last = if (latest) today.dayOfMonth else month.lengthOfMonth()
            for (d in 1..last) {
                val day = month.withDayOfMonth(d)
                if (d % 2 == 0) spend(a("Spends"), day, 64 + rnd.nextLong(0, 30), "DAILY DAIRY FARM")
                if (d % 7 == 3) spend(a("Shopping"), day, 1_200 + rnd.nextLong(0, 2_400), "FRESH MART SUPERMARKET")
                if (d % 9 == 4) spend(a("Spends"), day, 350 + rnd.nextLong(0, 500), "QUICKCART GROCER")
                if (d % 5 == 1) spend(a("Travel"), day, 380 + rnd.nextLong(0, 700), "TASTY BITES KITCHEN")
                if (d % 6 == 2) spend(a("Spends"), day, 180 + rnd.nextLong(0, 250), "BREW HOUSE CAFE")
                if (d % 10 == 6) spend(a("Travel"), day, 2_500 + rnd.nextLong(0, 1_500), "CITY PETRO SERVICE STATION")
                if (d % 8 == 5) add(a("Highway"), day, Direction.DEBIT, 85 + rnd.nextLong(0, 200), "NH48 TOLL PLAZA", "FASTAG")
                if (d % 11 == 7) spend(a("Spends"), day, 220 + rnd.nextLong(0, 600), "GREENLEAF PHARMACY")
                if (d % 4 == 0) {
                    // Small UPI to people (tea, auto): suggested as Everyday UPI until confirmed.
                    val who = listOf("RAJU", "MOHAN KUMAR", "ANIL", "SURESH")[rnd.nextInt(4)]
                    val key = spend(a("Spends"), day, 20 + rnd.nextLong(0, 230), who)
                    if (key != null && !latest) notes[key] = RowNote("Everyday UPI › Tea & snacks")
                }
                // Food delivery from a merchant the keywords don't know: categorised by hand, except this month.
                if (d % 6 == 5) {
                    val key = spend(a("Travel"), day, 420 + rnd.nextLong(0, 500), "FOODIE EXPRESS PVT LTD")
                    if (key != null && !latest) notes[key] = RowNote("Food › Food delivery")
                }
            }
            spend(a("Shopping"), dayIn(month, 9), 2_200 + rnd.nextLong(0, 3_000), "URBAN STYLE FASHION", category = "Shopping › Clothing & footwear")
            spend(a("Travel"), dayIn(month, 13), 900 + rnd.nextLong(0, 400), "STAR CINEMA")
            spend(a("Spends"), dayIn(month, 19), 800, "GLOW SALON")
            spend(a("Spends"), dayIn(month, 21), 5_000, "ATM CASH WITHDRAWAL", "ATM")
        }

        fun oneOffs() {
            val m1 = start
            val m2 = start.plusMonths(1)
            val m3 = start.plusMonths(2)

            // Yearly health policy, interest and cashback.
            spend(a("Savings"), dayIn(m1, 20), 24_000, "SECURECARE HEALTH INSURANCE", "NACH")
            add(a("Savings"), m2.minusDays(1), Direction.CREDIT, 6_840, "INTEREST CREDIT", "INTEREST")
            add(a("Shopping"), dayIn(m2, 11), Direction.CREDIT, 350, "CASHBACK", "CASHBACK")

            // A laptop bag returned: the refund takes the category of the purchase.
            spend(a("Shopping"), dayIn(m2, 22), 2_499, "TECHWORLD ELECTRONICS")
            add(a("Shopping"), dayIn(m2, 26), Direction.CREDIT, 2_499, "TECHWORLD ELECTRONICS", "REFUND")

            // Weekend trip on the travel card.
            spend(a("Travel"), dayIn(m2, 18), 18_400, "SKYWAYS AIRLINES", category = "Luxury/Travel › Flights")
            spend(a("Travel"), dayIn(m2, 19), 12_600, "SKYLINE HOTEL AND SUITES")
            spend(a("Travel"), dayIn(m2, 20), 3_150, "HOLIDAY TRAVEL DESK")

            // Dinner split three ways: Aditi paid back, Kabir still owes.
            val dinnerDay = minOf(dayIn(m3, 6), today)
            spend(a("Travel"), dinnerDay, 4_800, "SUNRISE RESTAURANT")?.let { dinner ->
                splits[dinner] = listOf(Share("Aditi", 1_600_00), Share("Kabir", 1_600_00))
                add(a("Spends"), dinnerDay.plusDays(1).coerceAtMost(today), Direction.CREDIT, 1_600, "ADITI SHARMA", "UPI")
                    ?.let { settlements[it] = Settlement(dinner, "Aditi") }
            }
            // Concert tickets paid in full for a friend, not paid back yet.
            spend(a("Shopping"), dayIn(m2, 27), 3_000, "STAR CINEMA LIVE EVENTS")?.let { k ->
                splits[k] = listOf(Share("Neha", 3_000_00))
            }
            // A friend sent money for a flight booked on his behalf: pass-through, both sides left out.
            val pDay = dayIn(m2, 3)
            val credit = add(a("Spends"), pDay, Direction.CREDIT, 12_000, "VIKRAM MEHTA", "UPI")
            val debit = spend(a("Spends"), pDay.plusDays(1), 11_850, "SKYWAYS AIRLINES")
            if (credit != null && debit != null) passLinks += PassLink(credit, debit)
            // Money held for family, not passed on yet: shows in Holding for others.
            add(a("Joint"), minOf(dayIn(m3, 2), today), Direction.CREDIT, 5_000, "RAJESH SHARMA", "UPI")
                ?.let { notes[it] = RowNote(override = RowOverride.PASS_THROUGH) }
            // A big payment to a person this month, left for the user to pick a category.
            spend(a("Joint"), minOf(dayIn(m3, 5), today), 6_500, "PRAKASH YADAV")
            spend(a("Joint"), minOf(dayIn(m3, 8), today), 2_000, "MEERA KAPOOR")
            // Electronics bought this month.
            spend(a("Shopping"), minOf(dayIn(m3, 4), today), 7_999, "TECHWORLD ELECTRONICS")
        }
    }
}

private fun LocalDate.coerceAtMost(max: LocalDate): LocalDate = if (isAfter(max)) max else this
