package app.paisa.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.CategoryDef
import app.paisa.budget.RowNote
import app.paisa.budget.RowOverride
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun fresh() = PaisaDb.resetForTests()

    @Test fun everythingComesBackAndReplacesWhatWasThere() {
        val p = PlanStore.real(ctx)
        val sms = SmsStore.real(ctx)
        sms.insert("AD-HDFCBK-S", "Spent Rs.250 On HDFC Bank Card 4321 At SWIGGY On 2026-12-01", 1_000L, 7L)
        p.setCategories(listOf(CategoryDef("Food", "Equitas", "Needs")))
        p.setRule("SWIGGY", "Food")
        p.setNote("k1", RowNote("Food", RowOverride.SPEND))
        p.setSetting(PlanStore.OWNER, "Asha")
        val file = Backup.export(PaisaDb.real(ctx).db, "secret1".toCharArray())

        // Later changes on the phone are replaced by the backup.
        p.setRule("SWIGGY", null)
        p.setRule("UBER", "Travel")
        p.setSetting(PlanStore.OWNER, "Someone else")
        sms.insert("AD-ICICIB-S", "Rs 99 debited", 2_000L, 8L)

        val restored = Backup.import(PaisaDb.real(ctx).db, file, "secret1".toCharArray())
        assertEquals(1, restored)
        assertEquals(1, sms.count())
        assertEquals(mapOf("SWIGGY" to "Food"), p.rules())
        assertEquals(RowNote("Food", RowOverride.SPEND), p.notes()["k1"])
        assertEquals("Asha", p.owner())
        assertEquals(listOf(CategoryDef("Food", "Equitas", "Needs")), p.categories())
    }

    @Test fun wrongPasswordChangesNothing() {
        val p = PlanStore.real(ctx)
        p.setRule("SWIGGY", "Food")
        val file = Backup.export(PaisaDb.real(ctx).db, "secret1".toCharArray())
        p.setRule("SWIGGY", null)
        try {
            Backup.import(PaisaDb.real(ctx).db, file, "wrong-one".toCharArray())
            fail("expected BackupError")
        } catch (e: Backup.BackupError) {
            assertTrue(e.message!!.contains("password"))
        }
        assertNull(p.rules()["SWIGGY"])
    }

    @Test fun otherFilesAreRefused() {
        try {
            Backup.import(PaisaDb.real(ctx).db, "hello".toByteArray(), "x".toCharArray())
            fail("expected BackupError")
        } catch (e: Backup.BackupError) {
            assertTrue(e.message!!.contains("isn't"))
        }
    }
}
