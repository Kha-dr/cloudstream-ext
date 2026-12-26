package com.cinezo

import android.annotation.SuppressLint
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.INFER_TYPE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentLinkedQueue

internal object CinezoPlayerExtractor {
    private const val TAG = "CinezoWebView"
    private const val FIRST_WAIT_MS = 30_000L
    private const val SERVER_WAIT_MS = 8_000L
    private const val EVAL_TIMEOUT_MS = 3_000L
    private const val MAX_EXTRA_SERVERS = 4

    private val PROXY_URL_PARAM = Regex("""[?&]url=([^&]+)""")
    private val MANIFEST_PATH_REGEX = Regex("""\.(m3u8|mpd)(?:/|$)""", RegexOption.IGNORE_CASE)

    private val AD_HOST_SUBSTRINGS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "adnxs.com",
        "popads.net",
        "popcash.net",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "propellerads.com",
        "adsterra.com",
        "clickadu.com",
        "hilltopads.net",
        "monetag.com",
        "tsyndicate.com",
        "acscdn.com",
    )

    private val DECOY_PATH_PATTERNS = listOf(
        "/vast",
        "/vmap",
        "/preroll",
        "/midroll",
        "/postroll",
        "/ads/",
        "adserver",
        "blank.m3u8",
        "empty.m3u8",
        "dummy.m3u8",
        "test.m3u8",
        "sample.m3u8",
    )

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractStreams(
        playerUrl: String,
        refererUrl: String,
    ): List<ExtractedStream> {
        val activity = CommonActivity.activity
        val appContext = activity?.applicationContext ?: activity
        if (appContext == null) {
            Log.d(TAG, "No Android context available from CommonActivity.activity")
            return emptyList()
        }

        val captured = ConcurrentLinkedQueue<CapturedManifest>()
        var webView: WebView? = null
        var fallbackUserAgent: String? = null

        try {
            withContext(Dispatchers.Main) {
                webView = WebView(appContext).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    fallbackUserAgent = settings.userAgentString

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            val targetUrl = request.url?.toString().orEmpty()
                            val host = request.url?.host?.lowercase().orEmpty()
                            val allowed = targetUrl == "about:blank" ||
                                host == "cinezo.live" ||
                                host.endsWith(".cinezo.live") ||
                                host == "cinezo.st" ||
                                host.endsWith(".cinezo.st")
                            return !allowed
                        }

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            val url = request.url?.toString() ?: return null
                            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                return null
                            }

                            val host = request.url?.host?.lowercase().orEmpty()
                            if (isAdOrTrackerHost(host, url)) {
                                return emptyTextResponse()
                            }

                            if (isValidStreamManifest(url)) {
                                fun header(name: String): String? =
                                    request.requestHeaders?.entries
                                        ?.firstOrNull { it.key.equals(name, ignoreCase = true) }
                                        ?.value
                                        ?.takeIf { it.isNotBlank() }

                                captured.add(
                                    CapturedManifest(
                                        capturedAt = System.currentTimeMillis(),
                                        url = url,
                                        userAgent = header("User-Agent") ?: fallbackUserAgent,
                                        origin = header("Origin"),
                                        referer = header("Referer"),
                                    )
                                )
                            }
                            return null
                        }
                    }

                    Log.d(TAG, "Loading player: $playerUrl")
                    loadUrl(playerUrl, mapOf("Referer" to refererUrl))
                }
            }

            suspend fun evalString(js: String): String? {
                return withTimeoutOrNull(EVAL_TIMEOUT_MS) {
                    val deferred = CompletableDeferred<String?>()
                    withContext(Dispatchers.Main) {
                        val wv = webView
                        if (wv == null) {
                            deferred.complete(null)
                        } else {
                            wv.evaluateJavascript(js) { raw ->
                                val parsed = runCatching {
                                    JSONTokener(raw).nextValue() as? String
                                }.getOrNull()
                                deferred.complete(parsed)
                            }
                        }
                    }
                    deferred.await()
                }
            }

            val streams = mutableListOf<ExtractedStream>()

            fun isNewManifest(candidate: CapturedManifest): Boolean {
                val candidateInner = extractEffectiveUrl(candidate.url)
                val candidateFolder = folderOf(candidateInner)
                return streams.none { existing ->
                    val existingInner = extractEffectiveUrl(existing.url)
                    existing.url == candidate.url ||
                        (candidateInner.contains(".m3u8", ignoreCase = true) &&
                            existingInner.contains(".m3u8", ignoreCase = true) &&
                            folderOf(existingInner) == candidateFolder)
                }
            }

            suspend fun waitForManifest(sinceMs: Long, timeoutMs: Long): CapturedManifest? {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    captured.firstOrNull { it.capturedAt >= sinceMs && isNewManifest(it) }
                        ?.let { return it }
                    delay(300L)
                }
                return null
            }

            val startedAt = System.currentTimeMillis()
            val first = waitForManifest(startedAt, FIRST_WAIT_MS)
            if (first == null) {
                Log.d(TAG, "No manifest captured from default server")
                return emptyList()
            }

            val initialServer = evalString(CURRENT_SERVER_JS)?.ifBlank { null } ?: "Default"
            streams.add(first.toExtractedStream(initialServer))

            evalString(OPEN_MENU_JS)
            delay(900L)

            val servers = runCatching {
                val arr = JSONArray(evalString(LIST_SERVERS_JS) ?: "[]")
                (0 until arr.length()).map { idx ->
                    val obj = arr.getJSONObject(idx)
                    PlayerServer(
                        name = obj.optString("name"),
                        status = obj.optString("status"),
                    )
                }.filter { it.name.isNotBlank() }
            }.getOrDefault(emptyList())

            Log.d(TAG, "Servers found: ${servers.joinToString { "${it.name}=${it.status}" }}")

            for (server in servers
                .filter { it.name != initialServer && !it.status.equals("Offline", ignoreCase = true) }
                .take(MAX_EXTRA_SERVERS)) {
                val pickedAt = System.currentTimeMillis()
                val pickScript = PICK_SERVER_JS.replace("__NAME__", JSONObject.quote(server.name))
                val status = evalString(pickScript)
                if (status == "opening") {
                    delay(900L)
                    evalString(pickScript)
                }

                val seen = waitForManifest(pickedAt, SERVER_WAIT_MS)
                if (seen == null) {
                    Log.d(TAG, "Server ${server.name}: no manifest")
                    continue
                }
                streams.add(seen.toExtractedStream(server.name))
            }

            return streams
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                webView?.apply {
                    stopLoading()
                    loadUrl("about:blank")
                    removeAllViews()
                    destroy()
                }
                webView = null
            }
        }
    }

    internal fun extractEffectiveUrl(rawUrl: String): String {
        val encoded = PROXY_URL_PARAM.find(rawUrl)?.groupValues?.getOrNull(1) ?: return rawUrl
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull() ?: return rawUrl
        return if (decoded.startsWith("http://") || decoded.startsWith("https://")) {
            decoded
        } else {
            rawUrl
        }
    }

    internal fun resolveStreamType(url: String): ExtractorLinkType? {
        val effectivePath = extractEffectiveUrl(url)
            .substringBefore("?")
            .substringBefore("#")
            .lowercase()
        return when {
            effectivePath.endsWith(".mpd") -> ExtractorLinkType.DASH
            effectivePath.endsWith(".m3u8") -> ExtractorLinkType.M3U8
            else -> INFER_TYPE
        }
    }

    internal fun isValidStreamManifest(rawUrl: String): Boolean {
        val effective = extractEffectiveUrl(rawUrl)
        if (!effective.startsWith("http://") && !effective.startsWith("https://")) {
            return false
        }
        val pathOnly = effective.substringBefore("?").substringBefore("#").lowercase()
        if (!MANIFEST_PATH_REGEX.containsMatchIn(pathOnly)) {
            return false
        }
        return !isDecoyManifest(effective)
    }

    private fun isAdOrTrackerHost(host: String, fullUrl: String): Boolean {
        if (host.isBlank()) return false
        if (AD_HOST_SUBSTRINGS.any { host == it || host.endsWith(".$it") }) {
            return true
        }
        val low = fullUrl.lowercase()
        return low.contains("/pagead/") || low.contains("yandex.ru/metrika")
    }

    private fun isDecoyManifest(url: String): Boolean {
        val low = url.lowercase()
        return DECOY_PATH_PATTERNS.any { low.contains(it) }
    }

    private fun folderOf(url: String): String =
        url.substringBefore("?").substringBefore("#").substringBeforeLast("/")

    private fun emptyTextResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private fun CapturedManifest.toExtractedStream(serverName: String): ExtractedStream =
        ExtractedStream(
            serverName = serverName,
            url = url,
            streamType = resolveStreamType(url),
            userAgent = userAgent,
            origin = origin,
            referer = referer,
        )

    private const val CURRENT_SERVER_JS = """
        (function () {
            var btn = Array.prototype.find.call(
                document.querySelectorAll('button, [role=button]'),
                function (el) { return /Quality/i.test(el.textContent || ''); }
            );
            return btn ? ((btn.textContent || '').split('·')[1] || '').trim() : '';
        })();
    """

    private const val OPEN_MENU_JS = """
        (function () {
            var btn = Array.prototype.find.call(
                document.querySelectorAll('button, [role=button]'),
                function (el) { return /Quality/i.test(el.textContent || ''); }
            );
            if (!btn) return 'no menu';
            btn.click();
            return 'opened';
        })();
    """

    private const val LIST_SERVERS_JS = """
        (function () {
            var out = [];
            Array.prototype.forEach.call(
                document.querySelectorAll('button, [role=button], [role=menuitem], [role=option], [role=radio], li, label'),
                function (el) {
                    if (el.offsetParent === null) return;
                    var text = (el.textContent || '').trim().split(/\s+/).join(' ');
                    var m = text.match(/^(.+?)\s*(Live|Online|Offline)$/);
                    if (m) {
                        var name = m[1].trim();
                        if (out.every(function (item) { return item.name !== name; })) {
                            out.push({ name: name, status: m[2] });
                        }
                    }
                }
            );
            return JSON.stringify(out);
        })();
    """

    private const val PICK_SERVER_JS = """
        (function () {
            var target = __NAME__;
            var entry = Array.prototype.find.call(
                document.querySelectorAll('button, [role=button], [role=menuitem], [role=option], [role=radio], li, label'),
                function (el) {
                    return el.offsetParent !== null && (el.textContent || '').trim().indexOf(target) === 0;
                }
            );
            if (entry) { entry.click(); return 'picked'; }
            var btn = Array.prototype.find.call(
                document.querySelectorAll('button, [role=button]'),
                function (el) { return /Quality/i.test(el.textContent || ''); }
            );
            if (btn) { btn.click(); return 'opening'; }
            return 'no menu';
        })();
    """
}
