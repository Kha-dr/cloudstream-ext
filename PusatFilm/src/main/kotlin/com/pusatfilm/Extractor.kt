package com.pusatfilm

import android.util.Base64
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.base64Decode
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.nicehttp.JsonAsString
import org.json.JSONObject
import java.net.URLEncoder

open class KotakAjaib : ExtractorApi() {
    override val name = "KotakAjaib"
    override val mainUrl = "https://kotakajaib.me"
    override val requiresReferer = true

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val share = SHARE_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return
        val embedUrl = "$mainUrl/embed/$share"
        val requestReferer = referer?.takeIf { it.isNotBlank() } ?: "$mainUrl/"

        val embedDoc = app.get(
            embedUrl,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Referer" to requestReferer,
            ),
        ).document

        val kp = embedDoc.selectFirst("#kp")
        if (kp == null) {
            // Legacy dropdown-server fallback if encountered
            val legacyFrames = embedDoc.select("ul#dropdown-server li a[data-frame]")
            for (el in legacyFrames) {
                val encoded = el.attr("data-frame").trim()
                if (encoded.isBlank()) continue
                val decodedUrl = runCatching { base64Decode(encoded).trim() }.getOrNull() ?: continue
                if (decodedUrl.isNotBlank()) {
                    loadExtractor(decodedUrl, "$mainUrl/", subtitleCallback, callback)
                }
            }
            return
        }

        val token = kp.attr("data-token").ifBlank { null } ?: return
        val rawProviders = kp.select("button[data-p]")
            .map { it.attr("data-p").trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .ifEmpty { listOf("hydrax", "gdriveplayer") }

        // Skip providers gated by interactive Turnstile/CAPTCHA verification
        val providers = rawProviders
            .filterNot { it.contains("vikingfile", ignoreCase = true) }
            .sortedWith(
                compareByDescending<String> {
                    it.contains("hydrax", ignoreCase = true) || it.contains("abyss", ignoreCase = true)
                }.thenByDescending {
                    it.contains("gdriveplayer", ignoreCase = true)
                },
            )

        val encodedToken = URLEncoder.encode(token, "UTF-8")
        for (provider in providers) {
            try {
                val sourceUrl = "$mainUrl/embed/$share/source/$provider?t=$encodedToken"
                val responseText = app.get(
                    sourceUrl,
                    headers = mapOf(
                        "User-Agent" to USER_AGENT,
                        "Referer" to embedUrl,
                        "X-Requested-With" to "XMLHttpRequest",
                    ),
                ).text

                var targetUrl = JSONObject(responseText).optString("u").trim()
                if (targetUrl.isBlank()) continue
                if (targetUrl.startsWith("//")) {
                    targetUrl = "https:$targetUrl"
                }

                val handled = loadExtractor(targetUrl, embedUrl, subtitleCallback, callback)
                if (!handled && isHydraXUrl(targetUrl)) {
                    PlayHydraX().getUrl(targetUrl, embedUrl, subtitleCallback, callback)
                }
            } catch (_: Exception) {
                // Continue trying remaining mirror providers
            }
        }
    }

    companion object {
        internal val SHARE_REGEX = Regex("""kotakajaib\.me/(?:embed|file)/([a-zA-Z0-9_-]+)""")

        internal fun isHydraXUrl(url: String): Boolean {
            return url.contains("playhydrax.com", ignoreCase = true) ||
                url.contains("abyssplayer.com", ignoreCase = true) ||
                url.contains("abysscdn", ignoreCase = true)
        }
    }
}

class AbyssPlayer : PlayHydraX() {
    override val name = "Abyss"
    override val mainUrl = "https://abyssplayer.com"
}

open class PlayHydraX : ExtractorApi() {
    override val name = "HydraX"
    override val mainUrl = "https://playhydrax.com"
    override val requiresReferer = true

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val html = app.get(
            url,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Referer" to (referer?.takeIf { it.isNotBlank() } ?: "$mainUrl/"),
            ),
        ).text

        val encodedDatas = DATAS_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return
        extractSubtitlesFromDatas(encodedDatas, subtitleCallback)

        val payload = JSONObject().put("text", encodedDatas).toString()
        val decodedText = app.post(
            "https://enc-dec.app/api/dec-abyss",
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Content-Type" to "application/json",
                "Origin" to "https://playhydrax.com",
                "Referer" to "https://playhydrax.com/",
            ),
            json = JsonAsString(payload),
        ).text

        val sources = JSONObject(decodedText)
            .optJSONObject("result")
            ?.optJSONArray("sources")
            ?: return

        for (i in 0 until sources.length()) {
            val srcObj = sources.optJSONObject(i) ?: continue
            if (!srcObj.optBoolean("status", true)) continue
            val srcUrl = srcObj.optString("url").trim()
            if (srcUrl.isBlank() || !srcUrl.startsWith("http")) continue

            val label = srcObj.optString("type").trim()
            val qualityValue = parseQuality(label)
            val linkName = if (label.isNotBlank()) "$name $label" else name

            callback(
                newExtractorLink(
                    source = name,
                    name = linkName,
                    url = srcUrl,
                    type = ExtractorLinkType.VIDEO,
                ) {
                    this.quality = qualityValue
                    this.referer = "https://abyssplayer.com/"
                    this.headers = mapOf("Referer" to "https://abyssplayer.com/")
                },
            )
        }
    }

    private suspend fun extractSubtitlesFromDatas(
        encodedDatas: String,
        subtitleCallback: (SubtitleFile) -> Unit,
    ) {
        try {
            val rawBytes = Base64.decode(encodedDatas, Base64.DEFAULT)
            val json = JSONObject(String(rawBytes, Charsets.ISO_8859_1))
            val md5Id = json.optString("md5_id")
            if (md5Id.isBlank()) return

            val subs = json.optJSONObject("config")?.optJSONArray("subtitles") ?: return
            for (i in 0 until subs.length()) {
                val subObj = subs.optJSONObject(i) ?: continue
                val slug = subObj.optString("slug").trim()
                if (slug.isBlank()) continue
                val ext = subObj.optString("type", "srt").ifBlank { "srt" }
                val rawLang = subObj.optString("lang", "id").ifBlank { "id" }
                val langLabel = when (rawLang.lowercase()) {
                    "id", "ind", "indonesian", "indonesia" -> "Indonesian"
                    "en", "eng", "english" -> "English"
                    "ms", "may", "malay" -> "Malay"
                    else -> rawLang
                }
                subtitleCallback(
                    newSubtitleFile(
                        lang = langLabel,
                        url = "https://cdn.iamcdn.net/subtitle/$md5Id/$slug.$ext",
                    ),
                )
            }
        } catch (_: Exception) {
            // Subtitle metadata may be absent or differently formatted
        }
    }

    private fun parseQuality(type: String): Int {
        return when {
            type.contains("2160") || type.contains("4k", ignoreCase = true) -> Qualities.P2160.value
            type.contains("1440") -> Qualities.P1440.value
            type.contains("1080") || type.equals("Origin", ignoreCase = true) -> Qualities.P1080.value
            type.contains("720") -> Qualities.P720.value
            type.contains("480") -> Qualities.P480.value
            type.contains("360") -> Qualities.P360.value
            type.contains("240") -> Qualities.P240.value
            else -> Qualities.Unknown.value
        }
    }

    companion object {
        private val DATAS_REGEX = Regex("""(?:const|var|let)\s+datas\s*=\s*["']([^"']*)["']""")
    }
}
