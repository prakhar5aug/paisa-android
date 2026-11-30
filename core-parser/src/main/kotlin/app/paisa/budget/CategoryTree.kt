package app.paisa.budget

/**
 * Two-level categories: majors are budgeted (in the Sheet and dashboard), minors say what each row was.
 * A row's category is kept as a path, "Major › Minor". The tree comes from the Sheet's Categories tab;
 * until that has majors, the built-in tree below is used.
 */
class CategoryTree private constructor(val defs: List<CategoryDef>) {

    val majors: List<String> = defs.map { it.major }.distinctBy { it.lowercase() }

    fun minors(major: String): List<String> = defs.filter { it.major.equals(major, ignoreCase = true) }.map { it.name }

    /** The major of this tree that [name] means: the same name, or an older or renamed line ("MF" is Investments). */
    fun findMajor(name: String): String? {
        val n = name.trim()
        majors.firstOrNull { it.equals(n, ignoreCase = true) }?.let { return it }
        val builtIn = BUILT_IN.firstOrNull { it.name.equals(n, ignoreCase = true) }
            ?: BUILT_IN.firstOrNull { it.alias.containsMatchIn(n) }
            ?: return null
        return majors.firstOrNull { it.equals(builtIn.name, ignoreCase = true) }
            ?: majors.firstOrNull { builtIn.alias.containsMatchIn(it) }
    }

    /** A built-in (major, minor) placed in this tree: the user's name for the major, and "Other" for a minor it lacks. */
    fun resolve(major: String, minor: String): String {
        val m = findMajor(major) ?: return path(major, minor)
        val mi = minors(m).firstOrNull { it.equals(minor, ignoreCase = true) } ?: OTHER
        return path(m, mi)
    }

    private fun uniqueMinor(minor: String): String? =
        defs.filter { it.name.equals(minor.trim(), ignoreCase = true) }.takeIf { it.size == 1 }?.single()?.path

    /**
     * A category as typed or saved earlier, as a path in this tree. "Food" alone becomes the built-in
     * guess when that is in Food ([guess]), else "Food › Other"; "Fuel" becomes "Transport › Fuel";
     * the old "Utility & Fuel" goes to Bills & Utilities or Transport. Unknown names are kept as given.
     */
    fun normalise(raw: String?, guess: String? = null): String? {
        val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (SEP.trim() in v) {
            val ma = major(v)
            val mi = minor(v)
            val m = findMajor(ma) ?: return uniqueMinor(mi) ?: v
            minors(m).firstOrNull { it.equals(mi, ignoreCase = true) }?.let { return path(m, it) }
            return uniqueMinor(mi) ?: path(m, mi)
        }
        if (LEGACY_UTILITY.containsMatchIn(v)) {
            val g = guess?.let { major(it) }
            if (guess != null && (g == findMajor(BILLS) || g == findMajor(TRANSPORT))) return guess
            return resolve(BILLS, OTHER)
        }
        majors.firstOrNull { it.equals(v, ignoreCase = true) }?.let { m ->
            return if (guess != null && major(guess) == m) guess else path(m, OTHER)
        }
        uniqueMinor(v)?.let { return it }
        val m = findMajor(v) ?: return v
        return if (guess != null && major(guess) == m) guess else path(m, OTHER)
    }

