package app.paisa.data

import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * One file holding everything in the app's database (kept SMS, row notes, rules, categories, budgets,
 * wealth entries, settings), locked with a password the user picks. Used to move to a new phone, or from
 * the old Paisa app to Amanat. The file is AES-GCM encrypted with a key made from the password.
 */
object Backup {

    class BackupError(message: String) : Exception(message)

    private val MAGIC = "AMANAT-BACKUP-1\n".toByteArray()
    private const val ITERATIONS = 210_000

    fun export(db: SupportSQLiteDatabase, password: CharArray): ByteArray {
        val tables = JSONObject()
        tableNames(db).forEach { t ->
            db.query("SELECT * FROM \"$t\"").use { c ->
                val rows = JSONArray()
                while (c.moveToNext()) {
                    rows.put(JSONArray().apply {
                        for (i in 0 until c.columnCount) {
                            when (c.getType(i)) {
                                android.database.Cursor.FIELD_TYPE_NULL -> put(JSONObject.NULL)
                                android.database.Cursor.FIELD_TYPE_INTEGER -> put(c.getLong(i))
                                android.database.Cursor.FIELD_TYPE_FLOAT -> put(c.getDouble(i))
                                android.database.Cursor.FIELD_TYPE_BLOB -> put(JSONObject().put("b64", Base64.encodeToString(c.getBlob(i), Base64.NO_WRAP)))
                                else -> put(c.getString(i))
                            }
                        }
                    })
                }
                tables.put(t, JSONObject().put("columns", JSONArray(c.columnNames.toList())).put("rows", rows))
            }
        }
        val json = JSONObject().put("format", 1).put("tables", tables).toString().toByteArray()
        val zipped = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(json) } }.toByteArray()

        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        return MAGIC + salt + iv + cipher.doFinal(zipped)
    }

    /** Replaces everything in [db] with the file's contents, in one transaction. Returns the number of kept SMS restored. */
    fun import(db: SupportSQLiteDatabase, file: ByteArray, password: CharArray): Int {
        val head = MAGIC.size
        if (file.size < head + 28 || !file.copyOfRange(0, head).contentEquals(MAGIC)) throw BackupError("This isn't an Amanat backup file.")
        val salt = file.copyOfRange(head, head + 16)
        val iv = file.copyOfRange(head + 16, head + 28)
        val zipped = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
                .doFinal(file.copyOfRange(head + 28, file.size))
        } catch (e: AEADBadTagException) {
            throw BackupError("Wrong password, or the file is damaged.")
        }
        val tables = JSONObject(GZIPInputStream(ByteArrayInputStream(zipped)).use { it.readBytes().decodeToString() }).getJSONObject("tables")

        val here = tableNames(db).toSet()
        var sms = 0
        db.beginTransaction()
        try {
            here.forEach { db.execSQL("DELETE FROM \"$it\"") }
            tables.keys().forEach { t ->
                if (t !in here) return@forEach
                val have = columns(db, t)
                val o = tables.getJSONObject(t)
                val cols = o.getJSONArray("columns").let { a -> (0 until a.length()).map { a.getString(it) } }
                val keep = cols.indices.filter { cols[it] in have }
                if (keep.isEmpty()) return@forEach
                val sql = "INSERT OR REPLACE INTO \"$t\" (" + keep.joinToString { "\"${cols[it]}\"" } + ") VALUES (" + keep.joinToString { "?" } + ")"
                val rows = o.getJSONArray("rows")
                for (r in 0 until rows.length()) {
                    val row = rows.getJSONArray(r)
                    val args = keep.map { i ->
                        when (val v = row.get(i)) {
                            JSONObject.NULL -> null
                            is JSONObject -> Base64.decode(v.getString("b64"), Base64.NO_WRAP)
                            is Int -> v.toLong()
                            else -> v
                        }
                    }.toTypedArray()
                    db.execSQL(sql, args)
                    if (t == "sms_raw") sms++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return sms
    }

    private fun key(password: CharArray, salt: ByteArray) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password, salt, ITERATIONS, 256)).encoded,
        "AES",
    )

    private fun tableNames(db: SupportSQLiteDatabase): List<String> =
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata' ORDER BY name").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    private fun columns(db: SupportSQLiteDatabase, table: String): Set<String> =
        db.query("PRAGMA table_info(\"$table\")").use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
        }
}
