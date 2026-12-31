package dev.casttoall.app.util

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Dual logger: Logcat + in-memory ring buffer (500 lines) shown by the in-app log viewer.
 * Never log cookies, authorization headers, or AirPlay secrets; use [headerSummary] and [safeUrl].
 */
object AppLog {
    private const val MAX_LINES = 500
    private const val MAX_URL_LOG = 140
    private val lock = Any()
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun d(module: String, message: String) = write("D", module, message, null)
    fun i(module: String, message: String) = write("I", module, message, null)
    fun w(module: String, message: String, error: Throwable? = null) = write("W", module, message, error)
    fun e(module: String, message: String, error: Throwable? = null) = write("E", module, message, error)

    private fun write(level: String, module: String, message: String, error: Throwable?) {
        val tag = "CastToAll:$module"
        val detail = error?.let { " (${it.javaClass.simpleName}: ${it.message.orEmpty().take(200)})" }.orEmpty()
        val line = synchronized(lock) {
            val stamp = timeFormat.format(Date())
            "$stamp $level/$tag: $message$detail".also {
                if (lines.size >= MAX_LINES) lines.removeFirst()
                lines.addLast(it)
            }
        }
        when (level) {
            "E" -> Log.e(tag, message, error)
            "W" -> Log.w(tag, message, error)
            "I" -> Log.i(tag, message, error)
            else -> Log.d(tag, message, error)
        }
    }

    fun snapshot(): String = synchronized(lock) { lines.joinToString("\n") }

    fun clear() = synchronized(lock) { lines.clear() }

    /** URL safe for logs: scheme://host/path only, no query, fragment, or local proxy token. */
    fun safeUrl(url: String): String {
        val noQuery = url.substringBefore('?').substringBefore('#')
        val redacted = PROXY_TOKEN_PATH.replace(noQuery) { match ->
            "${match.groupValues[1]}/<token>/${match.groupValues[2]}"
        }
        return if (redacted.length > MAX_URL_LOG) redacted.take(MAX_URL_LOG) + "…" else redacted
    }

    private val PROXY_TOKEN_PATH =
        Regex("""^(https?://[^/]+)/[^/]+/(proxy|local|smb|art|wrap|wraps|live|img)(?=/|$)""")

    /** Header summary with presence and lengths only. Never includes header values. */
    fun headerSummary(headers: Map<String, String>): String {
        if (headers.isEmpty()) return "headers=none"
        val parts = ArrayList<String>()
        for (name in listOf("Referer", "Origin", "User-Agent", "Cookie")) {
            val value = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: continue
            parts.add(if (name == "Cookie") "cookie(len=${value.length})" else "${name.lowercase(Locale.US)}=yes")
        }
        return "headers=" + if (parts.isEmpty()) "other" else parts.joinToString(",")
    }
}
