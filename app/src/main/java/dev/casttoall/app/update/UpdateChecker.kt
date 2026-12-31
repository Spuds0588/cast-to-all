package dev.casttoall.app.update

import android.content.Context
import dev.casttoall.app.BuildConfig
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Newer GitHub release found by the update checker. */
data class ReleaseInfo(val tag: String, val htmlUrl: String, val apkUrl: String?) {
    val versionLabel: String get() = tag.removePrefix("v").removePrefix("V")
    val downloadUrl: String get() = apkUrl ?: htmlUrl
}

/** Pure version comparison for release tags such as v1.0.0 or 1.2.3. */
object UpdateVersion {
    fun parse(version: String?): List<Int>? {
        if (version.isNullOrBlank()) return null
        val core = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .substringBefore(' ')
        if (core.isEmpty()) return null
        val parts = core.split('.')
        if (parts.size > 4) return null
        return parts.map { part -> part.toIntOrNull() ?: return null }
    }

    fun isNewer(remote: String?, current: String?): Boolean {
        val remoteParts = parse(remote) ?: return false
        val currentParts = parse(current) ?: return false
        val count = maxOf(remoteParts.size, currentParts.size)
        for (index in 0 until count) {
            val remoteValue = remoteParts.getOrElse(index) { 0 }
            val currentValue = currentParts.getOrElse(index) { 0 }
            if (remoteValue != currentValue) return remoteValue > currentValue
        }
        return false
    }
}

/** Parses the GitHub "latest release" JSON response. */
object GitHubReleaseParser {
    fun parse(json: String): ReleaseInfo? {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val htmlUrl = root.optString("html_url").trim().takeIf { it.startsWith("https://") }
        var apkUrl: String? = null
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val url = asset.optString("browser_download_url").trim()
                if (url.startsWith("https://")) {
                    apkUrl = url
                    break
                }
            }
        }
        if (htmlUrl == null && apkUrl == null) return null
        return ReleaseInfo(tag = tag, htmlUrl = htmlUrl ?: apkUrl!!, apkUrl = apkUrl)
    }
}

/**
 * Checks the public GitHub releases feed at most once per [CHECK_INTERVAL_MS]. A user's Dismiss or
 * Get update choice is remembered for that release tag, so the banner stays hidden until a newer
 * tag exists.
 */
class UpdateChecker(
    context: Context,
    private val currentVersion: String = BuildConfig.VERSION_NAME,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    fun checkIfDue(now: Long = nowMillis()): ReleaseInfo? {
        if (!shouldCheck(now)) return null
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        val info = fetchLatest() ?: return null
        if (!UpdateVersion.isNewer(info.tag, currentVersion)) return null
        return info
    }

    fun shouldShow(info: ReleaseInfo): Boolean =
        prefs.getString(KEY_HANDLED, null) != info.tag &&
            prefs.getString(KEY_DISMISSED, null) != info.tag

    fun markDismissed(tag: String) {
        prefs.edit().putString(KEY_DISMISSED, tag).apply()
    }

    fun markHandled(tag: String) {
        prefs.edit().putString(KEY_HANDLED, tag).apply()
    }

    private fun shouldCheck(now: Long): Boolean {
        val last = prefs.getLong(KEY_LAST_CHECK, 0L)
        return last <= 0L || last > now || now - last >= CHECK_INTERVAL_MS
    }

    private fun fetchLatest(): ReleaseInfo? {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CastToAll/$currentVersion")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLog.w(TAG, "release check failed status=${response.code}")
                    return null
                }
                val body = response.body?.string() ?: return null
                val info = GitHubReleaseParser.parse(body)
                if (info == null) AppLog.w(TAG, "release response could not be parsed")
                info
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "release check failed: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        const val TAG = "Update"
        const val PREFS_NAME = "update_check"
        const val KEY_LAST_CHECK = "last_check_ms"
        const val KEY_DISMISSED = "dismissed_tag"
        const val KEY_HANDLED = "handled_tag"
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/Spuds0588/cast-to-all/releases/latest"
        const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    }
}
