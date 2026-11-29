package app.paisa.sms

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/** One kept SMS. Columns follow the shared `sms_raw` tab layout. */
data class RawSms(
    val rawId: String,
    val smsId: Long?,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val parsed: String,
)

/**
 * Local store for kept bank and card SMS. Lives in app-private storage, which Android encrypts with
 * the device lock; Android backup is switched off for it. SQLCipher encryption comes with the ledger.
 */
class SmsStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "paisa.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sms_raw (
                raw_id TEXT PRIMARY KEY,
                sms_id INTEGER,
                sender TEXT NOT NULL,
                body TEXT NOT NULL,
                received_at INTEGER NOT NULL,
                parsed TEXT NOT NULL DEFAULT 'needs_review',
                UNIQUE(sender, body, received_at)
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Inserts unless the same message is already stored. Returns true when a new row was added. */
    fun insert(sender: String, body: String, receivedAt: Long, smsId: Long? = null): Boolean {
        val values = ContentValues().apply {
            put("raw_id", UUID.randomUUID().toString())
            if (smsId != null) put("sms_id", smsId)
            put("sender", sender)
            put("body", body)
            put("received_at", receivedAt)
        }
        return writableDatabase.insertWithOnConflict("sms_raw", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    /** Sets the `parsed` column: yes, no (deliberately ignored) or needs_review. */
    fun setParsed(values: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            values.forEach { (rawId, parsed) ->
                db.update("sms_raw", ContentValues().apply { put("parsed", parsed) }, "raw_id = ?", arrayOf(rawId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM sms_raw", null).use {
        it.moveToFirst(); it.getInt(0)
    }

    fun all(): List<RawSms> = readableDatabase.rawQuery(
        "SELECT raw_id, sms_id, sender, body, received_at, parsed FROM sms_raw ORDER BY received_at DESC",
        null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    RawSms(
                        rawId = c.getString(0),
                        smsId = if (c.isNull(1)) null else c.getLong(1),
                        sender = c.getString(2),
                        body = c.getString(3),
                        receivedAt = c.getLong(4),
                        parsed = c.getString(5),
                    ),
                )
            }
        }
    }

    companion object {
        @Volatile private var instance: SmsStore? = null
        fun get(context: Context): SmsStore =
            instance ?: synchronized(this) {
                instance ?: SmsStore(context.applicationContext).also { instance = it }
            }
    }
}
