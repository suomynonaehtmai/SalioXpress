package com.saliokenya.salioxpress

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager

/** One active SIM: its subscription id, physical slot, and a friendly label. */
data class SimEntry(val subId: Int, val slot: Int, val label: String)

/**
 * Reads which SIM an incoming SMS arrived on so the user can forward payments
 * from only one line. The subscription id rides along in the SMS broadcast (no
 * permission needed); READ_PHONE_STATE is only used to list and label SIMs.
 */
object SimInfo {

    fun hasPhonePermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    /** The subscription id carried by an SMS_RECEIVED intent, or -1 if absent. */
    fun subIdFromIntent(intent: Intent): Int {
        for (key in arrayOf(
            "subscription", "subscription_id",
            "android.telephony.extra.SUBSCRIPTION_INDEX", "phone", "slot", "simId"
        )) {
            val v = intent.getIntExtra(key, -1)
            if (v >= 0) return v
        }
        return -1
    }

    @SuppressLint("MissingPermission")
    fun activeSims(context: Context): List<SimEntry> {
        if (!hasPhonePermission(context)) return emptyList()
        val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            ?: return emptyList()
        return try {
            (sm.activeSubscriptionInfoList ?: emptyList())
                .map { SimEntry(it.subscriptionId, it.simSlotIndex, label(it)) }
                .sortedBy { it.slot }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /** Slot index for a subscription id, or -1 if it can't be determined. */
    fun slotForSubId(context: Context, subId: Int): Int {
        if (subId < 0) return -1
        return activeSims(context).firstOrNull { it.subId == subId }?.slot ?: -1
    }

    private fun label(info: SubscriptionInfo): String {
        val carrier = info.carrierName?.toString()?.trim().orEmpty()
        val display = info.displayName?.toString()?.trim().orEmpty()
        val name = carrier.ifEmpty { display }
        val number = info.number?.trim().orEmpty()
        return buildString {
            append("SIM ").append(info.simSlotIndex + 1)
            if (name.isNotEmpty()) append(" · ").append(name)
            if (number.length >= 4) append(" · …").append(number.takeLast(4))
        }
    }
}
