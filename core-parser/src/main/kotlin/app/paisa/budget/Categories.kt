package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn

/**
 * Picks a category for a transaction, as a path in the [CategoryTree] ("Food › Dining out").
 *
 * Order: the user's choice on that row, then the user's own "always" rule for the payee, then the
 * built-in merchant keywords, then the account's job (the only category paid from that bank). A UPI
 * payment to a person is only a suggestion until the user confirms it.
 */
object Categories {

    /** The Sheet's category for moves between own accounts and card bill payments (the dashboard skips it). */
    const val TRANSFER = "Transfer"

    /** A built-in keyword's (major, minor). */
    data class Guess(val major: String, val minor: String)

    private fun words(vararg w: String) = Regex(w.joinToString("|"), RegexOption.IGNORE_CASE)

    private fun rule(major: String, minor: String, vararg w: String) = words(*w) to Guess(major, minor)

    /** Merchant keywords, checked in this order (Instamart before Swiggy, Indane before IOCL, District Dining before District). */
    private val keywordRules: List<Pair<Regex, Guess>> = listOf(
        rule("Groceries", "Quick commerce", "INSTAMART", "ZEPTO", "BLINKIT", "GROFERS", "BBNOW"),
        rule("Groceries", "Supermarket & online", "BIG ?BASKET", "INNOVATIVE RE", "DMART", "AVENUE SUPERMART", "JIOMART",
            "MORE RETAIL", "NATURE'?S BASKET", "SUPERMARKET", "SUPER MARKET", "RATNADEEP", "SPENCER", "RELIANCE FRESH",
            "RELIANCE SMART"),
        rule("Groceries", "Milk & daily essentials", "COUNTRY DELIGHT", "MILKBASKET", "DAILY ?NINJA", "\\bMILK", "DAIRY"),
        rule("Groceries", "Meat & fish", "LICIOUS", "FRESH ?TO ?HOME", "\\bMEAT", "CHICKEN"),
        rule("Groceries", "Fruits & vegetables", "FRUIT", "VEGETABLE", "SABZI"),
        rule("Groceries", "Kirana & local store", "KIRANA", "GROCER", "GENERAL STOR", "PROVISION"),
        rule("Food", "Dining out", "DISTRICT DIN", "EAZYDINER", "DINEOUT", "RESTAURANT", "BARBEQUE", "KITCHEN", "\\bKITC",
            "DOMINO", "MCDONALD", "\\bKFC\\b", "PIZZA", "BURGER", "SUBWAY", "\\bDHABA"),
        rule("Food", "Food delivery", "SWIGGY", "ZOMATO"),
        rule("Food", "Cafe & coffee", "STARBUCKS", "\\bCAFE", "CHAAYOS", "BARISTA", "THIRD WAVE", "BLUE TOKAI", "COFFEE"),
        rule("Food", "Street food & snacks", "HALDIRAM", "MOMO", "\\bCHEF\\b", "BAKERY", "BAKERS", "BIRYANI", "SWEETS", "CHAAT"),
        rule("Insurance", "Health", "STAR HEALTH", "NIVA BUPA", "CARE HEALTH", "HDFC ERGO", "HEALTH INSURANCE"),
        rule("Insurance", "Term life", "\\bLIC\\b", "LIFE INSURANCE", "MAX LIFE", "HDFC LIFE", "ICICI PRU", "TATA AIA"),
        rule("Insurance", "Other", "INSURANCE", "POLICYBAZAAR", "\\bACKO\\b", "GO ?DIGIT"),
        rule("Subscriptions", "Streaming", "NETFLIX", "HOTSTAR", "PRIME VIDEO", "SPOTIFY", "YOUTUBE", "SONY ?LIV", "\\bZEE5",
            "JIOCINEMA", "JIOHOTSTAR", "GAANA", "AUDIBLE"),
        rule("Subscriptions", "Cloud & storage", "GOOGLE ?ONE", "ICLOUD", "DROPBOX"),
        rule("Subscriptions", "Apps & software", "GOOGLE ?PLAY", "ANTHROPIC", "OPENAI", "CHATGPT", "APPLE\\.COM", "ITUNES",
            "MICROSOFT", "ADOBE", "NOTION", "CANVA"),
        rule("Bills & Utilities", "Cooking gas", "INDANE", "BHARAT ?GAS", "HP ?GAS", "PIPED GAS", "MAHANAGAR GAS", "\\bIGL\\b",
            "GAS BILL", "LPG"),
        rule("Bills & Utilities", "Electricity", "ELECTRICITY", "BESCOM", "TATA POWER", "ADANI ELEC", "MSEDCL", "TNEB", "BSES",
            "TPDDL", "\\bUHBVN", "\\bDHBVN", "POWER DISTRIB"),
        rule("Bills & Utilities", "Water", "WATER BILL", "\\bJAL\\b", "\\bDJB\\b"),
        rule("Bills & Utilities", "Broadband & DTH", "AIRTEL", "FIBERNET", "BROADBAND", "ACT FIBER", "TATA ?PLAY", "DISH ?TV", "\\bDTH\\b"),
        rule("Bills & Utilities", "Mobile", "MYJIO", "\\bJIO", "VODAFONE", "\\bVI\\b", "BSNL", "RECHARGE"),
        rule("Bills & Utilities", "Other", "\\bBBPS\\b"),
        rule("Transport", "Fuel", "PETRO", "\\bFUEL", "HPCL", "BPCL", "IOCL", "INDIAN ?OIL", "\\bSHELL\\b", "NAYARA", "FILLING STATION"),
        rule("Transport", "Cab & auto", "\\bUBER\\b", "\\bOLA\\b", "RAPIDO", "GREEN ?SM", "BLU ?SMART", "NAMMA ?YATRI"),
        rule("Transport", "FASTag & tolls", "FASTAG", "\\bTOLL"),
        rule("Transport", "Parking", "PARKING"),
        rule("Transport", "Metro & bus", "METRO", "\\bDMRC\\b", "\\bBMTC\\b"),
        rule("Health", "Lab tests", "ORANGE HEALTH", "HEALTHIANS", "THYROCARE", "DIAGNOSTIC", "\\bLAB\\b", "LABS\\b", "PATHOLOG"),
        rule("Health", "Medicines", "PHARM", "MEDPLUS", "\\b1MG\\b", "NETMEDS", "CHEMIST", "MEDICAL", "MEDICINE", "APOLLO"),
        rule("Health", "Hospital", "HOSPITAL", "HEALTHCAR"),
        rule("Health", "Dental & eye", "DENTAL", "LENSKART", "\\bEYE"),
        rule("Health", "Doctor & consultation", "CLINIC", "MEDICLIN", "\\bDR\\b", "PRACTO"),
        rule("Health", "Fitness & sports", "CULT ?FIT", "CURE ?FIT", "SPORTIFY", "PLAYO", "\\bGYM\\b", "FITNESS"),
        rule("Entertainment", "Games", "\\bSTEAM", "PLAYSTATION", "XBOX"),
        rule("Entertainment", "Movies & events", "BOOKMYSHOW", "\\bPVR", "\\bINOX", "DISTRICT", "ENTERTAIN", "CINEMA"),
        rule("Shopping", "Clothing & footwear", "MYNTRA", "\\bAJIO", "\\bZARA\\b", "PANTALOON", "WESTSIDE", "MAX FASHION",
            "\\bBATA\\b", "\\bNIKE\\b", "ADIDAS", "\\bPUMA\\b", "UNIQLO", "DECATHLON"),
        rule("Shopping", "Electronics & accessories", "STOPSHOPSWIPE", "CROMA", "RELIANCE DIGITAL", "VIJAY SALES", "\\bMOBILE\\b",
            "ELECTRONIC"),
        rule("Shopping", "Online shopping", "AMAZON", "FLIPKART", "MEESHO", "TATA ?CLIQ", "SNAPDEAL"),
        rule("Home & Maintenance", "Appliances & service", "EUREKA ?FORB", "KENT RO", "SERVICE CENT"),
        rule("Home & Maintenance", "Repairs & electrician", "ELECTRICAL", "ELECTRICIAN", "PLUMB", "CARPENTER", "REPAIR", "HARDWARE"),
        rule("Home & Maintenance", "Home services", "URBAN ?COMPANY", "URBANCLAP", "PEST CONTROL", "LAUNDRY", "DRY ?CLEAN"),
        rule("Home & Maintenance", "Society maintenance", "MAINTENANCE", "SOCIETY", "MYGATE", "\\bADDA\\b"),
        rule("Home & Maintenance", "Rent", "\\bRENT\\b", "NOBROKER"),
        rule("Luxury/Travel", "Flights", "INDIGO", "AIR ?INDIA", "VISTARA", "AKASA", "SPICEJET"),
        rule("Luxury/Travel", "Trains & buses", "IRCTC", "REDBUS", "ABHIBUS"),
        rule("Luxury/Travel", "Hotels", "AIRBNB", "\\bOYO\\b", "HOTEL", "RESORT", "BOOKING\\.COM", "AGODA"),
        rule("Luxury/Travel", "Holiday spends", "MAKEMYTRIP", "MAKE MY TRIP", "GOIBIBO", "CLEARTRIP", "EASEMYTRIP", "IXIGO",
            "THOMAS COOK", "AIRPORT", "DUTY FREE", "TRAVEL"),
        rule("Education", "Courses", "ACADEMY", "UDEMY", "COURSERA", "BYJU", "TUITION", "CLASSES"),
        rule("Education", "School fees", "SCHOOL", "COLLEGE", "UNIVERSITY", "VIDYA", "KINDERGARTEN", "\\bFEES?\\b"),
        rule("Education", "Books & stationery", "STATIONERY", "BOOK ?STORE", "BOOK DEPOT"),
        rule("Personal care", "Salon & grooming", "SALON", "BARBER", "\\bLOOKS\\b", "NATURALS"),
        rule("Personal care", "Spa", "\\bSPA\\b"),
        rule("Personal care", "Cosmetics", "NYKAA", "PURPLLE", "MAMAEARTH"),
        rule("Household help", "Cash withdrawal", "\\bATM\\b", "CASH WITHDRAWAL", "CASH WDL"),
        rule("Household help", "Maid", "\\bMAID\\b"),
        rule("Household help", "Cook", "\\bCOOK\\b"),
        rule("Household help", "Driver", "\\bDRIVER\\b"),
        rule("Investments", "NPS", "\\bNPS\\b", "PROTEAN"),
        rule("Investments", "PPF", "\\bPPF\\b"),
        rule("Investments", "Stocks", "ZERODHA", "UPSTOX"),
        rule("Investments", "Mutual fund SIP", "MUTUAL ?FUND", "\\bMF\\b", "\\bBSE\\b", "\\bICCL\\b", "INDIAN CLEARING",
            "NSE CLEARING", "\\bCAMS\\b", "KFIN", "GROWW", "\\bCOIN\\b", "\\bSIP\\b", "AMC\\b"),
        rule("Loans & EMI", "Home loan EMI", "HOME ?LN", "HOME ?LOAN"),
        rule("Loans & EMI", "Other", "\\bLOAN\\b", "\\bEMI\\b", "LOAN ?A/?C", "BAJAJ FIN"),
        rule("Fees & Taxes", "Card fees & late fees", "LATE FEE", "ANNUAL FEE", "FINANCE CHARGE"),
        rule("Fees & Taxes", "Income tax", "INCOME TAX", "\\bTDS\\b"),
        rule("Fees & Taxes", "Property tax", "PROPERTY TAX"),
        rule("Fees & Taxes", "Fines", "CHALLAN"),
        rule("People & Giving", "Donations & religious", "TEMPLE", "MANDIR", "GURUDWARA", "CHURCH", "DONATION", "FLOWER"),
    )

