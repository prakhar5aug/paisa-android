package app.paisa.data

import android.content.Context
import app.paisa.budget.CategoryTree
import app.paisa.budget.SheetMerge
import app.paisa.budget.SheetSync
import app.paisa.sms.Ledger
import java.math.BigDecimal
import java.time.Instant

/**
 * Personal Sheet sync (optional): after the user signs in with Google, the app makes their own sheet and
 * writes to it with the Sheets API. Rows go to the Spends tab; categories changed in the Sheet come back,
 * and so does the list in the Categories tab. Nothing passes through any other server.
 */
object SheetSyncClient {

    data class Result(val added: Int, val updated: Int, val removed: Int, val fromSheet: Int, val categories: Int)

    class SyncError(message: String) : Exception(message)

    /** True when Personal Sheet sync is on: the user signed in with Google and the app made their sheet. */
    fun usesGoogle(context: Context): Boolean = !PlanStore.get(context).setting(PlanStore.SHEET_ID).isNullOrBlank()

    private fun notInSample(context: Context) {
        if (SampleMode.isOn(context)) throw SyncError("Sync is off while sample data is shown. Tap Exit at the top to go back to your own data.")
    }

    // ---------- signed in with Google: the app writes to its own sheet ----------

    /** Tabs of a new sheet, matching what the web dashboard reads. */
    private val NEW_SHEET_TABS = listOf(
        "Setup" to listOf("Account", "Name", "Owner", "Type", "Card limit", "Balance"),
        "Accounts" to listOf("Owner", "Account", "Type", "Purpose", "Balance", "As of", "Source", "Monthly contribution"),
        "Loans" to listOf("Owner", "Loan", "Outstanding", "EMI", "Rate %", "End date", "Original amount", "As of"),
        "Policies" to listOf("Policy", "Annual premium", "Due month", "Last paid on", "Last paid amount", "Owner"),
    )

    /**
     * Makes the user's own Paisa sheet in their Drive (Spends, Categories with the starter list, and the
     * tabs the dashboard reads), remembers it, and sends the first rows.
     */
    fun createSheet(context: Context, token: String, email: String?, api: SheetsApi = SheetsApi(token)): Result {
        notInSample(context)
        val plan = PlanStore.get(context)
        val owner = plan.owner()
        val cats = CategoryTree.seed(plan.categories())
        val tabs = listOf(
            SheetMerge.SPENDS to listOf(SheetMerge.HEADERS),
            SheetMerge.CATEGORIES to listOf(SheetMerge.CATEGORY_HEADERS) + cats.map { listOf(it.name, it.major, it.paidFrom) },
        ) + NEW_SHEET_TABS.map { (name, head) -> name to listOf(head) }
        val made = try {
            api.create(if (owner.isBlank()) "Amanat" else "Amanat ($owner)", tabs)
        } catch (e: SheetsApi.ApiError) {
            throw SyncError(googleMessage(e))
        }
        plan.setSetting(PlanStore.SHEET_ID, made.id)
        plan.setSetting(PlanStore.SHEET_URL, made.url)
        if (!email.isNullOrBlank()) plan.setSetting(PlanStore.GOOGLE_EMAIL, email)
        plan.setCategories(cats)
        plan.clearSyncState()
        return runGoogle(context, token, api)
    }

