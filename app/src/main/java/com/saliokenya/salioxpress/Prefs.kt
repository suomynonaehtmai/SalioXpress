package com.saliokenya.salioxpress

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** All app state: configuration, counters and the small local activity log. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("salioxpress", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_URL = "https://saliokenya.com/api_inbound.php"
        const val DEFAULT_SENDERS =
            "MPESA, KCB, EQUITY, CO-OPBANK, COOP, NCBA, ABSA, DTB, FAMILY BANK, " +
            "STANBIC, I&M, SIDIAN, HFC, KWFT, POSTBANK, GTBANK, PRIME BANK"
        private const val MAX_LOG = 20
    }

    var url: String
        get() = sp.getString("url", DEFAULT_URL) ?: DEFAULT_URL
        set(v) = sp.edit().putString("url", v.trim()).apply()

    var apiKey: String
        get() = sp.getString("key", "") ?: ""
        set(v) = sp.edit().putString("key", v.trim()).apply()

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var senders: String
        get() = sp.getString("senders", DEFAULT_SENDERS) ?: DEFAULT_SENDERS
        set(v) = sp.edit().putString("senders", v).apply()

    /** Set when the server said the key is invalid/suspended; cleared on success. */
    var authFailed: Boolean
        get() = sp.getBoolean("auth_failed", false)
        set(v) = sp.edit().putBoolean("auth_failed", v).apply()

    /** Which SIM slot to forward from: -1 = all SIMs (default), else slot index. */
    var simSlot: Int
        get() = sp.getInt("sim_slot", -1)
        set(v) = sp.edit().putInt("sim_slot", v).apply()

    /**
     * Whether a message that arrived on [subId] should be forwarded, given the
     * chosen SIM. If a specific SIM is chosen but the slot can't be resolved
     * (e.g. phone permission revoked), we forward rather than risk losing a
     * real payment.
     */
    fun simAllowed(context: Context, subId: Int): Boolean {
        val chosen = simSlot
        if (chosen < 0) return true
        val slot = SimInfo.slotForSubId(context, subId)
        return slot < 0 || slot == chosen
    }

    val forwardedCount: Int get() = sp.getInt("count", 0)
    val lastForwardedAt: Long get() = sp.getLong("last_at", 0L)

    fun senderMatches(sender: String?): Boolean {
        val s = (sender ?: return false).uppercase(Locale.ROOT)
        return senders.split(',')
            .map { it.trim().uppercase(Locale.ROOT) }
            .any { it.isNotEmpty() && s.contains(it) }
    }

    fun recordForward(sender: String, preview: String, result: String, counted: Boolean) {
        val log = JSONArray(sp.getString("log", "[]") ?: "[]")
        val entry = JSONObject()
            .put("at", System.currentTimeMillis())
            .put("sender", sender)
            .put("preview", preview.take(40))
            .put("result", result)
        val updated = JSONArray().put(entry)
        for (i in 0 until minOf(log.length(), MAX_LOG - 1)) updated.put(log.get(i))
        val ed = sp.edit().putString("log", updated.toString())
        if (counted) {
            ed.putInt("count", forwardedCount + 1).putLong("last_at", System.currentTimeMillis())
        }
        ed.apply()
    }

    fun logLines(): List<String> {
        val log = JSONArray(sp.getString("log", "[]") ?: "[]")
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        return (0 until log.length()).map { i ->
            val e = log.getJSONObject(i)
            "${fmt.format(Date(e.getLong("at")))}  ${e.getString("sender")}  ${e.getString("result")}\n    ${e.getString("preview")}"
        }
    }
}