    /**
     * Payees that are credit card bill payments: the money moves from a bank account to the user's own
     * card, so it is a transfer, never a spend (the card purchases are the spends).
     */
    private val cardPayment = Regex(
        "\\bCRED\\b|CRED ?CLUB|CREDCLUB|DREAMPLUG|SAVE ?SAGE|CREDIT ?CARD|\\bCC ?(BILL|PAYMENT|PMT)\\b|CARD ?BILL|" +
            "CARD ?PAYMENT|AMERICAN EXPRESS|\\bAMEX\\b|SBI ?CARDS?\\b|SBICARD|BOBCARD|BOB ?FINANCIAL|" +
            "ICICI ?CARD|HDFC ?CARD|AXIS ?CARD|INDUSIND ?CARD|IDFC ?FIRST ?CARD|AU ?CARD|" +
            "BILLDESK.*CARD|CARD.*BILLDESK",
        RegexOption.IGNORE_CASE,
    )

    /** True for a card bill payee. A bill paid through CRED names the biller ("IOCL INDANE CRED"): that is the bill, a spend. */
    fun isCardBillPayee(counterparty: String?): Boolean {
        if (counterparty == null || !cardPayment.containsMatchIn(counterparty)) return false
        val rest = counterparty.replace(Regex("\\bCRED\\b", RegexOption.IGNORE_CASE), " ")
        return guess(rest)?.major != CategoryTree.BILLS
    }

