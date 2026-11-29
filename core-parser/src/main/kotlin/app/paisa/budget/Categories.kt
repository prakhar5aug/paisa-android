package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn

/**
 * Picks a budget category for a transaction.
 *
 * Order: the user's choice on that row, then the user's own "always" rule for the payee, then the
 * built-in merchant keywords, then the account's job (the only budget line paid from that bank).
 * Built-in keywords name an intent ("Food", "Groceries"...) and land on whichever of the user's
 * budget lines matches it, so the user's own line names are kept.
 */
object Categories {

    /** Category id prefix for a yearly bill: `bill:<id>`. Such rows fill that bill's fund, not a monthly line. */
    const val BILL_PREFIX = "bill:"
    const val UNCATEGORISED = "Uncategorised"

    fun billCategory(billId: String) = "$BILL_PREFIX$billId"
    fun billId(category: String?): String? = category?.takeIf { it.startsWith(BILL_PREFIX) }?.removePrefix(BILL_PREFIX)

    /** Built-in intents: the name used when no budget line matches, and how a line name is recognised. */
    internal enum class Intent(val fallbackName: String, val lineName: Regex) {
        MF("MF", Regex("\\bmf\\b|mutual|invest|\\bsip\\b", RegexOption.IGNORE_CASE)),
        LOAN("Loan", Regex("loan|\\bemi\\b", RegexOption.IGNORE_CASE)),
        GROCERIES("Groceries", Regex("grocer", RegexOption.IGNORE_CASE)),
        HEALTH("Health", Regex("health|medic", RegexOption.IGNORE_CASE)),
        EDUCATION("Education", Regex("educat|school|fees", RegexOption.IGNORE_CASE)),
        UTILITY("Utility & Fuel", Regex("utilit|fuel", RegexOption.IGNORE_CASE)),
        FOOD("Food", Regex("food|dining|eating", RegexOption.IGNORE_CASE)),
        MAINTENANCE("Maintenance", Regex("mainten|repair", RegexOption.IGNORE_CASE)),
        ENTERTAINMENT("Entertainment", Regex("entertain|movies|ott", RegexOption.IGNORE_CASE)),
        TRAVEL("Luxury/Travel", Regex("travel|luxury|holiday", RegexOption.IGNORE_CASE)),
        CASH("Cash & Maid", Regex("cash|maid", RegexOption.IGNORE_CASE)),
    }

    private fun words(vararg w: String) = Regex(w.joinToString("|"), RegexOption.IGNORE_CASE)

    /** Merchant keywords, checked in this order (Instamart before Swiggy, so groceries win). */
    private val keywordRules: List<Pair<Regex, Intent>> = listOf(
        words("INSTAMART", "ZEPTO", "BLINKIT", "GROFERS", "BIG ?BASKET", "BBNOW", "DMART", "AVENUE SUPERMART",
            "JIOMART", "MORE RETAIL", "NATURE'?S BASKET", "SUPERMARKET", "SUPER MARKET", "KIRANA", "GROCER",
            "RATNADEEP", "SPENCER", "RELIANCE FRESH", "RELIANCE SMART", "COUNTRY DELIGHT", "MILKBASKET",
            "DAILY ?NINJA", "LICIOUS", "FRESH ?TO ?HOME") to Intent.GROCERIES,
        words("SWIGGY", "ZOMATO", "EAZYDINER", "DOMINO", "MCDONALD", "\\bKFC\\b", "STARBUCKS", "RESTAURANT",
            "\\bCAFE", "PIZZA", "BARBEQUE", "HALDIRAM", "CHAAYOS", "BURGER", "SUBWAY", "BAKERY", "BIRYANI",
            "DINEOUT", "THIRD WAVE", "BLUE TOKAI") to Intent.FOOD,
        words("PETROL", "\\bFUEL", "HPCL", "BPCL", "IOCL", "INDIAN ?OIL", "HINDUSTAN PETRO", "BHARAT PETRO",
            "\\bSHELL\\b", "NAYARA", "ELECTRICITY", "BESCOM", "TATA POWER", "ADANI ELEC", "MSEDCL", "TNEB",
            "BSES", "AIRTEL", "\\bJIO", "VODAFONE", "\\bVI\\b", "BSNL", "FIBERNET", "BROADBAND", "INDANE",
            "BHARAT ?GAS", "HP GAS", "PIPED GAS", "MAHANAGAR GAS", "WATER BILL", "RECHARGE", "\\bBBPS\\b",
            "FASTAG", "PARKING", "\\bUBER\\b", "\\bOLA\\b", "RAPIDO") to Intent.UTILITY,
        words("APOLLO", "PHARM", "MEDPLUS", "\\b1MG\\b", "NETMEDS", "HOSPITAL", "CLINIC", "DIAGNOSTIC",
            "ORANGE HEALTH", "HEALTHIANS", "PRACTO", "DENTAL", "MEDICAL", "MEDICINE", "CHEMIST", "THYROCARE",
            "\\bLAB\\b", "LABS\\b", "CULT ?FIT", "CURE ?FIT") to Intent.HEALTH,
        words("NETFLIX", "HOTSTAR", "PRIME VIDEO", "SPOTIFY", "BOOKMYSHOW", "\\bPVR", "\\bINOX", "YOUTUBE",
            "SONY ?LIV", "\\bZEE5", "\\bSTEAM", "PLAYSTATION", "GAANA", "AUDIBLE", "JIOCINEMA", "DISTRICT")
            to Intent.ENTERTAINMENT,
        words("MAKEMYTRIP", "MAKE MY TRIP", "GOIBIBO", "CLEARTRIP", "IRCTC", "INDIGO", "AIR ?INDIA", "VISTARA",
            "AKASA", "SPICEJET", "AIRBNB", "\\bOYO\\b", "HOTEL", "RESORT", "BOOKING\\.COM", "AGODA", "EASEMYTRIP",
            "IXIGO", "THOMAS COOK", "AIRPORT", "DUTY FREE", "TRAVEL") to Intent.TRAVEL,
        words("SCHOOL", "COLLEGE", "ACADEMY", "UDEMY", "COURSERA", "BYJU", "\\bFEES?\\b", "UNIVERSITY",
            "VIDYA", "TUITION", "CLASSES", "KINDERGARTEN", "PLAYSCHOOL", "STATIONERY") to Intent.EDUCATION,
        words("MAINTENANCE", "SOCIETY", "MYGATE", "NOBROKER", "\\bADDA\\b", "PLUMB", "ELECTRICIAN",
            "URBAN ?COMPANY", "URBANCLAP", "REPAIR", "SERVICE CENT", "CARPENTER", "PEST CONTROL", "LAUNDRY",
            "DRY ?CLEAN") to Intent.MAINTENANCE,
        words("\\bATM\\b", "CASH WITHDRAWAL", "CASH WDL", "\\bMAID\\b", "\\bCOOK\\b", "\\bDRIVER\\b")
            to Intent.CASH,
        words("MUTUAL ?FUND", "\\bMF\\b", "\\bBSE\\b", "\\bICCL\\b", "INDIAN CLEARING", "NSE CLEARING",
            "\\bCAMS\\b", "KFIN", "GROWW", "ZERODHA", "\\bCOIN\\b", "\\bSIP\\b", "AMC\\b", "\\bNPS\\b",
            "PROTEAN", "\\bPPF\\b") to Intent.MF,
        words("\\bLOAN\\b", "\\bEMI\\b", "HOME ?LN", "LOAN ?A/?C", "BAJAJ FIN") to Intent.LOAN,
    )

