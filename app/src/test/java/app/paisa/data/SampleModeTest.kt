package app.paisa.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.RowKind
import app.paisa.sms.Ledger
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SampleModeTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun fresh() {
        PaisaDb.resetForTests()
        PaisaDb.dropSample(ctx)
    }

    private val realSms = "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?"

    @Test fun sampleDataShowsAndRealDataIsUntouched() {
        SmsStore.real(ctx).insert("AD-HDFCBK-S", realSms, 1L)
        PlanStore.real(ctx).setSetting(PlanStore.OWNER, "Real person")

        SampleMode.enter(ctx, LocalDate.of(2026, 12, 18))
        assertTrue(SampleMode.isOn(ctx))
        val snap = Ledger.build(ctx)
        assertTrue(snap.rows.size > 200)
        assertTrue(snap.rows.none { it.txn.counterparty == "Swiggy" })
        assertTrue(snap.rows.any { it.c.kind == RowKind.TRANSFER })
        assertTrue(snap.owed.any { it.leftPaise > 0 })
        assertEquals(1, snap.unrecognised.size)
        assertEquals("Aarav", PlanStore.get(ctx).owner())

        // SMS arriving now still go to the real store.
        SmsStore.real(ctx).insert("AD-HDFCBK-S", realSms.replace("378", "410"), 2L)
        assertEquals(2, SmsStore.real(ctx).count())
        assertEquals("Real person", PlanStore.real(ctx).owner())

        SampleMode.exit(ctx)
        assertFalse(SampleMode.isOn(ctx))
        assertFalse(ctx.getDatabasePath(PaisaDb.SAMPLE_NAME).exists())
        val back = Ledger.build(ctx)
        assertEquals(2, back.rows.size)
        assertEquals("Real person", PlanStore.get(ctx).owner())
    }

    @Test fun syncIsOffWithSampleData() {
        PlanStore.real(ctx).setSetting(PlanStore.SHEET_ID, "sheet-1")
        val noGoogle = SheetsApi("tok", object : SheetsApi.Http {
            override fun call(method: String, url: String, token: String, body: String?): String { fail("must not call Google"); return "" }
        })
        SampleMode.enter(ctx, LocalDate.of(2026, 12, 18))
        try {
            SheetSyncClient.runGoogle(ctx, "tok", noGoogle)
            fail("expected SyncError")
        } catch (e: SheetSyncClient.SyncError) {
            assertTrue(e.message!!.contains("sample", ignoreCase = true))
        }
        SampleMode.exit(ctx)
    }
}
