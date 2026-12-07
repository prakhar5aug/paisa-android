package app.paisa.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.SheetMerge
import app.paisa.sms.Ledger
import app.paisa.sms.SmsStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.URLDecoder

/** The app writing to its own sheet through the Sheets API, against a small in-memory stand-in for Google. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class GoogleSheetSyncTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    /** Tabs as grids of cells, like a spreadsheet. */
    private class FakeGoogle : SheetsApi.Http {
        val tabs = LinkedHashMap<String, MutableList<MutableList<Any?>>>()
        val shared = ArrayList<String>()
        var title = ""

        override fun call(method: String, url: String, token: String, body: String?): String {
            assertEquals("tok", token)
            val path = url.substringBefore('?')
            return when {
                path.endsWith("/permissions") -> { shared += JSONObject(body!!).getString("emailAddress"); "{}" }
                method == "POST" && path == "https://sheets.googleapis.com/v4/spreadsheets" -> {
                    val b = JSONObject(body!!)
                    title = b.getJSONObject("properties").getString("title")
                    val sheets = b.getJSONArray("sheets")
                    for (i in 0 until sheets.length()) {
                        val s = sheets.getJSONObject(i)
                        val rows = s.getJSONArray("data").getJSONObject(0).getJSONArray("rowData")
                        tabs[s.getJSONObject("properties").getString("title")] = (0 until rows.length()).map { r ->
                            val v = rows.getJSONObject(r).getJSONArray("values")
                            (0 until v.length()).map { v.getJSONObject(it).getJSONObject("userEnteredValue").getString("stringValue") as Any? }.toMutableList()
                        }.toMutableList()
                    }
                    """{"spreadsheetId":"sheet1","spreadsheetUrl":"https://docs.google.com/spreadsheets/d/sheet1/edit"}"""
                }
                method == "GET" && path.endsWith("/sheet1") -> {
                    val a = JSONArray()
                    tabs.keys.forEachIndexed { i, t -> a.put(JSONObject().put("properties", JSONObject().put("sheetId", i).put("title", t))) }
                    JSONObject().put("sheets", a).toString()
                }
                method == "GET" && "/values/" in path -> {
                    val grid = tabs[tab(path.substringAfter("/values/"))].orEmpty()
                    JSONObject().put("values", JSONArray().apply { grid.forEach { put(JSONArray(it.map { c -> c ?: "" })) } }).toString()
                }
                path.endsWith("values:batchUpdate") -> {
                    val data = JSONObject(body!!).getJSONArray("data")
                    for (i in 0 until data.length()) {
                        val d = data.getJSONObject(i)
                        val range = d.getString("range")
                        val grid = tabs.getValue(range.substringBefore("!").trim('\''))
                        var row = range.substringAfter("!A").toInt() - 1
                        val vals = d.getJSONArray("values")
                        for (r in 0 until vals.length()) {
                            val line = vals.getJSONArray(r)
                            while (grid.size <= row) grid += mutableListOf<Any?>()
                            grid[row] = (0 until line.length()).map { line.get(it).let { v -> if (v == "") null else v } }.toMutableList()
                            row++
                        }
                    }
                    "{}"
                }
                path.endsWith(":clear") -> { tabs.getValue(tab(path.substringAfter("/values/").removeSuffix(":clear"))).clear(); "{}" }
                path.endsWith(":batchUpdate") -> {
                    val reqs = JSONObject(body!!).getJSONArray("requests")
                    for (i in 0 until reqs.length()) {
                        val r = reqs.getJSONObject(i)
                        r.optJSONObject("addSheet")?.let { tabs[it.getJSONObject("properties").getString("title")] = mutableListOf() }
                        r.optJSONObject("deleteDimension")?.let {
                            val rng = it.getJSONObject("range")
                            tabs.values.toList()[rng.getInt("sheetId")].removeAt(rng.getInt("startIndex"))
                        }
                    }
                    "{}"
                }
                else -> error("unexpected $method $url")
            }
        }

        private fun tab(enc: String) = URLDecoder.decode(enc, "UTF-8").trim('\'')
    }

    @Before fun fresh() = PaisaDb.resetForTests()

    @Test fun makesTheSheetSyncsAndTakesBackEdits() {
        val store = SmsStore.get(ctx)
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", 1L)
        store.insert("CP-EQUTAS-S", "INR 4,491.00 debited from Equitas-4444 via UPI -Ref:600000000021 to CRED Club on 13-10-26.Bal INR 7,031.19.Not U?SMS BLOCK UPI to 7045030000", 2L)
        PlanStore.get(ctx).setSetting(PlanStore.OWNER, "Asha")
        val google = FakeGoogle()
        val api = SheetsApi("tok", google)

        val first = SheetSyncClient.createSheet(ctx, "tok", "asha@example.com", api)
        assertEquals("Amanat (Asha)", google.title)
        assertEquals(listOf("Spends", "Categories", "Setup", "Accounts", "Loans", "Policies"), google.tabs.keys.toList())
        assertEquals(2, first.added)
        val spends = google.tabs.getValue("Spends")
        assertEquals(SheetMerge.HEADERS, spends[0])
        assertEquals(3, spends.size)
        assertTrue(google.tabs.getValue("Categories").size > 50)
        assertEquals("asha@example.com", PlanStore.get(ctx).setting(PlanStore.GOOGLE_EMAIL))
        assertTrue(SheetSyncClient.usesGoogle(ctx))

        // Nothing changed: nothing is written again.
        assertEquals(0, SheetSyncClient.runGoogle(ctx, "tok", api).let { it.added + it.updated })

        // A category typed in the sheet comes back to the phone.
        val head = spends[0]
        val swiggy = spends.first { it.getOrNull(head.indexOf("Description")) == "Swiggy" }
        swiggy[head.indexOf("Category")] = "Quick commerce"
        swiggy[head.indexOf("Major")] = "Groceries"
        val r = SheetSyncClient.runGoogle(ctx, "tok", api)
        assertEquals(1, r.fromSheet)
        assertEquals("Groceries › Quick commerce", Ledger.build(ctx).rows.first { it.txn.counterparty == "Swiggy" }.c.category)

        // A later sync date takes older rows this phone sent out of the sheet; an earlier one brings them back.
        PlanStore.get(ctx).setSetting(PlanStore.SYNC_FROM, "2026-10-10")
        assertEquals(1, SheetSyncClient.runGoogle(ctx, "tok", api).removed)
        assertEquals(listOf("CRED Club"), spends.drop(1).map { it[head.indexOf("Description")] })
        PlanStore.get(ctx).clearSetting(PlanStore.SYNC_FROM)
        assertEquals(1, SheetSyncClient.runGoogle(ctx, "tok", api).added)
        assertEquals(3, spends.size)

        SheetSyncClient.share(ctx, "tok", "partner@example.com", api)
        assertEquals(listOf("partner@example.com"), google.shared)
        assertEquals("partner@example.com", PlanStore.get(ctx).setting(PlanStore.SHARED_WITH))
    }

    @Test fun googleErrorsReadPlainly() {
        assertTrue(SheetSyncClient.googleMessage(SheetsApi.ApiError(404, "Requested entity was not found.")).contains("wasn't found"))
        assertTrue(SheetSyncClient.googleMessage(SheetsApi.ApiError(403, "Google Sheets API has not been used in project 1")).contains("Google Cloud"))
    }
}
