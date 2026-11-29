package app.paisa.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.paisa.budget.BudgetLine
import app.paisa.budget.LineKind
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.budget.YearlyBill
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** The user's own plan and choices: row notes, payee rules, budget lines, yearly bills, settings. */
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

    // ---------- budget lines ----------

    fun lines(): List<BudgetLine> =
        db.query("SELECT category, monthly_paise, paid_from, kind FROM budget_line ORDER BY position, rowid").use { c ->
            buildList {
                while (c.moveToNext()) add(BudgetLine(c.getString(0), c.getLong(1), c.getString(2), LineKind.parse(c.getString(3))))
            }
        }

    /** Adds or replaces a line. [oldName] renames an existing line and moves its row notes and rules too. */
    fun saveLine(line: BudgetLine, oldName: String? = null) {
        db.beginTransaction()
        try {
            val position = db.query("SELECT COALESCE(MAX(position), 0) + 1 FROM budget_line").use { it.moveToFirst(); it.getInt(0) }
            val keep = (oldName ?: line.category).let { n ->
                db.query("SELECT position FROM budget_line WHERE category = ?", arrayOf(n)).use { if (it.moveToFirst()) it.getInt(0) else null }
            }
            if (oldName != null && oldName != line.category) {
                db.delete("budget_line", "category = ?", arrayOf(oldName))
                db.update("txn_note", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply { put("category", line.category) }, "category = ?", arrayOf(oldName))
                db.update("category_rule", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply { put("category", line.category) }, "category = ?", arrayOf(oldName))
            }
            db.insert("budget_line", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                put("category", line.category.trim())
                put("monthly_paise", line.monthlyPaise)
                put("paid_from", line.paidFrom.trim())
                put("kind", line.kind.label)
                put("position", keep ?: position)
            })
            if (setting(CARRY_FROM) == null) setSetting(CARRY_FROM, YearMonth.now().toString())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteLine(category: String) {
        db.delete("budget_line", "category = ?", arrayOf(category))
    }

    // ---------- yearly bills ----------

    fun bills(): List<YearlyBill> =
        db.query("SELECT id, name, annual_paise, due_month, last_paid_on, last_paid_paise FROM yearly_bill ORDER BY due_month, name").use { c ->
            buildList {
                while (c.moveToNext()) add(
                    YearlyBill(
                        id = c.getString(0),
                        name = c.getString(1),
                        annualPaise = c.getLong(2),
                        dueMonth = if (c.isNull(3)) null else c.getInt(3),
                        lastPaidOn = if (c.isNull(4)) null else runCatching { LocalDate.parse(c.getString(4)) }.getOrNull(),
                        lastPaidPaise = if (c.isNull(5)) null else c.getLong(5),
                    ),
                )
            }
        }

    fun saveBill(bill: YearlyBill) {
        db.insert("yearly_bill", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("id", bill.id)
            put("name", bill.name.trim())
            put("annual_paise", bill.annualPaise)
            put("due_month", bill.dueMonth)
            put("last_paid_on", bill.lastPaidOn?.toString())
            put("last_paid_paise", bill.lastPaidPaise)
        })
    }

    fun deleteBill(id: String) {
        db.delete("yearly_bill", "id = ?", arrayOf(id))
    }

    fun newBillId(): String = UUID.randomUUID().toString().take(8)

    // ---------- settings ----------

    fun setting(key: String): String? =
        db.query("SELECT value FROM setting WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun setSetting(key: String, value: String) {
        db.insert("setting", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply { put("key", key); put("value", value) })
    }

    /** Month from which unspent budget carries forward; set when the first budget line is saved. */
    fun carryFrom(): YearMonth = setting(CARRY_FROM)?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.now()

    /** Signal sensitivity: 1.6 relaxed, 1 normal, 0.6 strict (same as the web dashboard). */
    fun sensitivity(): Double = setting(SENSITIVITY)?.toDoubleOrNull() ?: 1.0

    companion object {
        const val CARRY_FROM = "carry_from"
        const val SENSITIVITY = "sensitivity"

        fun get(context: Context): PlanStore = PlanStore(PaisaDb.get(context))
    }
}