    /**
     * Payees that are credit card bill payments: the money moves from a bank account to the user's own
     * card, so it is a transfer, never a spend (the card purchases are the spends).
     */
    private val cardPayment = Regex(
        "\\bCRED\\b|CRED ?CLUB|CREDCLUB|DREAMPLUG|CREDIT ?CARD|\\bCC ?(BILL|PAYMENT|PMT)\\b|CARD ?BILL|" +
            "CARD ?PAYMENT|AMERICAN EXPRESS|\\bAMEX\\b|SBI ?CARDS?\\b|SBICARD|BOBCARD|BOB ?FINANCIAL|" +
            "ICICI ?CARD|HDFC ?CARD|AXIS ?CARD|INDUSIND ?CARD|IDFC ?FIRST ?CARD|AU ?CARD|" +
            "BILLDESK.*CARD|CARD.*BILLDESK",
        RegexOption.IGNORE_CASE,
    )

    fun isCardBillPayee(counterparty: String?): Boolean = counterparty != null && cardPayment.containsMatchIn(counterparty)

    /** The payee as used in "always" rules: upper case, letters and spaces only. */
    fun payeeKey(counterparty: String?): String? =
        counterparty?.uppercase()?.replace(Regex("[^A-Z& ]"), " ")?.replace(Regex("\\s+"), " ")?.trim()
            ?.takeIf { it.length >= 2 }

    /** Category from built-in keywords, resolved to one of [lineNames] when one matches. */
    fun keywordCategory(t: SmsTxn, lineNames: List<String>): String? {
        val intent = keywordIntent(t) ?: return null
        return resolve(intent, lineNames)
    }

    internal fun keywordIntent(t: SmsTxn): Intent? {
        if (t.instrument == Instrument.FASTAG && t.direction == Direction.DEBIT) return Intent.UTILITY
        if (t.channel == "ATM") return Intent.CASH
        val who = t.counterparty ?: return null
        return keywordRules.firstOrNull { (re, _) -> re.containsMatchIn(who) }?.second
    }

    internal fun resolve(intent: Intent, lineNames: List<String>): String =
        lineNames.firstOrNull { it.equals(intent.fallbackName, ignoreCase = true) }
            ?: lineNames.firstOrNull { intent.lineName.containsMatchIn(it) }
            ?: intent.fallbackName

    /**
     * Account jobs: a bank account that pays for exactly one budget line (its "Paid from") gets that
     * line for debits no keyword matched, e.g. SBM pays Luxury/Travel, HDFC pays the home loan.
     */
    fun accountDefaults(lines: List<BudgetLine>): Map<String, String> =
        lines.filter { it.paidFrom.isNotBlank() }
            .groupBy { it.paidFrom.trim().uppercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.single().category }

    fun accountDefault(t: SmsTxn, defaults: Map<String, String>): String? {
        if (t.instrument != Instrument.ACCOUNT || t.direction != Direction.DEBIT) return null
        return defaults[t.bank.uppercase()]
            ?: defaults.entries.firstOrNull { (bank, _) -> bank.length >= 3 && (t.bank.uppercase().startsWith(bank) || bank.startsWith(t.bank.uppercase())) }?.value
    }
}
