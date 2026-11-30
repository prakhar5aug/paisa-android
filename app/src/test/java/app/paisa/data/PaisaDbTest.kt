package app.paisa.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.CategoryDef
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PaisaDbTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun fresh() = PaisaDb.resetForTests()

    @Test fun keptSmsFromTheOldPlainDatabaseMoveAcross() {
        val old = ctx.getDatabasePath(PaisaDb.LEGACY_NAME).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(old, null).use { db ->
            db.execSQL(
                "CREATE TABLE sms_raw (raw_id TEXT PRIMARY KEY, sms_id INTEGER, sender TEXT NOT NULL, body TEXT NOT NULL, " +
                    "received_at INTEGER NOT NULL, parsed TEXT NOT NULL DEFAULT 'needs_review', UNIQUE(sender, body, received_at))",
            )
            db.insert("sms_raw", null, ContentValues().apply {
                put("raw_id", "r1"); put("sms_id", 42L); put("sender", "AD-HDFCBK-S")
                put("body", "Spent Rs.1 On HDFC Bank Card 4321 At X On 2026-10-04"); put("received_at", 1L); put("parsed", "yes")
            })
        }
        val rows = SmsStore.get(ctx).all()
        assertEquals(1, rows.size)
        assertEquals("r1", rows[0].rawId)
        assertEquals(42L, rows[0].smsId)
        assertFalse(old.exists())
    }

    @Test fun categoriesNotesRulesAndSyncStateRoundTrip() {
        val p = PlanStore.get(ctx)
        p.setCategories(listOf(CategoryDef("Food", "Equitas"), CategoryDef("MF", "SBI")))
        assertEquals(listOf(CategoryDef("Food", "Equitas"), CategoryDef("MF", "SBI")), p.categories())
        p.setCategories(emptyList())
        assertEquals(2, p.categories().size)
        p.setNote("k1", RowNote("Food", RowOverride.SPEND))
        p.setRule("SWIGGY", "Food")
        assertEquals(RowNote("Food", RowOverride.SPEND), p.notes()["k1"])
        assertEquals("Food", p.rules()["SWIGGY"])
        p.applySync(mapOf("k2" to RowNote(null, RowOverride.TRANSFER)), mapOf("k1" to "Food", "k3" to "MF"), listOf("k3"))
        assertEquals(mapOf("k1" to "Food"), p.synced())
        assertEquals(RowNote(null, RowOverride.TRANSFER), p.notes()["k2"])
        assertEquals(p.syncKey(), p.syncKey())
    }

    @Test fun budgetLinesFromVersion019BecomeCategories() {
        val f = ctx.getDatabasePath(PaisaDb.NAME).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sms_raw (raw_id TEXT PRIMARY KEY, sms_id INTEGER, sender TEXT NOT NULL, body TEXT NOT NULL, received_at INTEGER NOT NULL, parsed TEXT NOT NULL DEFAULT 'needs_review', UNIQUE(sender, body, received_at))")
            db.execSQL("CREATE TABLE txn_note (dedupe_key TEXT PRIMARY KEY, category TEXT, override TEXT)")
            db.execSQL("CREATE TABLE category_rule (payee TEXT PRIMARY KEY, category TEXT NOT NULL)")
            db.execSQL("CREATE TABLE budget_line (category TEXT PRIMARY KEY, monthly_paise INTEGER NOT NULL, paid_from TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL DEFAULT 'Expense', position INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE yearly_bill (id TEXT PRIMARY KEY, name TEXT NOT NULL, annual_paise INTEGER NOT NULL, due_month INTEGER, last_paid_on TEXT, last_paid_paise INTEGER)")
            db.execSQL("CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("INSERT INTO budget_line VALUES ('Luxury/Travel', 2500000, 'SBM', 'Expense', 1)")
            db.version = 1
        }
        assertEquals(listOf(CategoryDef("Luxury/Travel", "SBM")), PlanStore.get(ctx).categories())
    }

    @Test fun categoriesFromVersion0112GainAMajorColumn() {
        val f = ctx.getDatabasePath(PaisaDb.NAME).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sms_raw (raw_id TEXT PRIMARY KEY, sms_id INTEGER, sender TEXT NOT NULL, body TEXT NOT NULL, received_at INTEGER NOT NULL, parsed TEXT NOT NULL DEFAULT 'needs_review', UNIQUE(sender, body, received_at))")
            db.execSQL("CREATE TABLE category (name TEXT PRIMARY KEY, paid_from TEXT NOT NULL DEFAULT '', position INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("INSERT INTO category VALUES ('Loan', 'HDFC', 0)")
            db.version = 3
        }
        val p = PlanStore.get(ctx)
        assertEquals(listOf(CategoryDef("Loan", "HDFC")), p.categories())
        // Minors may repeat across majors ("Other").
        p.setCategories(listOf(CategoryDef("Other", "", "Food"), CategoryDef("Other", "HDFC", "Loans & EMI")))
        assertEquals(2, p.categories().size)
    }
}