    /** Sync straight to the user's own sheet with the Sheets API. */
    fun runGoogle(context: Context, token: String, api: SheetsApi = SheetsApi(token)): Result {
        notInSample(context)
        val plan = PlanStore.get(context)
        val id = plan.setting(PlanStore.SHEET_ID)?.takeIf { it.isNotBlank() } ?: throw SyncError("Sign in with Google in Settings first.")
        try {
            val snap = Ledger.build(context)
            val classified = snap.rows.map { it.c }
            val out = SheetSync.outgoing(classified, plan.synced(), plan.syncFrom(), snap.owed, snap.holdings, snap.passLinks)
            val owner = plan.owner()
            fun money(p: Long?) = p?.let { BigDecimal.valueOf(it).movePointLeft(2) }
            val rows = out.rows.map { r ->
                SheetMerge.Row(
                    key = r.key, date = r.date, account = r.account, description = r.description,
                    amount = money(r.amountPaise)!!, category = r.category, minor = r.minor, major = r.major,
                    confirmed = r.confirmed, full = money(r.fullPaise) ?: "", person = r.person,
                    owed = if (r.owedPaise > 0) money(r.owedPaise)!! else if (r.fullPaise != null && r.person.isNotEmpty()) BigDecimal.ZERO else "",
                    holding = if (r.holdingPaise > 0) money(r.holdingPaise)!! else "", link = r.linkId ?: "", dir = r.direction,
                    owner = owner, bal = money(r.balancePaise) ?: "", limit = money(r.limitPaise) ?: "", prev = r.prev, pair = r.pairId ?: "",
                )
            }
            var tabs = api.tabs(id)
            if (SheetMerge.SPENDS !in tabs) { api.addTab(id, SheetMerge.SPENDS); tabs = api.tabs(id) }
            val values = api.read(id, SheetMerge.SPENDS, setOf("Date"))
            val head = values.firstOrNull()?.map { SheetMerge.text(it) }.orEmpty()
            val data = values.drop(1)
            val m = SheetMerge.merge(head, data, rows, out.remove)
            val blocks = ArrayList<Pair<Int, List<List<Any?>>>>()
            if (m.headChanged) blocks += 1 to listOf(m.head)
            m.updates.forEach { (i, line) -> blocks += (i + 2) to listOf(line) }
            if (m.appends.isNotEmpty()) blocks += (data.size + 2) to m.appends
            api.write(id, SheetMerge.SPENDS, blocks)
            api.deleteRows(id, tabs.getValue(SheetMerge.SPENDS), m.deletes.map { it + 2 })

            val seed = if (snap.categories.none { it.major.isNotBlank() }) CategoryTree.seed(snap.categories) else null
            val catTab = if (SheetMerge.CATEGORIES in tabs) api.read(id, SheetMerge.CATEGORIES) else null
            val c = SheetMerge.categories(catTab, seed, m.head, data)
            if (c.seedWanted) {
                if (SheetMerge.CATEGORIES !in tabs) api.addTab(id, SheetMerge.CATEGORIES)
                api.replace(id, SheetMerge.CATEGORIES, listOf(SheetMerge.CATEGORY_HEADERS) + c.list.map { listOf(it.name, it.major, it.paidFrom) })
            }
            val notes = SheetSync.incoming(m.changed, classified, snap.notes)
            val sent = out.rows.associate { it.key to (m.changed[it.key] ?: it.category) }
            plan.applySync(notes, sent, out.remove)
            plan.setCategories(c.list)
            plan.setSetting(PlanStore.LAST_SYNC, Instant.now().toString())
            return Result(m.added, m.updated, m.removed, notes.size, c.list.size)
        } catch (e: SheetsApi.ApiError) {
            throw SyncError(googleMessage(e))
        } catch (e: java.io.IOException) {
            throw SyncError("Couldn't reach Google. Check the internet connection and try again.")
        }
    }

    /** Shares the user's sheet with a household member, view only. */
    fun share(context: Context, token: String, email: String, api: SheetsApi = SheetsApi(token)) {
        val plan = PlanStore.get(context)
        val id = plan.setting(PlanStore.SHEET_ID) ?: throw SyncError("Sign in with Google first.")
        try {
            api.shareView(id, email.trim())
        } catch (e: SheetsApi.ApiError) {
            throw SyncError(googleMessage(e))
        }
        val list = (plan.setting(PlanStore.SHARED_WITH).orEmpty().lines() + email.trim()).filter { it.isNotBlank() }.distinct()
        plan.setSetting(PlanStore.SHARED_WITH, list.joinToString("\n"))
    }

    internal fun googleMessage(e: SheetsApi.ApiError): String = when {
        e.code == 401 -> "Google sign-in expired. Tap Sync again to sign in."
        e.code == 404 -> "Your Amanat sheet wasn't found. If it was deleted, sign out in Settings and sign in again to make a new one."
        e.code == 403 && e.message.orEmpty().contains("has not been used", true) ->
            "Google Sheets or Drive isn't turned on for this app yet (Google Cloud setup)."
        e.code == 403 -> "Google said no: ${e.message}"
        e.code == 400 && e.message.orEmpty().contains("valid email", true) -> "That email address doesn't look right."
        else -> "Google said: ${e.message}"
    }
}
