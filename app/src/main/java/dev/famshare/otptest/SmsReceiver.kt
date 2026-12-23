package dev.famshare.otptest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Test only: logs every incoming SMS locally with arrival delay.
 * Message body is stored only when the sender matches SENDER_FILTER.
 * Nothing leaves the phone.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val sender = parts[0].originatingAddress ?: "?"
        val body = parts.joinToString("") { it.messageBody ?: "" }
        val sentAt = parts[0].timestampMillis
        val now = System.currentTimeMillis()
        val delaySec = (now - sentAt) / 1000
        val match = sender.contains(SENDER_FILTER, ignoreCase = true)
        val code = if (match) Regex("\\b\\d{4,8}\\b").find(body)?.value else null
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(now))
        val line = buildString {
            append("$time  from=$sender  delay=${delaySec}s  ")
            append(if (match) "MATCH code=${code ?: "none"}" else "other (body not stored)")
        }
        val prefs = context.getSharedPreferences("log", Context.MODE_PRIVATE)
        val old = prefs.getString("lines", "") ?: ""
        val lines = (listOf(line) + old.split("\n").filter { it.isNotBlank() }).take(50)
        prefs.edit().putString("lines", lines.joinToString("\n")).apply()
    }

    companion object {
        const val SENDER_FILTER = "TOPAYM"
    }
}
