package com.saliokenya.salioxpress

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * Listens for incoming SMS. Anything not from a configured payment sender is
 * dropped immediately — never stored, logged or forwarded.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = Prefs(context)
        if (!prefs.enabled || prefs.apiKey.isBlank()) return

        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val sender = parts.first().displayOriginatingAddress ?: return
        if (!prefs.senderMatches(sender)) return

        // Honour the user's chosen SIM, if any.
        if (!prefs.simAllowed(context, SimInfo.subIdFromIntent(intent))) return

        // Multipart messages arrive as segments of one body — reassemble in order.
        val body = parts.joinToString("") { it.messageBody ?: "" }
        if (body.isBlank()) return

        ForwardWorker.enqueue(context, sender, body)
    }
}
