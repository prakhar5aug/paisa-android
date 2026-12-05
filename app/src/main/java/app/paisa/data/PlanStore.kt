package app.paisa.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.paisa.budget.Budget
import app.paisa.budget.CategoryDef
import app.paisa.budget.PassLink
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.budget.Settlement
import app.paisa.budget.Share
import java.util.UUID

/** The user's own choices: row notes, payee rules, categories from the Sheet, sync state, settings. */
class PlanStore private constructor(private val paisa: PaisaDb) {

    private val db get() = paisa.db

    // ---------- row notes ----------

    fun notes(): Map<String, RowNote> = db.query("SELECT dedupe_key, category, override FROM txn_note").use { c ->
        buildMap {
            while (c.moveToNext()) {
                put(c.getString(0), RowNote(
                    category = if (c.isNull(1)) null else c.getString(1),
                    override = if (c.isNull(2)) null else runCatching { RowOverride.valueOf(c.getString(2)) }.getOrNull(),
                ))
            }
        }
    }

    fun setNote(key: String, note: RowNote) {
        if (note.category == null && note.override == null) {
            db.delete("txn_note", "dedupe_key = ?", arrayOf(key))
            return
        }
        db.insert("txn_note", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("dedupe_key", key)
            put("category", note.category)
            put("override", note.override?.name)
        })
    }

    // ---------- payee rules ----------

    fun rules(): Map<String, String> = db.query("SELECT payee, category FROM category_rule ORDER BY payee").use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
    }

    fun setRule(payee: String, category: String?) {
        if (category == null) db.delete("category_rule", "payee = ?", arrayOf(payee))
        else db.insert("category_rule", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("payee", payee); put("category", category)
        })
    }

    // ---------- categories (from the Sheet) ----------

    fun categories(): List<CategoryDef> =
        db.query("SELECT name, paid_from, major FROM category ORDER BY position, rowid").use { c ->
            buildList { while (c.moveToNext()) add(CategoryDef(c.getString(0), c.getString(1), c.getString(2))) }
        }

    /** Replaces the list with what the Sheet holds now. An empty list from the Sheet keeps the old one. */
    fun setCategories(list: List<CategoryDef>) {
        if (list.isEmpty()) return
        db.beginTransaction()
        try {
            db.delete("category", null, null)
            list.distinctBy { it.major.trim().lowercase() + "|" + it.name.trim().lowercase() }.forEachIndexed { i, c ->
                db.insert("category", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                    put("name", c.name.trim()); put("major", c.major.trim()); put("paid_from", c.paidFrom.trim()); put("position", i)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- splits ----------

    fun splits(): Map<String, List<Share>> =
        db.query("SELECT dedupe_key, person, paise FROM split_share ORDER BY rowid").use { c ->
            val m = LinkedHashMap<String, MutableList<Share>>()
            while (c.moveToNext()) m.getOrPut(c.getString(0)) { ArrayList() } += Share(c.getString(1), c.getLong(2))
            m
        }

    /** Replaces a spend's split; an empty list removes it (and its repayment links). */
    fun setSplit(key: String, shares: List<Share>) {
        db.beginTransaction()
        try {
            db.delete("split_share", "dedupe_key = ?", arrayOf(key))
            shares.filter { it.person.isNotBlank() && it.paise > 0 }.distinctBy { it.person.trim().lowercase() }.forEach { s ->
                db.insert("split_share", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                    put("dedupe_key", key); put("person", s.person.trim()); put("paise", s.paise)
                })
            }
            val people = shares.map { it.person.trim() }
            db.query("SELECT credit_key, person FROM settlement WHERE debit_key = ?", arrayOf(key)).use { c ->
                val stale = ArrayList<String>()
                while (c.moveToNext()) if (c.getString(1) !in people) stale += c.getString(0)
                stale.forEach { db.delete("settlement", "credit_key = ?", arrayOf(it)) }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun settlements(): Map<String, Settlement> = db.query("SELECT credit_key, debit_key, person FROM settlement").use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), Settlement(c.getString(1), c.getString(2))) }
    }

    fun setSettlement(creditKey: String, settlement: Settlement?) {
        if (settlement == null) db.delete("settlement", "credit_key = ?", arrayOf(creditKey))
        else db.insert("settlement", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("credit_key", creditKey); put("debit_key", settlement.debitKey); put("person", settlement.person)
        })
    }

    // ---------- pass-through and closing short ----------

    fun passLinks(): List<PassLink> = db.query("SELECT credit_key, debit_key FROM pass_link ORDER BY rowid").use { c ->
        buildList { while (c.moveToNext()) add(PassLink(c.getString(0), c.getString(1))) }
    }

    fun addPassLink(link: PassLink) {
        db.insert("pass_link", SQLiteDatabase.CONFLICT_IGNORE, ContentValues().apply {
            put("credit_key", link.creditKey); put("debit_key", link.debitKey)
        })
    }

    fun writeoffs(): Map<Settlement, Long> = db.query("SELECT debit_key, person, paise FROM writeoff").use { c ->
        buildMap { while (c.moveToNext()) put(Settlement(c.getString(0), c.getString(1)), c.getLong(2)) }
    }

    /** Closes [owed] short by [paise] (the gap becomes the user's spend); null reopens it. */
    fun setWriteoff(owed: Settlement, paise: Long?) {
        if (paise == null || paise <= 0) db.delete("writeoff", "debit_key = ? AND person = ?", arrayOf(owed.debitKey, owed.person))
        else db.insert("writeoff", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("debit_key", owed.debitKey); put("person", owed.person); put("paise", paise)
        })
    }

    /**
     * Removes every link on [key]: pass-through links and the pass-through mark, repayment links, and
     * (for a spend) its split. The row goes back to automatic.
     */
    fun unlink(key: String) {
        db.beginTransaction()
        try {
            db.delete("pass_link", "credit_key = ? OR debit_key = ?", arrayOf(key, key))
            db.delete("settlement", "credit_key = ? OR debit_key = ?", arrayOf(key, key))
            db.delete("split_share", "dedupe_key = ?", arrayOf(key))
            db.delete("writeoff", "debit_key = ?", arrayOf(key))
            notes()[key]?.takeIf { it.override == RowOverride.PASS_THROUGH }?.let { setNote(key, it.copy(override = null)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- sync state ----------

    /** Category last sent to the Sheet, by dedupe key. */
    fun synced(): Map<String, String> = db.query("SELECT dedupe_key, category FROM sync_state").use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
    }

    /** Fingerprint of each row as last sent, by dedupe key (rows sent by an older script have none). */
    fun sentHashes(): Map<String, String> = db.query("SELECT dedupe_key, sent_hash FROM sync_state WHERE sent_hash IS NOT NULL").use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
    }

    /** Saves notes from the Sheet and the new sync state in one go. [hashes] holds each sent row's fingerprint (null: send it again next time). */
    fun applySync(notes: Map<String, RowNote>, sent: Map<String, String>, removed: List<String>, hashes: Map<String, String?> = emptyMap()) {
        db.beginTransaction()
        try {
            notes.forEach { (k, n) -> setNote(k, n) }
            sent.forEach { (k, v) ->
                db.insert("sync_state", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                    put("dedupe_key", k); put("category", v)
                    val h = hashes[k]
                    if (h != null) put("sent_hash", h) else putNull("sent_hash")
                })
            }
            removed.forEach { db.delete("sync_state", "dedupe_key = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- settings ----------

    fun setting(key: String): String? =
        db.query("SELECT value FROM setting WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun setSetting(key: String, value: String) {
        db.insert("setting", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply { put("key", key); put("value", value) })
    }

    /** First date sent to the Sheet, or null for everything. */
    fun syncFrom(): java.time.LocalDate? = setting(SYNC_FROM)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }

    /** UPI payments to people up to this amount are suggested as Everyday UPI (default ₹300). */
    fun smallUpiPaise(): Long = setting(SMALL_UPI)?.toLongOrNull() ?: app.paisa.budget.Classifier.DEFAULT_SMALL_UPI_PAISE

    /** Whose phone this is, sent with every row so a shared sheet can tell people apart. */
    fun owner(): String = setting(OWNER).orEmpty()

    fun clearSetting(key: String) {
        db.delete("setting", "key = ?", arrayOf(key))
    }

    /** Forgets what was sent, so the next sync starts afresh. */
    fun clearSyncState() {
        db.delete("sync_state", null, null)
    }

    /** Budgets set on the Dashboard tab, one per major. Kept only in the app. */
    fun budgets(): List<Budget> = runCatching {
        val a = org.json.JSONArray(setting(BUDGETS) ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Budget(it.getString("major"), it.getLong("paise"), it.optBoolean("yearly")) } }
    }.getOrDefault(emptyList())

    fun setBudgets(list: List<Budget>) {
        val a = org.json.JSONArray()
        list.filter { it.paise > 0 }.forEach { a.put(org.json.JSONObject().put("major", it.major).put("paise", it.paise).put("yearly", it.yearly)) }
        setSetting(BUDGETS, a.toString())
    }

    /** Secret shared with the Sheet's sync script; made once per install. */
    fun syncKey(): String = setting(SYNC_KEY) ?: UUID.randomUUID().toString().replace("-", "").also { setSetting(SYNC_KEY, it) }

    companion object {
        const val SYNC_URL = "sync_url"
        const val SYNC_KEY = "sync_key"
        const val LAST_SYNC = "last_sync"
        const val SYNC_FROM = "sync_from"
        const val SMALL_UPI = "small_upi_paise"
        const val OWNER = "owner"
        const val BUDGETS = "budgets"

        /** Set once the user's own Google Sheet was made by the app (signed in with Google). */
        const val SHEET_ID = "sheet_id"
        const val SHEET_URL = "sheet_url"
        const val GOOGLE_EMAIL = "google_email"
        /** Set when the first-run setup was finished or skipped. */
        const val SETUP_DONE = "setup_done"
        /** Emails the sheet was shared with, one per line. */
        const val SHARED_WITH = "shared_with"

        fun get(context: Context): PlanStore = PlanStore(PaisaDb.get(context))

        /** The real store, whatever the screens show. */
        fun real(context: Context): PlanStore = PlanStore(PaisaDb.real(context))

        internal fun of(db: PaisaDb): PlanStore = PlanStore(db)
    }
}
