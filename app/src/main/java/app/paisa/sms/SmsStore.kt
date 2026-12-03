package app.paisa.sms

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.paisa.data.PaisaDb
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
 * Kept bank and card SMS, in the encrypted app database ([PaisaDb]). Android backup is off for it.
 */
class SmsStore private constructor(private val paisa: PaisaDb) {

    /** Inserts unless the same message is already stored. Returns true when a new row was added. */
    fun insert(sender: String, body: String, receivedAt: Long, smsId: Long? = null): Boolean {
        val values = ContentValues().apply {
            put("raw_id", UUID.randomUUID().toString())
            if (smsId != null) put("sms_id", smsId)
            put("sender", sender)
            put("body", body)
            put("received_at", receivedAt)
        }
        return paisa.db.insert("sms_raw", SQLiteDatabase.CONFLICT_IGNORE, values) != -1L
    }

    /** Sets the `parsed` column: yes, no (deliberately ignored) or needs_review. */
    fun setParsed(values: Map<String, String>) {
        if (values.isEmpty()) return
        val db = paisa.db
        db.beginTransaction()
        try {
            values.forEach { (rawId, parsed) ->
                db.update("sms_raw", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply { put("parsed", parsed) }, "raw_id = ?", arrayOf(rawId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun count(): Int = paisa.db.query("SELECT COUNT(*) FROM sms_raw").use {
        it.moveToFirst(); it.getInt(0)
    }

    fun all(): List<RawSms> = paisa.db.query(
        "SELECT raw_id, sms_id, sender, body, received_at, parsed FROM sms_raw ORDER BY received_at DESC",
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
        /** The SMS the screens show (sample ones while sample data is on). */
        fun get(context: Context): SmsStore = SmsStore(PaisaDb.get(context))

        /** The real store: incoming SMS always go here, never into sample data. */
        fun real(context: Context): SmsStore = SmsStore(PaisaDb.real(context))

        internal fun of(db: PaisaDb): SmsStore = SmsStore(db)
    }
}
