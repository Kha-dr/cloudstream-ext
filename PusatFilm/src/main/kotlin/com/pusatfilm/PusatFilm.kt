package com.pusatfilm

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.fixUrl
import com.lagradost.cloudstream3.fixUrlNull
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.nicehttp.JsonAsString
import org.json.JSONArray
import org.jsoup.nodes.Element
import java.net.URLEncoder

class PusatFilm : MainAPI() {
    override var mainUrl = "https://new1.pusatfilm21info.com"
    override var name = "PusatFilm"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.AsianDrama)

    private fun baseHeaders(): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Referer" to "$mainUrl/",
    )

    override val mainPage = mainPageOf(
        "movie?sort=release" to "Film Terbaru",
        "series?sort=release" to "Serial TV Terbaru",
        "movie?sort=popular" to "Film Populer",
        "series?sort=popular" to "Serial Populer",
        "movie?sort=rating" to "Rating Tertinggi",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val base = fixUrl(request.data)
        val url = if (page <= 1) {
            base
        } else if (base.contains("?")) {
            "$base&page=$page"
        } else {
            "$base?page=$page"
        }

        val doc = app.get(url, headers = baseHeaders()).document
        val seenUrls = mutableSetOf<String>()
        val items = doc.select(
            ".card-grid a[href*='/movie/'], .card-grid a[href*='/series/'], a[href*='/movie/'], a[href*='/series/']",
        ).mapNotNull { el ->
            if (el.parents().any { it.attr("aria-roledescription") == "slide" }) return@mapNotNull null
            val href = el.attr("href").trim()
            if (href.isBlank() || !seenUrls.add(href)) return@mapNotNull null
            if (el.selectFirst("img") == null) return@mapNotNull null
            el.toSearchResponse()
        }

        return newHomePageResponse(request, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val doc = app.get("$mainUrl/search?q=$encoded", headers = baseHeaders()).document
        val seenUrls = mutableSetOf<String>()
        return doc.select("a[href*='/movie/'], a[href*='/series/']").mapNotNull { el ->
            val href = el.attr("href").trim()
            if (href.isBlank() || !seenUrls.add(href)) return@mapNotNull null
            if (el.selectFirst("img") == null) return@mapNotNull null
            el.toSearchResponse()
        }
    }

    private fun Element.toSearchResponse(): SearchResponse? {
        val rawHref = attr("href").trim()
        if (rawHref.isBlank() || rawHref.startsWith("#")) return null
        val href = fixUrlNull(rawHref) ?: return null

        val img = selectFirst("img")
        val poster = img?.attr("src")?.takeIf { it.isNotBlank() && !it.startsWith("data:") }
            ?: img?.attr("data-src")?.takeIf { it.isNotBlank() }
            ?: img?.attr("data-lazy-src")?.takeIf { it.isNotBlank() }

        val titleEl = selectFirst("h2, h3, h4, p.truncate, p[class*='text-text-primary']")
        val rawTitle = titleEl?.text()?.ifBlank { null }
            ?: img?.attr("alt")?.ifBlank { null }
            ?: text().trim()

        var title = cleanTitle(rawTitle)
        if (title.isBlank() || title.equals("Film", ignoreCase = true) || title.equals("Serial", ignoreCase = true)) {
            val alt = img?.attr("alt")?.ifBlank { null }
            if (!alt.isNullOrBlank() && !alt.equals("Film", ignoreCase = true) && !alt.equals("Serial", ignoreCase = true)) {
                title = cleanTitle(alt)
            }
        }
        if (title.isBlank()) return null

        val resolvedPoster = poster?.let { fixUrlNull(it) }
        return if (href.contains("/series/")) {
            newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
                this.posterUrl = resolvedPoster
            }
        } else {
            newMovieSearchResponse(title, href, TvType.Movie) {
                this.posterUrl = resolvedPoster
            }
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val doc = app.get(url, headers = baseHeaders()).document

        val rawTitle = doc.selectFirst("h1 img[alt]")?.attr("alt")?.ifBlank { null }
            ?: doc.selectFirst("h1 span[class*='text-4xl'], h1 span[class*='font-black']")?.text()?.ifBlank { null }
            ?: doc.selectFirst("h1")?.text()?.ifBlank { null }
            ?: doc.selectFirst("meta[property='og:title']")?.attr("content")?.ifBlank { null }
            ?: return null
        val title = cleanTitle(rawTitle).ifBlank { return null }

        val pageHtml = doc.html()

        val poster = doc.selectFirst("meta[property='og:image']")?.attr("content")?.ifBlank { null }
            ?: doc.selectFirst("img[src*='tmdb.org']")?.attr("src")?.ifBlank { null }
            ?: doc.selectFirst("img.poster")?.attr("src")?.ifBlank { null }
            ?: POSTER_PATH_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)?.let { "https://image.tmdb.org/t/p/w500$it" }

        val backdrop = doc.selectFirst("meta[property='og:image']")?.attr("content")?.ifBlank { null }

        val plot = doc.selectFirst("meta[property='og:description']")?.attr("content")?.trim()
            ?: doc.selectFirst("p.leading-relaxed, .synopsis, [itemprop='description']")?.text()?.trim()

        val year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: YEAR_REGEX.find(doc.select(".text-sm, .meta").text())?.groupValues?.getOrNull(1)?.toIntOrNull()

        val tags = doc.select("a[href*='/genre/']")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }

        val voteAvg = VOTE_AVG_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val score = Score.from10(voteAvg)

        val isSeries = url.contains("/series/")
        return if (isSeries) {
            val seriesSlug = url.substringAfter("/series/").substringBefore("/").substringBefore("?")
            val rscEpisodes = extractSeasonsFromNextData(pageHtml, seriesSlug)

            val episodes = if (rscEpisodes.isNotEmpty()) {
                rscEpisodes
            } else {
                doc.select("a[href*='/season/'][href*='/episode/']").mapNotNull { a ->
                    val epHref = a.attr("href").ifBlank { return@mapNotNull null }
                    val epUrl = fixUrlNull(epHref) ?: return@mapNotNull null
                    val epText = a.text().trim()

                    val sMatch = SEASON_URL_REGEX.find(epHref) ?: SEASON_TEXT_REGEX.find(epText)
                    val eMatch = EPISODE_URL_REGEX.find(epHref) ?: EPISODE_TEXT_REGEX.find(epText)

                    val sNum = sMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
                    val eNum = eMatch?.groupValues?.getOrNull(1)?.toIntOrNull()

                    val titleMatch = DURATION_TITLE_REGEX.find(epText)?.groupValues?.getOrNull(1)?.trim()
                    val rawEpName = titleMatch?.ifBlank { null }
                        ?: (if (eNum != null) "Episode $eNum" else epText.ifBlank { "Episode" })

                    newEpisode(epUrl) {
                        this.name = cleanTitle(rawEpName).ifBlank { "Episode ${eNum ?: 1}" }
                        this.season = sNum
                        this.episode = eNum
                    }
                }
            }.ifEmpty {
                listOf(
                    newEpisode(url) {
                        this.name = "Episode 1"
                        this.season = 1
                        this.episode = 1
                    },
                )
            }

            val seriesType = if (
                tags.any {
                    it.equals("Drakor", ignoreCase = true) ||
                        it.equals("K-Drama", ignoreCase = true) ||
                        it.equals("Asian Drama", ignoreCase = true)
                }
            ) {
                TvType.AsianDrama
            } else {
                TvType.TvSeries
            }

            newTvSeriesLoadResponse(title, url, seriesType, episodes) {
                this.posterUrl = poster?.let { fixUrlNull(it) }
                this.backgroundPosterUrl = backdrop?.let { fixUrlNull(it) }
                this.plot = plot
                this.year = year
                this.tags = tags
                this.score = score
            }
        } else {
            newMovieLoadResponse(title, url, TvType.Movie, url) {
                this.posterUrl = poster?.let { fixUrlNull(it) }
                this.backgroundPosterUrl = backdrop?.let { fixUrlNull(it) }
                this.plot = plot
                this.year = year
                this.tags = tags
                this.score = score
            }
        }
    }

    private fun extractSeasonsFromNextData(html: String, seriesSlug: String): List<Episode> {
        for (match in NEXT_PUSH_REGEX.findAll(html)) {
            val rawChunk = match.groupValues[1]
            if (!rawChunk.contains("seasons") || !rawChunk.contains("seriesSlug")) continue

            val unescaped = rawChunk.replace("\\\"", "\"").replace("\\\\", "\\")
            val seasonsIdx = unescaped.indexOf("\"seasons\":[")
            if (seasonsIdx == -1) continue

            val start = seasonsIdx + "\"seasons\":".length
            val end = findMatchingArrayEnd(unescaped, start)
            if (end == -1) continue

            try {
                val seasonsArray = JSONArray(unescaped.substring(start, end))
                val episodes = mutableListOf<Episode>()

                for (sIdx in 0 until seasonsArray.length()) {
                    val seasonObj = seasonsArray.optJSONObject(sIdx) ?: continue
                    val sNum = seasonObj.optInt("number", sIdx + 1)
                    val episodesArray = seasonObj.optJSONArray("episodes") ?: continue

                    for (eIdx in 0 until episodesArray.length()) {
                        val epObj = episodesArray.optJSONObject(eIdx) ?: continue
                        val eNum = epObj.optInt("number", eIdx + 1)
                        val rawEpName = epObj.optString("name", "").ifBlank { "Episode $eNum" }
                        val epName = cleanTitle(rawEpName).ifBlank { "Episode $eNum" }
                        val epOverview = epObj.optString("overview", "").ifBlank { null }
                        val stillPath = epObj.optString("stillPath", "")
                        val stillUrl = if (stillPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$stillPath" else null
                        val embedUrl = epObj.optString("embedUrl", "").trim()

                        val baseEpUrl = fixUrl("/series/$seriesSlug/season/$sNum/episode/$eNum")
                        val epData = if (embedUrl.isNotBlank()) "$baseEpUrl#embedUrl=$embedUrl" else baseEpUrl

                        episodes.add(
                            newEpisode(epData) {
                                this.name = epName
                                this.season = sNum
                                this.episode = eNum
                                this.posterUrl = stillUrl
                                this.description = epOverview
                            },
                        )
                    }
                }
                if (episodes.isNotEmpty()) return episodes
            } catch (_: Exception) {
                // Try subsequent Next.js flight chunks
            }
        }
        return emptyList()
    }

    private fun findMatchingArrayEnd(input: String, startIndex: Int): Int {
        var depth = 0
        var inString = false
        var escape = false
        for (i in startIndex until input.length) {
            val c = input[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\') {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '[') {
                    depth++
                } else if (c == ']') {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
        }
        return -1
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val refererUrl = data.substringBefore("#")
        var foundAny = false
        val trackingCallback: (ExtractorLink) -> Unit = { link ->
            foundAny = true
            callback(link)
        }

        val embedFromData = EMBED_FRAGMENT_REGEX.find(data)?.groupValues?.getOrNull(1)
        if (!embedFromData.isNullOrBlank()) {
            dispatchEmbedUrl(embedFromData, refererUrl, subtitleCallback, trackingCallback)
            if (foundAny) return true
        }

        val pageText = try {
            app.get(refererUrl, headers = baseHeaders()).text
        } catch (_: Exception) {
            ""
        }
        if (pageText.isBlank()) return foundAny

        val unescaped = pageText.replace("\\\"", "\"").replace("\\/", "/")

        val activeShare = ACTIVE_KOTAK_SHARE_REGEX.find(unescaped)?.groupValues?.getOrNull(1)
        val shares = if (!activeShare.isNullOrBlank()) {
            listOf(activeShare)
        } else {
            KotakAjaib.SHARE_REGEX.findAll(unescaped)
                .map { it.groupValues[1] }
                .distinct()
                .take(2)
                .toList()
        }

        for (share in shares) {
            dispatchEmbedUrl(
                embedUrl = "https://kotakajaib.me/embed/$share",
                refererUrl = refererUrl,
                subtitleCallback = subtitleCallback,
                callback = trackingCallback,
            )
        }

        if (shares.isEmpty()) {
            val gateMatch = GATE_REGEX.find(unescaped) ?: TITLE_EPISODE_IDS_REGEX.find(unescaped)
            val titleId = gateMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            val episodeId = gateMatch?.groupValues?.getOrNull(2)?.toIntOrNull()
            if (titleId != null && episodeId != null) {
                try {
                    val actionRes = app.post(
                        refererUrl,
                        headers = mapOf(
                            "User-Agent" to USER_AGENT,
                            "Next-Action" to NEXT_ACTION_GATE_ID,
                            "Content-Type" to "application/json",
                            "Accept" to "text/x-component",
                        ),
                        json = JsonAsString("[$titleId,$episodeId]"),
                    ).text

                    val actionEmbed = EMBED_URL_JSON_REGEX.find(actionRes)?.groupValues?.getOrNull(1)
                    if (!actionEmbed.isNullOrBlank()) {
                        dispatchEmbedUrl(actionEmbed, refererUrl, subtitleCallback, trackingCallback)
                    }
                } catch (_: Exception) {
                    // Continue to inspect other embed URLs
                }
            }
        }

        val otherEmbeds = EMBED_URL_ANY_REGEX.findAll(unescaped)
            .map { it.groupValues[1] }
            .filter { !it.contains("kotakajaib.me", ignoreCase = true) }
            .distinct()
            .toList()

        for (embedUrl in otherEmbeds) {
            dispatchEmbedUrl(embedUrl, refererUrl, subtitleCallback, trackingCallback)
        }

        return foundAny
    }

    private suspend fun dispatchEmbedUrl(
        embedUrl: String,
        refererUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val normalized = if (embedUrl.startsWith("//")) "https:$embedUrl" else embedUrl
        val handled = loadExtractor(normalized, refererUrl, subtitleCallback, callback)
        if (!handled) {
            when {
                normalized.contains("kotakajaib.me", ignoreCase = true) -> {
                    KotakAjaib().getUrl(normalized, refererUrl, subtitleCallback, callback)
                }
                KotakAjaib.isHydraXUrl(normalized) -> {
                    PlayHydraX().getUrl(normalized, refererUrl, subtitleCallback, callback)
                }
            }
        }
    }

    private fun cleanTitle(raw: String): String {
        return raw
            .replace(Regex("""^Nonton\s+(?:Film|Serial)?\s*(?:sub\s*indo(?:nesia)?)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:sub\s*indo(?:nesia)?|subtitle\s*indonesia)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[|/]\s*PUSATFILM21.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '|', '/')
            .trim()
    }

    companion object {
        private const val NEXT_ACTION_GATE_ID = "60a2b66e983b238072e46c78cb7ec6ecf3696283d1"

        private val POSTER_PATH_REGEX = Regex(""""posterPath"\s*:\s*"([^"\\]+)"""")
        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val VOTE_AVG_REGEX = Regex(""""voteAverage"\s*:\s*"([0-9.]+)"""")
        private val SEASON_URL_REGEX = Regex("""/season/(\d+)""", RegexOption.IGNORE_CASE)
        private val SEASON_TEXT_REGEX = Regex("""S(\d+)""", RegexOption.IGNORE_CASE)
        private val EPISODE_URL_REGEX = Regex("""/episode/(\d+)""", RegexOption.IGNORE_CASE)
        private val EPISODE_TEXT_REGEX = Regex("""E(\d+)""", RegexOption.IGNORE_CASE)
        private val DURATION_TITLE_REGEX = Regex("""\b\d+m\s*(.+)$""")
        private val NEXT_PUSH_REGEX = Regex("""self\.__next_f\.push\(\[1,"([\s\S]*?)"\]\)""")
        private val EMBED_FRAGMENT_REGEX = Regex("""#embedUrl=(https?://[^\s&]+)""")
        private val ACTIVE_KOTAK_SHARE_REGEX = Regex("""["']embedUrl["']:\s*["']https?://kotakajaib\.me/(?:embed|file)/([a-zA-Z0-9_-]+)""")
        private val GATE_REGEX = Regex(""""gate"\s*:\s*\{"titleId"\s*:\s*(\d+)\s*,\s*"episodeId"\s*:\s*(\d+)\}""")
        private val TITLE_EPISODE_IDS_REGEX = Regex(""""titleId"\s*:\s*(\d+)\s*,\s*"episodeId"\s*:\s*(\d+)""")
        private val EMBED_URL_JSON_REGEX = Regex(""""embedUrl"\s*:\s*"([^"]+)"""")
        private val EMBED_URL_ANY_REGEX = Regex("""["']embedUrl["']:\s*["'](https?://[^"']+)["']""")
    }
}
