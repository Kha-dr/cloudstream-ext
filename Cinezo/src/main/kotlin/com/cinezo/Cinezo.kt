package com.cinezo

import android.util.Log
import android.webkit.CookieManager
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getImdbId
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.metaproviders.TmdbLink
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class Cinezo : TmdbProvider() {
    override var name = "Cinezo"
    override var mainUrl = "https://cinezo.st"
    override var lang = "en"
    override val hasMainPage = true
    override val useMetaLoadResponse = true
    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries,
        TvType.Anime,
        TvType.AnimeMovie,
    )

    private val showImdbCache = ConcurrentHashMap<Int, String>()

    override suspend fun load(url: String): LoadResponse? {
        val response = super.load(url) ?: return null
        if (response is TvSeriesLoadResponse) {
            val tmdbId = TMDB_TV_ID_REGEX.find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val showImdbId = response.getImdbId()?.takeIf { it.startsWith("tt") }
            if (showImdbId != null) {
                if (tmdbId != null) {
                    showImdbCache[tmdbId] = showImdbId
                }
                // TmdbProvider puts episode.externalIds?.imdbId first in TmdbLink; replace with
                // the show-level IMDb ID so OpenSubtitles v3 series queries match properly.
                response.episodes.forEach { episode ->
                    val link = tryParseJson<TmdbLink>(episode.data)
                    if (link != null && link.imdbID != showImdbId) {
                        episode.data = link.copy(imdbID = showImdbId).toJson()
                    }
                }
            }
        }
        return response
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val link = tryParseJson<TmdbLink>(data) ?: return false
        val tmdbId = link.tmdbID ?: return false
        val isSeries = link.season != null && link.episode != null

        val playerUrl = if (isSeries) {
            "$PLAYER_URL/embed/tv/$tmdbId/${link.season}/${link.episode}"
        } else {
            "$PLAYER_URL/embed/movie/$tmdbId"
        }

        val streams = coroutineScope {
            launch {
                val showImdbId = if (isSeries) resolveShowImdbId(tmdbId, link.imdbID) else link.imdbID
                OpenSubtitlesHelper.fetchSubtitles(
                    link = link,
                    showImdbId = showImdbId,
                    subtitleCallback = subtitleCallback,
                )
            }

            try {
                CinezoPlayerExtractor.extractStreams(
                    playerUrl = playerUrl,
                    refererUrl = "$mainUrl/",
                )
            } catch (e: Exception) {
                Log.d(TAG, "Stream extraction failed: ${e.message}")
                emptyList()
            }
        }

        streams.forEach { stream ->
            val headers = buildMap {
                stream.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                stream.origin?.takeIf { it.isNotBlank() && it != "null" }?.let { put("Origin", it) }
                runCatching { CookieManager.getInstance().getCookie(stream.url) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { put("Cookie", it) }
            }

            callback(
                newExtractorLink(
                    source = name,
                    name = "$name ${stream.serverName}",
                    url = stream.url,
                    type = stream.streamType,
                ) {
                    this.referer = stream.referer.orEmpty()
                    this.headers = headers
                    this.quality = Qualities.Unknown.value
                }
            )
        }

        Log.d(TAG, "Emitted ${streams.size} stream(s) for tmdbId=$tmdbId")
        return streams.isNotEmpty()
    }

    private suspend fun resolveShowImdbId(tmdbId: Int, fallbackImdbId: String?): String? {
        showImdbCache[tmdbId]?.let { return it }

        val fetched = runCatching {
            app.get(
                "$TMDB_API_URL/tv/$tmdbId/external_ids",
                params = mapOf("api_key" to TMDB_API_KEY),
            ).parsedSafe<TmdbExternalIds>()?.imdbId?.takeIf { it.startsWith("tt") }
        }.getOrNull()

        if (fetched != null) {
            showImdbCache[tmdbId] = fetched
            return fetched
        }
        return fallbackImdbId?.takeIf { it.startsWith("tt") }
    }

    companion object {
        private const val TAG = "Cinezo"
        private const val PLAYER_URL = "https://player.cinezo.live"
        private const val TMDB_API_URL = "https://api.themoviedb.org/3"
        private const val TMDB_API_KEY = "e6333b32409e02a4a6eba6fb7ff866bb"
        private val TMDB_TV_ID_REGEX = Regex("""themoviedb\.org/tv/(\d+)""")
    }
}
