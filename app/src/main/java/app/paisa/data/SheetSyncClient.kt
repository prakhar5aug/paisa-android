package app.paisa.data

import android.content.Context
import app.paisa.budget.CategoryDef
import app.paisa.budget.CategoryTree
import app.paisa.budget.SheetSync
import app.paisa.sms.Ledger
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * Syncs the ledger with the user's own Google Sheet through a small Apps Script web app that the user
 * adds to the sheet ([script]). Rows go to the Spends tab; categories changed in the Sheet come back,
 * and so does the list in the Categories tab. Nothing passes through any other server.
 */
object SheetSyncClient {

    data class Result(val added: Int, val updated: Int, val removed: Int, val fromSheet: Int, val categories: Int)

    class SyncError(message: String) : Exception(message)

    /**
     * Start again: removes every row this phone put in the Sheet's Spends tab, forgets what was sent,
     * then syncs afresh from the start date. Rows typed into the Sheet by hand are not touched.
     */
    fun startAgain(context: Context, post: (String, String) -> String = ::httpPost): Result {
        val plan = PlanStore.get(context)
        val url = linkOrThrow(plan)
        val synced = plan.synced().keys.sorted()
        if (synced.isNotEmpty()) {
            val body = JSONObject().apply {
                put("key", plan.syncKey()); put("rows", JSONArray()); put("remove", JSONArray(synced))
            }
            check(runCatching { JSONObject(post(url, body.toString())) }.getOrElse { throw SyncError("The sheet didn't answer properly. Check the link.") })
        }
        plan.clearSyncState()
        return run(context, post)
    }

    private fun linkOrThrow(plan: PlanStore): String {
        val url = plan.setting(PlanStore.SYNC_URL)?.trim().orEmpty()
        if (!url.startsWith("https://script.google.com/")) throw SyncError("Add your sheet's sync link in Settings first.")
        return url
    }

    private fun check(res: JSONObject) {
        if (!res.optBoolean("ok")) {
            throw SyncError(
                when (res.optString("error")) {
                    "wrong key" -> "The sheet's script has a different key. Copy the script again from Settings and redeploy it."
                    else -> "The sheet said: ${res.optString("error", "unknown error")}"
                },
            )
        }
    }

