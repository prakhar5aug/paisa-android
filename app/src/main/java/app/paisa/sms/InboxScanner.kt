package app.paisa.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import app.paisa.parser.MoneySmsDetector

/** Reads the SMS inbox for transaction messages the receiver missed (reboot, battery saver). */
object InboxScanner {

    private const val PREFS = "inbox_scanner"
    private const val LAST_ID = "last_id"

    fun hasPermission(context: Context): Boolean =
        listOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    /** Scans messages newer than the last scan, or the whole inbox when [full] is true. Returns rows added. */
    fun scan(context: Context, full: Boolean = false): Int {
        if (!hasPermission(context)) return 0
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val since = if (full) 0L else prefs.getLong(LAST_ID, 0L)
        val store = SmsStore.real(context)
        var added = 0
        var maxId = since
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms._ID} > ?",
            arrayOf(since.toString()),
            "${Telephony.Sms._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val sender = c.getString(1).orEmpty()
                val body = c.getString(2).orEmpty()
                val date = c.getLong(3)
                if (id > maxId) maxId = id
                if (MoneySmsDetector.isTransaction(sender, body) && store.insert(sender, body, date, id)) added++
            }
        }
        prefs.edit().putLong(LAST_ID, maxOf(maxId, prefs.getLong(LAST_ID, 0L))).apply()
        return added
    }
}
