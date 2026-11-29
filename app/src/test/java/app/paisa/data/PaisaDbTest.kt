package app.paisa.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.BudgetLine
import app.paisa.budget.LineKind
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.budget.YearlyBill
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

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

    @Test fun planRoundTripsAndRenameMovesNotesAndRules() {
        val p = PlanStore.get(ctx)
        p.saveLine(BudgetLine("Food", 5_000_00, "Equitas"))
        p.saveLine(BudgetLine("MF", 55_000_00, "SBI", LineKind.INVESTMENT))
        p.setNote("k1", RowNote("Food", RowOverride.SPEND))
        p.setRule("SWIGGY", "Food")
        p.saveLine(BudgetLine("Eating out", 6_000_00, "Equitas"), oldName = "Food")
        assertEquals(listOf("Eating out", "MF"), p.lines().map { it.category })
        assertEquals(LineKind.INVESTMENT, p.lines()[1].kind)
        assertEquals(RowNote("Eating out", RowOverride.SPEND), p.notes()["k1"])
        assertEquals("Eating out", p.rules()["SWIGGY"])
        p.setNote("k1", RowNote())
        assertEquals(null, p.notes()["k1"])

        val bill = YearlyBill(p.newBillId(), "Car insurance", 20_000_00, 8, LocalDate.of(2026, 8, 15), 20_000_00)
        p.saveBill(bill)
        assertEquals(listOf(bill), p.bills())
        p.deleteBill(bill.id)
        assertEquals(emptyList<YearlyBill>(), p.bills())
    }
}