    /** The payee as used in "always" rules: upper case, letters and spaces only. */
    fun payeeKey(counterparty: String?): String? =
        counterparty?.uppercase()?.replace(Regex("[^A-Z& ]"), " ")?.replace(Regex("\\s+"), " ")?.trim()
            ?.takeIf { it.length >= 2 }

    private fun guess(who: String): Guess? = keywordRules.firstOrNull { (re, _) -> re.containsMatchIn(who) }?.second

    /** Built-in keyword guess for a row, before it is placed in the user's tree. */
    fun keywordGuess(t: SmsTxn): Guess? {
        if (t.instrument == Instrument.FASTAG && t.direction == Direction.DEBIT) return Guess("Transport", "FASTag & tolls")
        if (t.channel == "ATM") return Guess("Household help", "Cash withdrawal")
        if (t.channel == "MF") return Guess("Investments", "Mutual fund SIP")
        return guess(t.counterparty ?: return null)
    }

    /** Category path from built-in keywords, placed in [tree]. */
    fun keywordCategory(t: SmsTxn, tree: CategoryTree): String? = keywordGuess(t)?.let { tree.resolve(it.major, it.minor) }

    private val upiHandle = Regex("@|\\bok(hdfc|icic|axis|sbi|ic|ax|hd|sb)\\w*\\b|\\bptye\\b|\\bpty[a-z]*\\b|\\bybl\\b|\\bibl\\b|\\baxl\\b|\\bpaytm\\b", RegexOption.IGNORE_CASE)
    private val business = Regex(
        "\\b(PVT|PRIVATE|LTD|LIMITED|LLP|STORES?|STOR|SHOP|MART|ENTERPRISES?|TRADERS?|TRADING|AGENC\\w*|SERVICES?|SOLUTIO\\w*|" +
            "INDIA|TECH\\w*|FINTECH|RETAIL|FOODS?|PHARMA\\w*|BANK|FINANCE|CAPITAL|INFO\\w*|SYSTEMS?|CENTRE|CENTER|MOTORS|" +
            "GENERAL|SONS|BROTHERS|CO|CORP\\w*|INC|PAY|NACH|ACH|ECS|UPI|IMPS|NEFT|RTGS|TRANSFER|CASH|INTEREST|CHARGES?|" +
            "PAYMENT|BILL|INDUSTRIES|GLOBAL|ONLINE|DIGITAL|VENTURES|HOLDINGS|INTERNATIONAL|LABS?|STUDIO|ASSOCIATES|GROUP)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val personName = Regex("^[A-Za-z.]+(\\s+[A-Za-z.]+){0,3}$")

    /** True when a debit looks like a UPI payment to a person rather than a shop, so the user must confirm what it was. */
    fun isPersonPayment(t: SmsTxn): Boolean {
        if (t.direction != Direction.DEBIT || t.channel == "ATM") return false
        val who = t.counterparty?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (keywordGuess(t) != null || isCardBillPayee(who)) return false
        if (upiHandle.containsMatchIn(who)) return true
        return personName.matches(who) && !business.containsMatchIn(who)
    }

    /**
     * Account jobs: a bank account that pays for exactly one category (its "Paid from") gets that
     * category for debits no keyword matched, e.g. SBM pays Luxury/Travel, HDFC pays the home loan.
     */
    fun accountDefaults(categories: List<CategoryDef>): Map<String, String> =
        categories.filter { it.paidFrom.isNotBlank() }
            .groupBy { it.paidFrom.trim().uppercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.single().path }

    fun accountDefault(t: SmsTxn, defaults: Map<String, String>): String? {
        if (t.instrument != Instrument.ACCOUNT || t.direction != Direction.DEBIT) return null
        return defaults[t.bank.uppercase()]
            ?: defaults.entries.firstOrNull { (bank, _) -> bank.length >= 3 && (t.bank.uppercase().startsWith(bank) || bank.startsWith(t.bank.uppercase())) }?.value
    }
}
