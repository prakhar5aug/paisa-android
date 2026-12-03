package app.paisa.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/**
 * The few Google Sheets and Drive calls the app needs, made with the user's own access token. Nothing
 * goes anywhere but Google and the user's own sheet.
 */
class SheetsApi(private val token: String, private val http: Http = Http.Default) {

    class ApiError(val code: Int, message: String) : Exception(message)

    /** One HTTP call; replaceable in tests. Returns the response body. */
    fun interface Http {
        fun call(method: String, url: String, token: String, body: String?): String

        companion object {
            val Default = Http { method, url, token, body ->
                val c = URL(url).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 20_000
                c.readTimeout = 60_000
                c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault("HTTP $code")
                    throw ApiError(code, msg)
                }
                text
            }
        }
    }

    data class Created(val id: String, val url: String)

    /** Makes a new spreadsheet with these tabs, each with a bold, frozen header row and optional rows. */
    fun create(title: String, tabs: List<Pair<String, List<List<String>>>>): Created {
        val sheets = JSONArray()
        tabs.forEach { (name, rows) ->
            sheets.put(JSONObject().apply {
                put("properties", JSONObject().apply {
                    put("title", name)
                    put("gridProperties", JSONObject().put("frozenRowCount", 1))
                })
                put("data", JSONArray().put(JSONObject().apply {
                    put("startRow", 0); put("startColumn", 0)
                    put("rowData", JSONArray().apply {
                        rows.forEachIndexed { i, r ->
                            put(JSONObject().put("values", JSONArray().apply {
                                r.forEach { v ->
                                    put(JSONObject().apply {
                                        put("userEnteredValue", JSONObject().put("stringValue", v))
                                        if (i == 0) put("userEnteredFormat", JSONObject().put("textFormat", JSONObject().put("bold", true)))
                                    })
                                }
                            }))
                        }
                    })
                }))
            })
        }
        val body = JSONObject().put("properties", JSONObject().put("title", title)).put("sheets", sheets)
        val res = JSONObject(http.call("POST", "$SHEETS?fields=spreadsheetId,spreadsheetUrl", token, body.toString()))
        return Created(res.getString("spreadsheetId"), res.getString("spreadsheetUrl"))
    }

    /** Tab name to its numeric sheet id. */
    fun tabs(id: String): Map<String, Int> {
        val res = JSONObject(http.call("GET", "$SHEETS/$id?fields=sheets.properties(sheetId,title)", token, null))
        val out = LinkedHashMap<String, Int>()
        val a = res.optJSONArray("sheets") ?: JSONArray()
        for (i in 0 until a.length()) {
            val p = a.getJSONObject(i).getJSONObject("properties")
            out[p.getString("title")] = p.getInt("sheetId")
        }
        return out
    }

    fun addTab(id: String, name: String) {
        val req = JSONObject().put("requests", JSONArray().put(JSONObject().put("addSheet", JSONObject().put("properties", JSONObject().put("title", name)))))
        http.call("POST", "$SHEETS/$id:batchUpdate", token, req.toString())
    }

    /**
     * All values of a tab. Numbers come back as BigDecimal, text as String, empty cells as null, and
     * dates in the Date column of [dateColumns] as "yyyy-MM-dd".
     */
    fun read(id: String, tab: String, dateColumns: Set<String> = emptySet()): List<List<Any?>> {
        val url = "$SHEETS/$id/values/${enc(tab)}?valueRenderOption=UNFORMATTED_VALUE&dateTimeRenderOption=SERIAL_NUMBER"
        val res = JSONObject(http.call("GET", url, token, null))
        val a = res.optJSONArray("values") ?: return emptyList()
        val rows = (0 until a.length()).map { i ->
            val r = a.getJSONArray(i)
            (0 until r.length()).map { j ->
                when (val v = r.get(j)) {
                    is String -> v.ifEmpty { null }
                    is Number -> BigDecimal(v.toString())
                    is Boolean -> v.toString().uppercase()
                    else -> null
                }
            }
        }
        if (rows.isEmpty() || dateColumns.isEmpty()) return rows
        val head = rows.first().map { (it as? String)?.trim().orEmpty() }
        val cols = head.indices.filter { head[it] in dateColumns }.toSet()
        return listOf(rows.first()) + rows.drop(1).map { r ->
            r.mapIndexed { j, v -> if (j in cols && v is BigDecimal) serialToDate(v) else v }
        }
    }

    /** Writes whole rows: (first sheet row number, rows). Values are entered as if typed. */
    fun write(id: String, tab: String, blocks: List<Pair<Int, List<List<Any?>>>>) {
        if (blocks.isEmpty()) return
        val data = JSONArray()
        blocks.forEach { (row, rows) ->
            data.put(JSONObject().apply {
                put("range", "${quote(tab)}!A$row")
                put("values", JSONArray().apply {
                    rows.forEach { r -> put(JSONArray().apply { r.forEach { put(cell(it)) } }) }
                })
            })
        }
        val body = JSONObject().put("valueInputOption", "USER_ENTERED").put("data", data)
        http.call("POST", "$SHEETS/$id/values:batchUpdate", token, body.toString())
    }

    /** Deletes sheet rows (1-based row numbers), in the order given: pass them highest first. */
    fun deleteRows(id: String, sheetId: Int, rowNumbers: List<Int>) {
        if (rowNumbers.isEmpty()) return
        val reqs = JSONArray()
        rowNumbers.forEach { n ->
            reqs.put(JSONObject().put("deleteDimension", JSONObject().put("range", JSONObject().apply {
                put("sheetId", sheetId); put("dimension", "ROWS"); put("startIndex", n - 1); put("endIndex", n)
            })))
        }
        http.call("POST", "$SHEETS/$id:batchUpdate", token, JSONObject().put("requests", reqs).toString())
    }

    /** Replaces a tab's contents with [rows] (header first). */
    fun replace(id: String, tab: String, rows: List<List<Any?>>) {
        http.call("POST", "$SHEETS/$id/values/${enc(tab)}:clear", token, "{}")
        write(id, tab, listOf(1 to rows))
    }

    /** Shares a file the app made with someone, view only; Google emails them the link. */
    fun shareView(fileId: String, email: String) {
        val body = JSONObject().put("role", "reader").put("type", "user").put("emailAddress", email)
        http.call("POST", "$DRIVE/files/$fileId/permissions?sendNotificationEmail=true", token, body.toString())
    }

    private fun cell(v: Any?): Any = when (v) {
        null -> ""
        is BigDecimal -> v
        is Number -> v
        is Boolean -> v
        else -> v.toString()
    }

    private fun quote(tab: String) = "'" + tab.replace("'", "''") + "'"
    private fun enc(tab: String) = URLEncoder.encode(quote(tab), "UTF-8").replace("+", "%20")

    companion object {
        private const val SHEETS = "https://sheets.googleapis.com/v4/spreadsheets"
        private const val DRIVE = "https://www.googleapis.com/drive/v3"

        /** Sheets day numbers count from 30 Dec 1899. */
        fun serialToDate(v: BigDecimal): String = LocalDate.of(1899, 12, 30).plusDays(v.toLong()).toString()
    }
}
