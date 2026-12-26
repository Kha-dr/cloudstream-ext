package com.torlink

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class Torlink : MainAPI() {
    override var mainUrl = "https://www.themoviedb.org"
    override var name = "Torlink"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = true
    override val hasDownloadSupport = false
    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries,
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.Torrent,
    )

    companion object {
        private const val TMDB_API = "https://api.themoviedb.org/3"
        private const val TMDB_API_KEY = "e6333b32409e02a4a6eba6fb7ff866bb"
        private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p"
        private const val RAW_PREFIX = "torlink://raw?"
    }

    override val mainPage = mainPageOf(
        "trending/movie/week" to "Trending Movies",
        "trending/tv/week" to "Trending TV Shows",
        "discover/tv?with_genres=16&with_original_language=ja&sort_by=popularity.desc" to "Popular Anime",
        "movie/now_playing" to "Now Playing Movies",
        "movie/popular" to "Popular Movies",
        "tv/popular" to "Popular TV Shows",
        "movie/top_rated" to "Top Rated Movies",
        "discover/tv?with_genres=16&with_original_language=ja&sort_by=vote_average.desc&vote_count.gte=200" to "Top Rated Anime",
    )

    private fun imageUrl(path: String?, size: String = "w500"): String? {
        if (path.isNullOrBlank()) return null
        return "$TMDB_IMAGE_BASE/$size$path"
    }

    private fun tmdbItemUrl(id: Int, isTv: Boolean): String =
        if (isTv) "$mainUrl/tv/$id" else "$mainUrl/movie/$id"

    private suspend inline fun <reified T : Any> tmdbGet(
        endpoint: String,
        params: Map<String, String> = emptyMap(),
    ): T? {
        val base = if (endpoint.startsWith("/")) endpoint else "/$endpoint"
        val sep = if (base.contains("?")) "&" else "?"
        val query = buildList {
            add("api_key=$TMDB_API_KEY")
            add("language=en-US")
            params.forEach { (k, v) -> add("$k=${MagnetUtils.urlEncode(v)}") }
        }.joinToString("&")
        return runCatching {
            app.get("$TMDB_API$base$sep$query", timeout = 12L).parsedSafe<T>()
        }.getOrNull()
    }

    private fun TmdbMediaItem.toSearchResponse(forceTv: Boolean? = null): SearchResponse? {
        val itemId = id ?: return null
        val title = displayTitle().takeIf { it.isNotBlank() } ?: return null
        if (mediaType == "person") return null

        val isTv = forceTv ?: isTvMedia()
        val isAnime = isAnimeMedia()
        val url = tmdbItemUrl(itemId, isTv)
        val poster = imageUrl(posterPath)
        val score = Score.from10(voteAverage)
        val itemYear = releaseYear()

        return if (isTv) {
            val type = if (isAnime) TvType.Anime else TvType.TvSeries
            newTvSeriesSearchResponse(title, url, type) {
                this.posterUrl = poster
                this.year = itemYear
                this.score = score
            }
        } else {
            val type = if (isAnime) TvType.AnimeMovie else TvType.Movie
            newMovieSearchResponse(title, url, type) {
                this.posterUrl = poster
                this.year = itemYear
                this.score = score
            }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val path = request.data
        val forceTv = when {
            path.contains("/tv") || path.startsWith("tv/") -> true
            path.contains("/movie") || path.startsWith("movie/") -> false
            else -> null
        }

        val resp = tmdbGet<TmdbPageResponse>(path, mapOf("page" to page.toString()))
        val items = resp?.results.orEmpty().mapNotNull { it.toSearchResponse(forceTv) }
        val hasNext = page < (resp?.totalPages ?: 1)
        return newHomePageResponse(HomePageList(request.name, items), hasNext)
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = search(query)

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Power-user escape hatch: prefixing with "raw:" searches torrent indexers directly
        if (trimmed.startsWith("raw:", ignoreCase = true)) {
            val rawQuery = trimmed.substringAfter(":").trim()
            return searchRawTorrents(rawQuery)
        }

        val tmdbResults = tmdbGet<TmdbPageResponse>(
            "search/multi",
            mapOf("query" to trimmed, "include_adult" to "false"),
        )?.results.orEmpty().mapNotNull { it.toSearchResponse() }

        if (tmdbResults.isNotEmpty()) return tmdbResults
        return searchRawTorrents(trimmed)
    }

    private suspend fun searchRawTorrents(query: String): List<SearchResponse> {
        val torrents = TorlinkSources.rawSearch(query)
        return torrents.map { result ->
            val payload = TorlinkPayload(
                title = result.name,
                rawMagnet = result.magnet,
                rawName = result.name,
                rawSource = result.source,
                rawSizeBytes = result.sizeBytes,
                rawSeeders = result.seeders,
            )
            val encodedPayload = MagnetUtils.urlEncode(payload.toJson())
            newMovieSearchResponse(
                MagnetUtils.formatDisplayName(result),
                "$RAW_PREFIX$encodedPayload",
                TvType.Torrent,
            )
        }
    }

    override suspend fun load(url: String): LoadResponse {
        if (url.startsWith(RAW_PREFIX)) {
            val encoded = url.removePrefix(RAW_PREFIX)
            val decoded = java.net.URLDecoder.decode(encoded, "UTF-8")
            val payload = parseJson<TorlinkPayload>(decoded)
            return newMovieLoadResponse(
                payload.rawName ?: payload.title,
                url,
                TvType.Torrent,
                payload.toJson(),
            ) {
                val sizeStr = MagnetUtils.formatSize(payload.rawSizeBytes ?: 0L)
                val seedStr = payload.rawSeeders?.let { "Seeders: $it" }.orEmpty()
                val srcStr = payload.rawSource?.let { "Source: $it" }.orEmpty()
                this.plot = listOf(srcStr, sizeStr, seedStr).filter { it.isNotBlank() }.joinToString(" • ")
            }
        }

        val match = Regex("""themoviedb\.org/(movie|tv)/(\d+)""").find(url)
            ?: throw ErrorLoadingException("Invalid Torlink URL")
        val isTv = match.groupValues[1].equals("tv", ignoreCase = true)
        val tmdbId = match.groupValues[2].toIntOrNull()
            ?: throw ErrorLoadingException("Invalid TMDB ID")

        return if (isTv) loadTv(tmdbId, url) else loadMovie(tmdbId, url)
    }

    private suspend fun loadMovie(tmdbId: Int, url: String): LoadResponse {
        val detail = tmdbGet<TmdbMovieDetail>(
            "movie/$tmdbId",
            mapOf("append_to_response" to "external_ids,videos,credits,recommendations"),
        ) ?: throw ErrorLoadingException("Failed to load movie metadata")

        val title = detail.title ?: detail.originalTitle ?: "Unknown"
        val year = detail.releaseDate?.take(4)?.toIntOrNull()
        val imdbId = detail.imdbId ?: detail.externalIds?.imdbId
        val isAnime = detail.originalLanguage.equals("ja", ignoreCase = true) &&
            detail.genres.orEmpty().any { it.id == 16 }

        val payload = TorlinkPayload(
            tmdbId = tmdbId,
            imdbId = imdbId,
            title = title,
            originalTitle = detail.originalTitle,
            year = year,
            isTv = false,
            isAnime = isAnime,
        )

        val trailers = detail.videos?.results.orEmpty()
            .filter { it.site.equals("YouTube", ignoreCase = true) && !it.key.isNullOrBlank() }
            .sortedByDescending { it.type.equals("Trailer", ignoreCase = true) }
            .map { "https://www.youtube.com/watch?v=${it.key}" }

        return newMovieLoadResponse(
            title,
            url,
            if (isAnime) TvType.AnimeMovie else TvType.Movie,
            payload.toJson(),
        ) {
            posterUrl = imageUrl(detail.posterPath, "w780")
            backgroundPosterUrl = imageUrl(detail.backdropPath, "original")
            this.year = year
            plot = detail.overview
            duration = detail.runtime
            score = Score.from10(detail.voteAverage)
            tags = detail.genres?.mapNotNull { it.name }
            addImdbId(imdbId)
            addTrailer(trailers)
            addActors(
                detail.credits?.cast.orEmpty().take(15).mapNotNull { c ->
                    val actorName = c.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    Pair(Actor(actorName, imageUrl(c.profilePath, "w185")), c.character)
                }
            )
            recommendations = detail.recommendations?.results.orEmpty()
                .mapNotNull { it.toSearchResponse(forceTv = false) }
        }
    }

    private suspend fun loadTv(tmdbId: Int, url: String): LoadResponse {
        val detail = tmdbGet<TmdbTvDetail>(
            "tv/$tmdbId",
            mapOf("append_to_response" to "external_ids,videos,credits,recommendations"),
        ) ?: throw ErrorLoadingException("Failed to load series metadata")

        val title = detail.name ?: detail.originalName ?: "Unknown"
        val year = detail.firstAirDate?.take(4)?.toIntOrNull()
        val showImdbId = detail.externalIds?.imdbId
        val isAnime = detail.originalLanguage.equals("ja", ignoreCase = true) &&
            detail.genres.orEmpty().any { it.id == 16 }

        val seasonNumbers = detail.seasons.orEmpty()
            .mapNotNull { it.seasonNumber }
            .filter { it > 0 }
            .sorted()

        val seasonDetails = coroutineScope {
            seasonNumbers.map { sNum ->
                async {
                    tmdbGet<TmdbSeasonDetail>("tv/$tmdbId/season/$sNum")
                }
            }.awaitAll().filterNotNull().sortedBy { it.seasonNumber ?: Int.MAX_VALUE }
        }

        val episodes = mutableListOf<Episode>()
        var runningAbsoluteEpisode = 0
        for (season in seasonDetails) {
            val sNum = season.seasonNumber ?: continue
            for (ep in season.episodes.orEmpty()) {
                val eNum = ep.episodeNumber ?: continue
                runningAbsoluteEpisode += 1
                val epPayload = TorlinkPayload(
                    tmdbId = tmdbId,
                    imdbId = showImdbId,
                    title = title,
                    originalTitle = detail.originalName,
                    year = year,
                    isTv = true,
                    isAnime = isAnime,
                    season = sNum,
                    episode = eNum,
                    absoluteEpisode = if (isAnime) runningAbsoluteEpisode else null,
                )
                episodes += newEpisode(epPayload.toJson()) {
                    this.name = ep.name
                    this.season = sNum
                    this.episode = eNum
                    this.description = ep.overview
                    this.posterUrl = imageUrl(ep.stillPath, "w500")
                    this.score = Score.from10(ep.voteAverage)
                    this.runTime = ep.runtime
                    this.addDate(ep.airDate)
                }
            }
        }

        val trailers = detail.videos?.results.orEmpty()
            .filter { it.site.equals("YouTube", ignoreCase = true) && !it.key.isNullOrBlank() }
            .sortedByDescending { it.type.equals("Trailer", ignoreCase = true) }
            .map { "https://www.youtube.com/watch?v=${it.key}" }

        return newTvSeriesLoadResponse(
            title,
            url,
            if (isAnime) TvType.Anime else TvType.TvSeries,
            episodes,
        ) {
            posterUrl = imageUrl(detail.posterPath, "w780")
            backgroundPosterUrl = imageUrl(detail.backdropPath, "original")
            this.year = year
            plot = detail.overview
            duration = detail.episodeRunTime?.takeIf { it.isNotEmpty() }?.average()?.toInt()
            score = Score.from10(detail.voteAverage)
            tags = detail.genres?.mapNotNull { it.name }
            showStatus = when (detail.status?.lowercase()) {
                "returning series", "in production" -> ShowStatus.Ongoing
                "ended", "canceled" -> ShowStatus.Completed
                else -> null
            }
            addImdbId(showImdbId)
            addTrailer(trailers)
            addActors(
                detail.credits?.cast.orEmpty().take(15).mapNotNull { c ->
                    val actorName = c.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    Pair(Actor(actorName, imageUrl(c.profilePath, "w185")), c.character)
                }
            )
            recommendations = detail.recommendations?.results.orEmpty()
                .mapNotNull { it.toSearchResponse(forceTv = true) }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val payload = parseJson<TorlinkPayload>(data)

        // Direct magnet card from raw: search
        if (!payload.rawMagnet.isNullOrBlank()) {
            val rawName = payload.rawName ?: payload.title
            val display = MagnetUtils.formatDisplayName(
                TorrentResult(
                    infoHash = MagnetUtils.extractInfoHash(payload.rawMagnet).orEmpty(),
                    name = rawName,
                    sizeBytes = payload.rawSizeBytes ?: 0L,
                    seeders = payload.rawSeeders ?: 0,
                    source = payload.rawSource ?: "Torlink",
                    magnet = payload.rawMagnet,
                    quality = MagnetUtils.extractQuality(rawName),
                )
            )
            callback(
                newExtractorLink(
                    source = payload.rawSource ?: name,
                    name = display,
                    url = payload.rawMagnet,
                    type = ExtractorLinkType.MAGNET,
                ) {
                    this.quality = MagnetUtils.extractQuality(rawName)
                }
            )
            return true
        }

        var emittedAny = false
        coroutineScope {
            val subtitleJob = launch {
                runCatching { SubtitleFetcher.fetchSubtitles(payload, subtitleCallback) }
            }
            val torrents = TorlinkSources.searchAll(payload)
            for (torrent in torrents) {
                emittedAny = true
                callback(
                    newExtractorLink(
                        source = torrent.source,
                        name = MagnetUtils.formatDisplayName(torrent),
                        url = torrent.magnet,
                        type = ExtractorLinkType.MAGNET,
                    ) {
                        this.quality = torrent.quality
                    }
                )
            }
            subtitleJob.join()
        }

        return emittedAny
    }
}
