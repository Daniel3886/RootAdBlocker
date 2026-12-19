package io.github.daniel3886.rootadblocker

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Reads the blocker's timestamps and shows them in local time. java.time needs
 * API 26 and this app supports API 25, so this uses SimpleDateFormat.
 */
object Times {

    private val offset = Regex("""([+-])(\d{2}):?(\d{2})$""")

    /**
     * Epoch milliseconds for an ISO-8601 time (2026-12-11T10:00:00.123Z or with
     * an offset such as +01:00) or for epoch seconds; null if neither.
     */
    fun parseMillis(raw: String): Long? {
        raw.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        if (raw.length < 19) return null
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        val base = try {
            iso.parse(raw.substring(0, 19))?.time ?: return null
        } catch (e: ParseException) {
            return null
        }
        val zone = raw.substring(19).substringAfter('.').trimStart { it.isDigit() }
        val shift = offset.find(zone)?.let { m ->
            val minutes = m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
            (if (m.groupValues[1] == "+") -minutes else minutes) * 60_000L
        } ?: 0L
        return base + shift
    }

    fun format(millis: Long?, pattern: String = "MMM d, HH:mm:ss"): String =
        millis?.let { SimpleDateFormat(pattern, Locale.getDefault()).format(Date(it)) } ?: ""
}