    fun run(context: Context, post: (String, String) -> String = ::httpPost): Result {
        val plan = PlanStore.get(context)
        val url = linkOrThrow(plan)
        val snap = Ledger.build(context)
        val classified = snap.rows.map { it.c }
        val out = SheetSync.outgoing(classified, plan.synced(), plan.syncFrom(), snap.owed, snap.holdings, snap.passLinks)

        val owner = plan.owner()
        val body = JSONObject().apply {
            put("key", plan.syncKey())
            put("rows", JSONArray().apply {
                out.rows.forEach { r ->
                    put(JSONObject().apply {
                        put("k", r.key)
                        put("date", r.date)
                        put("account", r.account)
                        put("description", r.description)
                        put("amount", BigDecimal.valueOf(r.amountPaise).movePointLeft(2))
                        put("category", r.category)
                        put("minor", r.minor)
                        put("major", r.major)
                        put("confirmed", r.confirmed)
                        put("full", r.fullPaise?.let { BigDecimal.valueOf(it).movePointLeft(2) } ?: "")
                        put("person", r.person)
                        put("owed", if (r.owedPaise > 0) BigDecimal.valueOf(r.owedPaise).movePointLeft(2) else if (r.fullPaise != null && r.person.isNotEmpty()) 0 else "")
                        put("holding", if (r.holdingPaise > 0) BigDecimal.valueOf(r.holdingPaise).movePointLeft(2) else "")
                        put("link", r.linkId ?: "")
                        put("dir", r.direction)
                        put("owner", owner)
                        put("bal", r.balancePaise?.let { BigDecimal.valueOf(it).movePointLeft(2) } ?: "")
                        put("limit", r.limitPaise?.let { BigDecimal.valueOf(it).movePointLeft(2) } ?: "")
                        put("prev", r.prev ?: JSONObject.NULL)
                        put("pair", r.pairId ?: "")
                    })
                }
            })
            put("remove", JSONArray(out.remove))
            // The Categories tab has no majors yet (first sync after 0.1.12): offer the starter tree.
            if (snap.categories.none { it.major.isNotBlank() }) {
                put("seed", JSONArray().apply {
                    CategoryTree.seed(snap.categories).forEach { c ->
                        put(JSONObject().apply { put("name", c.name); put("major", c.major); put("paidFrom", c.paidFrom) })
                    }
                })
            }
        }
        val res = runCatching { JSONObject(post(url, body.toString())) }
            .getOrElse { throw SyncError("The sheet didn't answer properly. Check the link, and that the script is deployed for Anyone.") }
        check(res)
        val changed = HashMap<String, String>()
        res.optJSONObject("changed")?.let { o -> o.keys().forEach { k -> changed[k] = o.optString(k) } }
        val cats = ArrayList<CategoryDef>()
        res.optJSONArray("categories")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isNotEmpty()) cats += CategoryDef(name, o.optString("paidFrom").trim(), o.optString("major").trim())
            }
        }
        val notes = SheetSync.incoming(changed, classified, snap.notes)
        val sent = out.rows.associate { it.key to (changed[it.key] ?: it.category) }
        plan.applySync(notes, sent, out.remove)
        plan.setCategories(cats)
        plan.setSetting(PlanStore.LAST_SYNC, Instant.now().toString())
        return Result(res.optInt("added"), res.optInt("updated"), res.optInt("removed"), notes.size, cats.size)
    }

    /**
     * POST to the Apps Script web app. It answers with a redirect to the result, which must be fetched
     * with GET, so redirects are followed by hand.
     */
    private fun httpPost(url: String, json: String): String {
        var c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.requestMethod = "POST"
        c.connectTimeout = 20_000
        c.readTimeout = 90_000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toByteArray()) }
        var hops = 0
        while (c.responseCode in 300..399 && hops++ < 5) {
            val next = c.getHeaderField("Location") ?: break
            c.disconnect()
            c = URL(next).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 90_000
        }
        if (c.responseCode !in 200..299) throw SyncError("The sheet answered ${c.responseCode}.")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** The Apps Script to paste into the sheet (Extensions, Apps Script), with this phone's key in it. */
    fun script(key: String): String = SCRIPT.replace("__KEY__", key)

    private val SCRIPT = """
// Paisa phone sync. Paste into Extensions > Apps Script of your Paisa Tracker data sheet,
// then Deploy > New deployment > Web app, Execute as: Me, Who has access: Anyone.
// The key below matches your phone, so only your phone can write here.
const KEY = '__KEY__';
const TAB = 'Spends';
const BASE = ['Date', 'Account', 'Description', 'Amount', 'Category'];
const EXTRA = ['Major', 'Confirmed', 'Dedupe key', 'Source', 'Transfer pair id', 'Full amount', 'Person', 'Owed to me', 'Holding', 'Link id', 'Direction', 'Owner', 'Balance after', 'Available limit'];
const SEP = ' › ';

function doGet() {
  return ContentService.createTextOutput('Paisa sync is set up. Use the Sync button in the app.');
}

// "Major › Minor" from the two columns, or just the one that is filled.
function joinCat(major, minor) {
  major = String(major || '').trim(); minor = String(minor || '').trim();
  if (!major) return minor;
  if (!minor || minor.toLowerCase() === major.toLowerCase()) return major;
  return major + SEP + minor;
}

function doPost(e) {
  const out = o => ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
  let req;
  try { req = JSON.parse(e.postData.contents); } catch (x) { return out({ ok: false, error: 'bad request' }); }
  if (req.key !== KEY) return out({ ok: false, error: 'wrong key' });
  const lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    const ss = SpreadsheetApp.getActive();
    const tz = ss.getSpreadsheetTimeZone();
    let sh = ss.getSheetByName(TAB);
    if (!sh) { sh = ss.insertSheet(TAB); sh.appendRow(BASE); }
    const head = sh.getRange(1, 1, 1, Math.max(sh.getLastColumn(), 1)).getValues()[0].map(h => String(h).trim());
    BASE.concat(EXTRA).forEach(h => {
      if (head.indexOf(h) < 0) { head.push(h); sh.getRange(1, head.length).setValue(h); }
    });
    const col = {};
    head.forEach((h, i) => { if (h && !(h in col)) col[h] = i; });
    const n = Math.max(sh.getLastRow() - 1, 0);
    const data = n ? sh.getRange(2, 1, n, head.length).getValues() : [];
    const at = {};
    data.forEach((r, i) => { const k = String(r[col['Dedupe key']] || ''); if (k) at[k] = i; });
    const fmt = v => v instanceof Date ? Utilities.formatDate(v, tz, 'yyyy-MM-dd') : String(v);
    const changed = {}, appends = [];
    let added = 0, updated = 0, removed = 0;
    (req.rows || []).forEach(r => {
      const i = at[r.k];
      const line = i == null ? new Array(head.length).fill('') : data[i].slice();
      let edited = false;
      if (i != null) {
        const s = joinCat(line[col['Major']], line[col['Category']]);
        edited = r.prev == null ? (s !== '' && s !== r.category) : s !== r.prev;
        if (edited) changed[r.k] = s;
      }
      const want = { 'Date': r.date, 'Account': r.account, 'Description': r.description, 'Amount': Number(r.amount),
        'Confirmed': r.confirmed === false ? 'No' : 'Yes', 'Dedupe key': r.k, 'Source': 'sms', 'Transfer pair id': r.pair || '',
        'Full amount': r.full === '' || r.full == null ? '' : Number(r.full), 'Person': r.person || '',
        'Owed to me': r.owed === '' || r.owed == null ? '' : Number(r.owed),
        'Holding': r.holding === '' || r.holding == null ? '' : Number(r.holding), 'Link id': r.link || '',
        'Direction': r.dir || '', 'Owner': r.owner || '',
        'Balance after': r.bal === '' || r.bal == null ? '' : Number(r.bal),
        'Available limit': r.limit === '' || r.limit == null ? '' : Number(r.limit) };
      // A category edited in the sheet stays as typed; the app takes it on and sends it back tidied next time.
      if (!edited) { want['Category'] = r.minor; want['Major'] = r.major; }
      else if (r.confirmed === false) want['Confirmed'] = 'Yes';
      let diff = false;
      Object.keys(want).forEach(h => {
        if (fmt(line[col[h]]) !== String(want[h])) { line[col[h]] = want[h]; diff = true; }
      });
      if (i == null) { appends.push(line); added++; }
      else if (diff) { sh.getRange(i + 2, 1, 1, head.length).setValues([line]); updated++; }
    });
    if (appends.length) sh.getRange(n + 2, 1, appends.length, head.length).setValues(appends);
    const gone = (req.remove || []).map(k => at[k]).filter(i => i != null).sort((a, b) => b - a);
    gone.forEach(i => { sh.deleteRow(i + 2); removed++; });
    return out({ ok: true, added, updated, removed, changed, categories: categories(ss, sh, col, req.seed) });
  } finally {
    lock.releaseLock();
  }
}

// The Categories tab: Minor, Major, Paid from. A tab without a Major column (or no tab) is replaced by
// the starter list the app sends, keeping each old line's Paid from.
function categories(ss, sh, col, seed) {
  let t = ss.getSheetByName('Categories');
  const head = t && t.getLastColumn() ? t.getRange(1, 1, 1, t.getLastColumn()).getValues()[0].map(h => String(h).trim().toLowerCase()) : [];
  if (head.indexOf('major') < 0 && seed && seed.length) {
    if (!t) t = ss.insertSheet('Categories');
    t.clear();
    const rows = [['Minor', 'Major', 'Paid from']].concat(seed.map(c => [c.name, c.major, c.paidFrom || '']));
    t.getRange(1, 1, rows.length, 3).setValues(rows);
    t.setFrozenRows(1);
    return seed;
  }
  if (t && t.getLastRow() > 1) {
    const mi = Math.max(head.indexOf('minor'), head.indexOf('category'), 0);
    const ma = head.indexOf('major');
    const pf = head.indexOf('paid from') >= 0 ? head.indexOf('paid from') : (ma >= 0 ? -1 : 1);
    return t.getRange(2, 1, t.getLastRow() - 1, t.getLastColumn()).getValues()
      .filter(r => String(r[mi]).trim())
      .map(r => ({ name: String(r[mi]).trim(), major: ma >= 0 ? String(r[ma] || '').trim() : '', paidFrom: pf >= 0 ? String(r[pf] || '').trim() : '' }));
  }
  const n = sh.getLastRow() - 1;
  if (n < 1) return [];
  const seen = {};
  sh.getRange(2, 1, n, sh.getLastColumn()).getValues().forEach(r => {
    const c = String(r[col['Category']]).trim(), m = String(r[col['Major']] || '').trim();
    if (c && c.toLowerCase() !== 'transfer') seen[m + '\u0000' + c] = { name: c, major: m, paidFrom: '' };
  });
  return Object.keys(seen).map(k => seen[k]);
}
""".trimStart()
}
