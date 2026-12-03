package app.paisa.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.paisa.parser.MoneySmsDetector

/** Keeps each incoming bank or card transaction SMS the moment it arrives. */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val pending = goAsync()
        Thread {
            try {
                // A long SMS arrives in parts; join them per sender before checking.
                parts.groupBy { it.originatingAddress.orEmpty() }.forEach { (sender, msgs) ->
                    val body = msgs.joinToString("") { it.messageBody.orEmpty() }
                    val receivedAt = msgs.minOf { it.timestampMillis }
                    if (MoneySmsDetector.isTransaction(sender, body)) {
                        SmsStore.real(context).insert(sender, body, receivedAt)
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
