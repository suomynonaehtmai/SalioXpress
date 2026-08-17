package com.saliokenya.salioxpress.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Money and dates, written the way the website writes them. A payment that
 * reads differently in the app than on the site invites the question "is this
 * the same payment?", which is the last thing a payment record should provoke.
 */
object Fmt {

    /** "Ksh 1,500.00" — matching money() in the web app. */
    fun money(amount: Double): String =
        "Ksh " + String.format(Locale.UK, "%,.2f", amount)

    /**
     * "05 Aug, 14:32" from the ISO-8601 the API sends. The server includes its
     * offset; we render in the phone's own zone, since that is the clock the
     * person read the M-PESA message on.
     */
    fun dateTime(iso: String): String = parse(iso)?.let {
        SimpleDateFormat("dd MMM, HH:mm", Locale.UK).format(it)
    } ?: iso

    /** "05 Aug" — for grouping and tighter rows. */
    fun date(iso: String): String = parse(iso)?.let {
        SimpleDateFormat("dd MMM", Locale.UK).format(it)
    } ?: iso

    private fun parse(iso: String): Date? {
        if (iso.isBlank()) return null
        // Android below API 26 has no java.time, and this app supports API 24,
        // so the offset is normalised by hand: SimpleDateFormat's Z wants
        // +0300, ISO-8601 gives +03:00.
        val cleaned = iso.replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
        for (pattern in arrayOf("yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss")) {
            runCatching {
                val f = SimpleDateFormat(pattern, Locale.UK)
                if (pattern.endsWith("'Z'")) f.timeZone = TimeZone.getTimeZone("UTC")
                return f.parse(cleaned)
            }
        }
        return null
    }
}