    companion object {
        const val SEP = " › "
        const val OTHER = "Other"
        const val BILLS = "Bills & Utilities"
        const val TRANSPORT = "Transport"
        const val EVERYDAY_UPI = "Everyday UPI"
        private val LEGACY_UTILITY = Regex("utilit", RegexOption.IGNORE_CASE)

        fun path(major: String, minor: String): String = when {
            major.isBlank() -> minor.trim()
            minor.isBlank() || minor.trim().equals(major.trim(), ignoreCase = true) -> major.trim()
            else -> major.trim() + SEP + minor.trim()
        }

        fun major(path: String): String = path.substringBefore(SEP.trim()).trim()
        fun minor(path: String): String = if (SEP.trim() in path) path.substringAfter(SEP.trim()).trim() else ""

        internal class Major(val name: String, val alias: Regex, val minors: List<String>)

        private fun re(s: String) = Regex(s, RegexOption.IGNORE_CASE)

        /** The starter tree, written to the Sheet's Categories tab on the first sync. */
        internal val BUILT_IN: List<Major> = listOf(
            Major("Groceries", re("grocer"), listOf("Quick commerce", "Supermarket & online", "Milk & daily essentials", "Kirana & local store", "Fruits & vegetables", "Meat & fish")),
            Major("Food", re("food|dining|eating"), listOf("Food delivery", "Dining out", "Cafe & coffee", "Street food & snacks")),
            Major("Health", re("health|medic"), listOf("Medicines", "Doctor & consultation", "Hospital", "Lab tests", "Fitness & sports", "Dental & eye")),
            Major(BILLS, re("\\bbills?\\b"), listOf("Electricity", "Cooking gas", "Water", "Mobile", "Broadband & DTH")),
            Major(TRANSPORT, re("transport|commute|\\bfuel\\b|\\bcab"), listOf("Fuel", "Cab & auto", "Metro & bus", "FASTag & tolls", "Parking", "Vehicle service")),
            Major("Home & Maintenance", re("mainten|repair"), listOf("Repairs & electrician", "Appliances & service", "Society maintenance", "Home services", "Household items", "Rent")),
            Major("Loans & EMI", re("loan|\\bemi\\b"), listOf("Home loan EMI", "Car loan EMI", "Personal loan", "Card EMI & interest")),
            Major("Investments", re("\\bmf\\b|mutual|invest|\\bsip\\b"), listOf("Mutual fund SIP", "Stocks", "NPS", "PPF", "FD & RD", "Gold")),
            Major("Insurance", re("insur"), listOf("Health", "Term life", "Vehicle", "Home")),
            Major("Subscriptions", re("subscri"), listOf("Apps & software", "Streaming", "Cloud & storage", "Memberships & card fees", "News")),
            Major("Shopping", re("shopping|cloth"), listOf("Online shopping", "Clothing & footwear", "Electronics & accessories", "Home decor", "Gifts bought")),
            Major("Entertainment", re("entertain|movies|\\bott\\b"), listOf("Movies & events", "Games", "Outings & activities")),
            Major("Education", re("educat|school"), listOf("School fees", "Courses", "Books & stationery")),
            Major("Luxury/Travel", re("travel|luxury|holiday"), listOf("Flights", "Trains & buses", "Hotels", "Holiday spends", "Visa & forex")),
            Major("Personal care", re("personal care|groom|salon"), listOf("Salon & grooming", "Spa", "Cosmetics")),
            Major("Household help", re("cash|maid|household help"), listOf("Maid", "Cook", "Driver", "Cash withdrawal")),
            Major("People & Giving", re("giving|gifts? &|donat"), listOf("Family support", "Gifts & occasions", "Donations & religious")),
            Major("Fees & Taxes", re("fees? &|tax"), listOf("Bank charges", "Card fees & late fees", "Income tax", "Property tax", "Fines")),
            Major(EVERYDAY_UPI, re("everyday|small upi"), listOf("Tea & snacks", "Auto", "Sports share")),
        )

        /** The built-in tree as Categories tab rows; every major ends with "Other". */
        val builtInDefs: List<CategoryDef> = BUILT_IN.flatMap { m -> (m.minors + OTHER).map { CategoryDef(it, "", m.name) } }

        val builtIn: CategoryTree = CategoryTree(builtInDefs)

        /** The tree for [defs] from the Sheet, or the built-in one while the Sheet has no majors yet. */
        fun of(defs: List<CategoryDef>): CategoryTree {
            val withMajor = defs.filter { it.major.isNotBlank() && it.name.isNotBlank() }
            if (withMajor.isEmpty()) return if (defs.any { it.paidFrom.isNotBlank() }) CategoryTree(seed(defs)) else builtIn
            val others = withMajor.map { it.major }.distinctBy { it.lowercase() }
                .filter { m -> withMajor.none { it.major.equals(m, true) && it.name.equals(OTHER, true) } }
                .map { CategoryDef(OTHER, "", it) }
            return CategoryTree((withMajor + others).sortedBy { d -> withMajor.indexOfFirst { it.major.equals(d.major, true) } })
        }

        /**
         * The starter tree for a Sheet whose Categories tab has no majors yet, keeping each old line's
         * "Paid from" on its major's "Other" row (the old "Utility & Fuel" goes to Bills & Utilities).
         */
        fun seed(old: List<CategoryDef>): List<CategoryDef> {
            val paid = HashMap<String, String>()
            for (c in old) {
                if (c.paidFrom.isBlank()) continue
                val m = (if (LEGACY_UTILITY.containsMatchIn(c.name)) BILLS else builtIn.findMajor(c.name)) ?: continue
                paid.putIfAbsent(m, c.paidFrom.trim())
            }
            return builtInDefs.map { d -> if (d.name == OTHER && paid[d.major] != null) d.copy(paidFrom = paid.getValue(d.major)) else d }
        }
    }
}
