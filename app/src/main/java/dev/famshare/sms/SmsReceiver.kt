package dev.famshare.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import dev.famshare.app
import dev.famshare.core.extractCode
import dev.famshare.core.normalizeSender
import dev.famshare.data.Journal
import dev.famshare.data.Status

/** Looks only at senders the owner chose. Everything else is ignored and never stored. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val state = context.app.store.value
        if (state.status != Status.ACTIVE || !state.sharing) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val sender = normalizeSender(parts.firstOrNull()?.originatingAddress ?: return)
        val rule = state.rules.firstOrNull { it.sender == sender } ?: return
        val body = parts.joinToString("") { it.messageBody.orEmpty() }
        // Logged only for chosen senders, without saying which.
        Journal.info("SMS from a chosen sender, queued")
        SendWorker.send(context, "otp", sender, extractCode(body), body, rule.recipients)
    }
}
