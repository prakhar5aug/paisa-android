package app.paisa.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.CategoryDef
import app.paisa.budget.RowOverride
import app.paisa.sms.Ledger
import app.paisa.sms.SmsStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SheetSyncClientTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()
    private val url = "https://script.google.com/macros/s/x/exec"

    @Before fun fresh() = PaisaDb.resetForTests()

    @Test fun sendsRowsAndTakesBackSheetEdits() {
        val store = SmsStore.get(ctx)
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", 1L)
        store.insert("CP-EQUTAS-S", "INR 4,491.00 debited from Equitas-4444 via UPI -Ref:600000000021 to CRED Club on 13-10-26.Bal INR 7,031.19.Not U?SMS BLOCK UPI to 7045030000", 2L)
        PlanStore.get(ctx).setSetting(PlanStore.SYNC_URL, url)
        PlanStore.get(ctx).setSetting(PlanStore.OWNER, "Prakhar")
        val key = PlanStore.get(ctx).syncKey()
        val swiggyKey = Ledger.build(ctx).rows.first { it.txn.counterparty == "Swiggy" }.key

        var sent: JSONObject? = null
        val r = SheetSyncClient.run(ctx) { u, body ->
            assertEquals(url, u)
            sent = JSONObject(body)
            """{"ok":true,"added":2,"updated":0,"removed":0,"changed":{"$swiggyKey":"Groceries › Quick commerce"},
               "categories":[{"name":"Quick commerce","major":"Groceries","paidFrom":"Equitas"},{"name":"Food delivery","major":"Food","paidFrom":""}]}"""
        }
        val req = sent!!
        assertEquals(key, req.getString("key"))
        val rows = req.getJSONArray("rows")
        assertEquals(2, rows.length())
        val byDesc = (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.getString("description") }
        assertEquals("Food › Food delivery", byDesc.getValue("Swiggy").getString("category"))
        assertEquals("Food", byDesc.getValue("Swiggy").getString("major"))
        assertEquals("Food delivery", byDesc.getValue("Swiggy").getString("minor"))
        assertEquals(true, byDesc.getValue("Swiggy").getBoolean("confirmed"))
        assertEquals("Transfer", byDesc.getValue("CRED Club").getString("major"))
        assertEquals("Prakhar", byDesc.getValue("Swiggy").getString("owner"))
        assertEquals("Debit", byDesc.getValue("Swiggy").getString("dir"))
        assertEquals(7031.19, byDesc.getValue("CRED Club").getDouble("bal"), 0.0)
        assertEquals("", byDesc.getValue("Swiggy").getString("bal"))
        // No categories with majors yet: the starter tree goes along for the Categories tab.
        val seed = req.getJSONArray("seed")
        assertEquals(19, (0 until seed.length()).map { seed.getJSONObject(it).getString("major") }.distinct().size)
        assertEquals(378.0, byDesc.getValue("Swiggy").getDouble("amount"), 0.0)
        assertEquals("Transfer", byDesc.getValue("CRED Club").getString("category"))
        assertTrue(byDesc.getValue("Swiggy").isNull("prev"))

        assertEquals(2, r.added)
        assertEquals(1, r.fromSheet)
        val p = PlanStore.get(ctx)
        assertEquals(listOf(CategoryDef("Quick commerce", "Equitas", "Groceries"), CategoryDef("Food delivery", "", "Food")), p.categories())
        assertEquals("Groceries › Quick commerce", p.synced()[swiggyKey])
        assertEquals("Groceries › Quick commerce", Ledger.build(ctx).rows.first { it.key == swiggyKey }.c.category)

        // Next sync sends what the sheet holds as the previous value.
        SheetSyncClient.run(ctx) { _, body ->
            val again = JSONObject(body).getJSONArray("rows")
            val sw = (0 until again.length()).map { again.getJSONObject(it) }.first { it.getString("k") == swiggyKey }
            assertEquals("Groceries › Quick commerce", sw.getString("prev"))
            assertTrue(!JSONObject(body).has("seed"))
            """{"ok":true,"added":0,"updated":0,"removed":0,"changed":{},"categories":[]}"""
        }
        assertEquals(2, p.categories().size)
    }

    @Test fun startAgainRemovesPhoneRowsThenResendsFromStartDate() {
        val store = SmsStore.get(ctx)
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", 1L)
        store.insert("AD-HDFCBK-S", "Spent Rs.215 On HDFC Bank Card 4321 At Zepto On 2026-11-04:20:57:43.Not You?", 2L)
        val p = PlanStore.get(ctx)
        p.setSetting(PlanStore.SYNC_URL, url)
        val ok = """{"ok":true,"added":0,"updated":0,"removed":0,"changed":{},"categories":[]}"""
        SheetSyncClient.run(ctx) { _, _ -> ok }
        assertEquals(2, p.synced().size)

        p.setSetting(PlanStore.SYNC_FROM, "2026-11-01")
        val calls = ArrayList<JSONObject>()
        SheetSyncClient.startAgain(ctx) { _, body -> calls += JSONObject(body); ok }
        assertEquals(2, calls.size)
        assertEquals(2, calls[0].getJSONArray("remove").length())
        assertEquals(0, calls[0].getJSONArray("rows").length())
        val rows = calls[1].getJSONArray("rows")
        assertEquals(1, rows.length())
        assertEquals("Zepto", rows.getJSONObject(0).getString("description"))
        assertTrue(rows.getJSONObject(0).isNull("prev"))
        assertEquals(1, p.synced().size)
    }

    @Test fun unchangedRowsAreNotSentAgain() {
        val store = SmsStore.get(ctx)
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", 1L)
        store.insert("AD-HDFCBK-S", "Spent Rs.215 On HDFC Bank Card 4321 At Zepto On 2026-11-04:20:57:43.Not You?", 2L)
        PlanStore.get(ctx).setSetting(PlanStore.SYNC_URL, url)
        val ok = """{"ok":true,"v":2,"added":0,"updated":0,"removed":0,"changed":{},"categories":[]}"""
        val bodies = ArrayList<JSONObject>()
        SheetSyncClient.run(ctx) { _, b -> bodies += JSONObject(b); ok }
        assertEquals(2, bodies[0].getJSONArray("rows").length())
        // Nothing changed: no rows, both keys go as known with their last category.
        SheetSyncClient.run(ctx) { _, b -> bodies += JSONObject(b); ok }
        assertEquals(0, bodies[1].getJSONArray("rows").length())
        assertEquals(2, bodies[1].getJSONObject("known").length())
        // A new SMS: only that row is sent.
        store.insert("AD-HDFCBK-S", "Spent Rs.99 On HDFC Bank Card 4321 At Blinkit On 2026-11-05:20:57:43.Not You?", 3L)
        SheetSyncClient.run(ctx) { _, b -> bodies += JSONObject(b); ok }
        assertEquals(1, bodies[2].getJSONArray("rows").length())
        assertEquals("Blinkit", bodies[2].getJSONArray("rows").getJSONObject(0).getString("description"))
    }

    @Test fun olderScriptGetsEveryRowEachTime() {
        val store = SmsStore.get(ctx)
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", 1L)
        PlanStore.get(ctx).setSetting(PlanStore.SYNC_URL, url)
        val old = """{"ok":true,"added":0,"updated":0,"removed":0,"changed":{},"categories":[]}"""
        val bodies = ArrayList<JSONObject>()
        SheetSyncClient.run(ctx) { _, b -> bodies += JSONObject(b); old }
        SheetSyncClient.run(ctx) { _, b -> bodies += JSONObject(b); old }
        assertEquals(1, bodies[1].getJSONArray("rows").length())
    }

    @Test fun wrongKeyExplainsWhatToDo() {
        PlanStore.get(ctx).setSetting(PlanStore.SYNC_URL, url)
        val e = runCatching { SheetSyncClient.run(ctx) { _, _ -> """{"ok":false,"error":"wrong key"}""" } }.exceptionOrNull()
        assertTrue(e is SheetSyncClient.SyncError)
        assertTrue(e!!.message!!.contains("Copy the script again"))
    }

    @Test fun needsALinkFirst() {
        val e = runCatching { SheetSyncClient.run(ctx) { _, _ -> "" } }.exceptionOrNull()
        assertTrue(e is SheetSyncClient.SyncError)
    }

    @Suppress("unused") private val unused = RowOverride.SPEND
}
