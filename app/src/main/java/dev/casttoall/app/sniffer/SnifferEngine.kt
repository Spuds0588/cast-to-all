package dev.casttoall.app.sniffer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.MediaIntent
import dev.casttoall.app.util.MediaUrlMatcher
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

sealed interface SniffEvent {
    data class Started(val url: String) : SniffEvent
    data class Finished(val url: String) : SniffEvent
    data class Failed(val url: String, val reason: String) : SniffEvent
}

/**
 * Hidden WebView stream sniffer: loads a page, watches every network request, and reports media
 * candidates (with Referer/Origin/User-Agent/Cookie) to the main thread.
 */
class SnifferEngine(
    private val webView: WebView,
    private val onCandidate: (MediaCandidate) -> Unit,
    private val onEvent: (SniffEvent) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seen = ConcurrentHashMap.newKeySet<String>()
    private val mobileUserAgent: String = webView.settings.userAgentString

    @Volatile
    private var desktopUserAgent = false

    @Volatile
    private var mediaIntent = MediaIntent.ANY

    @Volatile
    private var pageUrl: String? = null

    val isDesktopMode: Boolean get() = desktopUserAgent
    val currentPageUrl: String? get() = pageUrl

    init {
        @SuppressLint("SetJavaScriptEnabled")
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString()
                if (url != null) {
                    handleRequest(url, request.requestHeaders ?: emptyMap())
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null) {
                    pageUrl = url
                    mainHandler.post { onEvent(SniffEvent.Started(url)) }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) {
                    pageUrl = url
                    mainHandler.post { onEvent(SniffEvent.Finished(url)) }
                    autoClickPlay(view)
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    val reason = error?.description?.toString() ?: "network error"
                    mainHandler.post { onEvent(SniffEvent.Failed(request.url?.toString().orEmpty(), reason)) }
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                if (request?.isForMainFrame == true) {
                    val code = response?.statusCode ?: 0
                    mainHandler.post { onEvent(SniffEvent.Failed(request.url?.toString().orEmpty(), "HTTP $code")) }
                }
            }
        }
    }

    fun setIntent(intent: MediaIntent) {
        mediaIntent = intent
    }

    fun loadPage(url: String, desktop: Boolean = desktopUserAgent) {
        desktopUserAgent = desktop
        webView.settings.userAgentString = if (desktop) DESKTOP_USER_AGENT else mobileUserAgent
        seen.clear()
        pageUrl = url
        AppLog.i(
            "Sniffer",
            "load page ${AppLog.safeUrl(url)} ua=${if (desktop) "desktop" else "mobile"} " +
                "intent=${mediaIntent.logLabel}",
        )
        webView.loadUrl(url)
    }

    fun setDesktopUserAgent(desktop: Boolean) {
        if (desktopUserAgent == desktop) return
        desktopUserAgent = desktop
        webView.settings.userAgentString = if (desktop) DESKTOP_USER_AGENT else mobileUserAgent
        val current = pageUrl
        if (current != null && current.startsWith("http", ignoreCase = true)) {
            AppLog.i("Sniffer", "switch page mode to ${if (desktop) "desktop" else "mobile"}, reload")
            seen.clear()
            webView.loadUrl(current)
        }
    }

    fun stop() {
        webView.stopLoading()
    }

    private fun handleRequest(url: String, requestHeaders: Map<String, String>) {
        val hit = MediaUrlMatcher.detect(url) ?: return
        if (!MediaUrlMatcher.matchesIntent(hit.kind, mediaIntent)) return
        if (!seen.add(url)) return
        val page = pageUrl
        val headers = collectHeaders(url, requestHeaders, page)
        val candidate = MediaCandidate(
            id = url,
            title = MediaUrlMatcher.titleFromUrl(url),
            url = url,
            mimeType = hit.mimeType,
            kind = hit.kind,
            headers = headers,
            pageUrl = page,
        )
        AppLog.i("Sniffer", "detected ${hit.kind} ${AppLog.safeUrl(url)} ${AppLog.headerSummary(headers)}")
        mainHandler.post { onCandidate(candidate) }
    }

    private fun collectHeaders(url: String, requestHeaders: Map<String, String>, page: String?): Map<String, String> {
        fun find(name: String): String? =
            requestHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        val out = LinkedHashMap<String, String>()
        val ua = find("User-Agent") ?: webView.settings.userAgentString
        val referer = find("Referer") ?: page
        val origin = find("Origin") ?: originOf(page)
        val cookie = find("Cookie") ?: runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        ua?.takeIf { it.isNotBlank() }?.let { out["User-Agent"] = it }
        referer?.takeIf { it.isNotBlank() }?.let { out["Referer"] = it }
        origin?.takeIf { it.isNotBlank() }?.let { out["Origin"] = it }
        cookie?.takeIf { it.isNotBlank() }?.let { out["Cookie"] = it }
        return out
    }

    private fun originOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val authority = uri.rawAuthority ?: return null
            "$scheme://$authority"
        }.getOrNull()
    }

    private fun autoClickPlay(view: WebView?) {
        view?.evaluateJavascript(autoPlayJs(mediaIntent), null)
    }

    /** Plays media matching the user's intent so the page requests the right streams. */
    private fun autoPlayJs(intent: MediaIntent): String {
        val targetSelector = when (intent) {
            MediaIntent.ANY -> "video, audio"
            MediaIntent.VIDEO -> "video"
            MediaIntent.AUDIO -> "audio"
        }
        val selectors = if (intent == MediaIntent.AUDIO) {
            "['.plyr__control--overlaid', '.mejs__play', '.mejs__overlay-play', " +
                "'[class*=\"play-button\"]', '[class*=\"playButton\"]', " +
                "'button[aria-label*=\"play\" i]', '[data-testid*=\"play\"]']"
        } else {
            "['.vjs-big-play-button', '.plyr__control--overlaid', '.ytp-large-play-button', " +
                "'.jw-display-icon-display', '.fp-play', '[class*=\"play-button\"]', " +
                "'[class*=\"playButton\"]', 'button[aria-label*=\"play\" i]', " +
                "'[data-testid*=\"play\"]']"
        }
        return """
            (function() {
              try {
                var els = document.querySelectorAll('$targetSelector');
                for (var i = 0; i < els.length; i++) {
                  try { els[i].muted = true; els[i].play(); } catch (e) {}
                }
                var sels = $selectors;
                for (var j = 0; j < sels.length; j++) {
                  var el = document.querySelector(sels[j]);
                  if (el) { try { el.click(); } catch (e) {} break; }
                }
              } catch (e) {}
            })();
        """.trimIndent()
    }

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
