package com.torlink

import com.fasterxml.jackson.core.type.TypeReference
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mapper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.Locale

/**
 * Curated video torrent sources ported from github.com/baairon/torlink:
 * - Movies: YTS, The Pirate Bay (apibay), BitTorrented
 * - TV: EZTV, The Pirate Bay (apibay), BitTorrented
 * - Anime: Nyaa, SubsPlease (+ YTS/TPB/BitTorrented fallback for anime movies)
 */
object TorlinkSources {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val HTTP_TIMEOUT = 12L
    private const val MAX_RESULTS = 35
    private const val ZERO_HASH = "0000000000000000000000000000000000000000"

    private val HEADERS = mapOf(
        "User-Agent" to USER_AGENT,
        "Accept" to "application/json, application/xml, text/xml, */*",
    )

    private val YTS_HOSTS = listOf("yts.mx", "yts.am", "yts.rs")
    private val EZTV_HOSTS = listOf("eztvx.to", "eztv1.xyz", "eztv.wf", "eztv.tf", "eztv.yt")
    private const val APIBAY_BASE = "https://apibay.org"
    private const val BITTORRENTED_BASE = "https://bittorrented.com"
    private const val NYAA_BASE = "https://nyaa.si/"
    private const val SUBSPLEASE_API = "https://subsplease.org/api/"

    private val TPB_MOVIE_CATS = setOf(201, 202, 207, 209)
    private val TPB_TV_CATS = setOf(205, 208)

    suspend fun searchAll(payload: TorlinkPayload): List<TorrentResult> = coroutineScope {
        val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<TorrentResult>>>()

        if (!payload.isTv) {
            jobs += async { runCatching { searchYts(payload) }.getOrDefault(emptyList()) }
            jobs += async { runCatching { searchPirateBayMovie(payload) }.getOrDefault(emptyList()) }
            jobs += async { runCatching { searchBitTorrentedMovie(payload) }.getOrDefault(emptyList()) }
            if (payload.isAnime) {
                jobs += async { runCatching { searchNyaa(payload) }.getOrDefault(emptyList()) }
            }
        } else {
            jobs += async { runCatching { searchEztv(payload) }.getOrDefault(emptyList()) }
            jobs += async { runCatching { searchPirateBayTv(payload) }.getOrDefault(emptyList()) }
            jobs += async { runCatching { searchBitTorrentedTv(payload) }.getOrDefault(emptyList()) }
            if (payload.isAnime) {
                jobs += async { runCatching { searchNyaa(payload) }.getOrDefault(emptyList()) }
                jobs += async { runCatching { searchSubsPlease(payload) }.getOrDefault(emptyList()) }
            }
        }

        val combined = jobs.awaitAll().flatten()
        dedupeAndRank(combined)
    }

    suspend fun rawSearch(query: String): List<TorrentResult> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()

        val jobs = listOf(
            async { runCatching { rawSearchYts(q) }.getOrDefault(emptyList()) },
            async { runCatching { rawSearchPirateBay(q) }.getOrDefault(emptyList()) },
            async { runCatching { rawSearchBitTorrented(q) }.getOrDefault(emptyList()) },
            async { runCatching { rawSearchNyaa(q) }.getOrDefault(emptyList()) },
            async { runCatching { rawSearchSubsPlease(q) }.getOrDefault(emptyList()) },
        )

        dedupeAndRank(jobs.awaitAll().flatten())
    }

    // -------------------------------------------------------------------------
    // 1. YTS (Movies)
    // -------------------------------------------------------------------------

    private suspend fun fetchYts(queryTerm: String): List<YtsMovie> {
        val encoded = MagnetUtils.urlEncode(queryTerm)
        for (host in YTS_HOSTS) {
            val res = runCatching {
                app.get(
                    "https://$host/api/v2/list_movies.json?limit=20&query_term=$encoded",
                    headers = HEADERS,
                    timeout = HTTP_TIMEOUT,
                ).parsedSafe<YtsResponse>()
            }.getOrNull()
            if (res?.data != null) {
                return res.data.movies.orEmpty()
            }
        }
        return emptyList()
    }

    private suspend fun searchYts(payload: TorlinkPayload): List<TorrentResult> {
        val imdb = payload.imdbId?.trim()?.takeIf { it.startsWith("tt") }
        var movies = if (imdb != null) fetchYts(imdb) else emptyList()
        if (movies.isEmpty()) {
            val clean = MagnetUtils.cleanQueryTitle(payload.title)
            if (clean.isNotBlank()) {
                movies = fetchYts(clean).filter { movie ->
                    (imdb != null && movie.imdbCode.equals(imdb, ignoreCase = true)) ||
                        MagnetUtils.titleMatches(
                            movie.titleLong ?: movie.title.orEmpty(),
                            payload.title,
                            payload.originalTitle,
                            payload.year,
                        )
                }
            }
        }

        val out = mutableListOf<TorrentResult>()
        for (movie in movies) {
            val baseTitle = movie.titleLong ?: movie.title ?: payload.title
            for (t in movie.torrents.orEmpty()) {
                val hash = t.hash?.trim()?.lowercase(Locale.US) ?: continue
                if (!MagnetUtils.isValidHexHash(hash)) continue
                if (t.quality.equals("3D", ignoreCase = true)) continue

                val tag = listOfNotNull(t.quality, t.type).filter { it.isNotBlank() }.joinToString(" ")
                val name = if (tag.isNotBlank()) "$baseTitle [$tag]" else baseTitle
                out += TorrentResult(
                    infoHash = hash,
                    name = name,
                    sizeBytes = t.sizeBytes ?: 0L,
                    seeders = t.seeds ?: 0,
                    leechers = t.peers ?: 0,
                    source = "YTS",
                    magnet = MagnetUtils.buildMagnet(hash, name),
                    quality = MagnetUtils.extractQuality(name),
                    reportsHealth = true,
                    isPack = false,
                )
            }
        }
        return out
    }

    private suspend fun rawSearchYts(query: String): List<TorrentResult> {
        val out = mutableListOf<TorrentResult>()
        for (movie in fetchYts(query)) {
            val baseTitle = movie.titleLong ?: movie.title ?: "Unknown"
            for (t in movie.torrents.orEmpty()) {
                val hash = t.hash?.trim()?.lowercase(Locale.US) ?: continue
                if (!MagnetUtils.isValidHexHash(hash)) continue
                val tag = listOfNotNull(t.quality, t.type).filter { it.isNotBlank() }.joinToString(" ")
                val name = if (tag.isNotBlank()) "$baseTitle [$tag]" else baseTitle
                out += TorrentResult(
                    infoHash = hash,
                    name = name,
                    sizeBytes = t.sizeBytes ?: 0L,
                    seeders = t.seeds ?: 0,
                    leechers = t.peers ?: 0,
                    source = "YTS",
                    magnet = MagnetUtils.buildMagnet(hash, name),
                    quality = MagnetUtils.extractQuality(name),
                    reportsHealth = true,
                    isPack = false,
                )
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // 2. EZTV (TV Shows by IMDb ID)
    // -------------------------------------------------------------------------

    private suspend fun fetchEztvPage(imdbNumeric: String, page: Int): List<EztvTorrent> {
        for (host in EZTV_HOSTS) {
            val res = runCatching {
                app.get(
                    "https://$host/api/get-torrents?imdb_id=$imdbNumeric&limit=100&page=$page",
                    headers = HEADERS,
                    timeout = HTTP_TIMEOUT,
                ).parsedSafe<EztvResponse>()
            }.getOrNull()
            if (res?.torrents != null) {
                return res.torrents
            }
        }
        return emptyList()
    }

    private suspend fun searchEztv(payload: TorlinkPayload): List<TorrentResult> {
        val season = payload.season ?: return emptyList()
        val episode = payload.episode ?: return emptyList()
        val imdbRaw = payload.imdbId?.trim()?.removePrefix("tt") ?: return emptyList()
        val imdbNumeric = imdbRaw.trimStart('0').ifEmpty { imdbRaw }
        if (imdbNumeric.isEmpty() || !imdbNumeric.all { it.isDigit() }) return emptyList()

        val matched = mutableListOf<TorrentResult>()
        for (page in 1..3) {
            val rows = fetchEztvPage(imdbNumeric, page)
            if (rows.isEmpty()) break

            for (t in rows) {
                val hash = t.hash?.trim()?.lowercase(Locale.US) ?: continue
                if (!MagnetUtils.isValidHexHash(hash)) continue
                val name = t.title ?: t.filename ?: continue

                val byFields = t.season?.toIntOrNull() == season && t.episode?.toIntOrNull() == episode
                val byName = MagnetUtils.matchesTvEpisode(name, season, episode)
                if (!byFields && !byName) continue

                val magnet = t.magnetUrl?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
                    ?.let { MagnetUtils.mergeMagnetTrackers(it, listOf(MagnetUtils.buildMagnet(hash, name))) }
                    ?: MagnetUtils.buildMagnet(hash, name)

                matched += TorrentResult(
                    infoHash = hash,
                    name = name,
                    sizeBytes = t.sizeBytes?.toLongOrNull() ?: 0L,
                    seeders = t.seeds ?: 0,
                    leechers = t.peers ?: 0,
                    source = "EZTV",
                    magnet = magnet,
                    quality = MagnetUtils.extractQuality(name),
                    reportsHealth = true,
                    isPack = MagnetUtils.isSeasonOrBatchPack(name),
                )
            }

            if (matched.size >= 6 || rows.size < 100) break
        }
        return matched
    }

    // -------------------------------------------------------------------------
    // 3. The Pirate Bay (apibay.org)
    // -------------------------------------------------------------------------

    private suspend fun fetchApibay(query: String): List<ApibayItem> {
        val encoded = MagnetUtils.urlEncode(query)
        val first = runCatching {
            app.get("$APIBAY_BASE/q.php?q=$encoded", headers = HEADERS, timeout = HTTP_TIMEOUT)
                .parsedSafe<Array<ApibayItem>>()?.toList()
        }.getOrNull().orEmpty()

        // Ported from baairon/torlink: apibay returns a single placeholder row with id="0" on
        // cache misses; retrying with &cat=0 re-rolls the cache key.
        val isSentinel = first.size == 1 && first[0].id == "0"
        if (!isSentinel) return first

        return runCatching {
            app.get("$APIBAY_BASE/q.php?q=$encoded&cat=0", headers = HEADERS, timeout = HTTP_TIMEOUT)
                .parsedSafe<Array<ApibayItem>>()?.toList()
        }.getOrNull().orEmpty()
    }

    private fun ApibayItem.toTorrentResult(sourceLabel: String): TorrentResult? {
        val hash = infoHash?.trim()?.lowercase(Locale.US) ?: return null
        if (!MagnetUtils.isValidHexHash(hash) || hash == ZERO_HASH || id == "0") return null
        val displayName = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return TorrentResult(
            infoHash = hash,
            name = displayName,
            sizeBytes = size?.toLongOrNull() ?: 0L,
            seeders = seeders?.toIntOrNull() ?: 0,
            leechers = leechers?.toIntOrNull() ?: 0,
            source = sourceLabel,
            magnet = MagnetUtils.buildMagnet(hash, displayName),
            quality = MagnetUtils.extractQuality(displayName),
            reportsHealth = true,
            isPack = MagnetUtils.isSeasonOrBatchPack(displayName),
        )
    }

    private suspend fun searchPirateBayMovie(payload: TorlinkPayload): List<TorrentResult> {
        val imdb = payload.imdbId?.trim()?.takeIf { it.startsWith("tt") }
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        val queryWithYear = listOfNotNull(cleanTitle.takeIf { it.isNotBlank() }, payload.year?.toString())
            .joinToString(" ")

        val rawItems = mutableListOf<ApibayItem>()
        if (imdb != null) rawItems += fetchApibay(imdb)
        if (rawItems.size < 5 && queryWithYear.isNotBlank()) {
            rawItems += fetchApibay(queryWithYear)
        }

        return rawItems.mapNotNull { item ->
            val cat = item.category?.toIntOrNull()
            if (cat != null && cat !in TPB_MOVIE_CATS) return@mapNotNull null
            val result = item.toTorrentResult("TPB") ?: return@mapNotNull null
            if (!MagnetUtils.titleMatches(result.name, payload.title, payload.originalTitle, payload.year)) {
                return@mapNotNull null
            }
            result
        }
    }

    private suspend fun searchPirateBayTv(payload: TorlinkPayload): List<TorrentResult> {
        val season = payload.season ?: return emptyList()
        val episode = payload.episode ?: return emptyList()
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        if (cleanTitle.isBlank()) return emptyList()

        val sxe = MagnetUtils.formatSeasonEpisode(season, episode)
        val items = fetchApibay("$cleanTitle $sxe")

        return items.mapNotNull { item ->
            val cat = item.category?.toIntOrNull()
            if (cat != null && cat !in TPB_TV_CATS) return@mapNotNull null
            val result = item.toTorrentResult("TPB") ?: return@mapNotNull null
            if (!MagnetUtils.titleMatches(result.name, payload.title, payload.originalTitle)) {
                return@mapNotNull null
            }
            if (!MagnetUtils.matchesTvEpisode(result.name, season, episode)) {
                return@mapNotNull null
            }
            result
        }
    }

    private suspend fun rawSearchPirateBay(query: String): List<TorrentResult> {
        val videoCats = TPB_MOVIE_CATS + TPB_TV_CATS
        return fetchApibay(query).mapNotNull { item ->
            val cat = item.category?.toIntOrNull()
            if (cat != null && cat !in videoCats) return@mapNotNull null
            item.toTorrentResult("TPB")
        }
    }

    // -------------------------------------------------------------------------
    // 4. BitTorrented (bittorrented.com JSON API)
    // -------------------------------------------------------------------------

    private suspend fun fetchBitTorrented(query: String): List<BitTorrentedItem> {
        val q = query.trim()
        if (q.length < 3) return emptyList()
        val encoded = MagnetUtils.urlEncode(q)
        return runCatching {
            app.get(
                "$BITTORRENTED_BASE/api/search/torrents?q=$encoded&type=video&limit=50&sortBy=seeders&sortOrder=desc",
                headers = HEADERS,
                timeout = HTTP_TIMEOUT,
            ).parsedSafe<BitTorrentedResponse>()?.results
        }.getOrNull().orEmpty()
    }

    private fun BitTorrentedItem.toTorrentResult(): TorrentResult? {
        val hash = infoHash?.trim()?.lowercase(Locale.US) ?: return null
        if (!MagnetUtils.isValidHexHash(hash)) return null
        val displayName = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return TorrentResult(
            infoHash = hash,
            name = displayName,
            sizeBytes = totalSize ?: 0L,
            seeders = seeders ?: 0,
            leechers = leechers ?: 0,
            source = "BitTorrented",
            magnet = MagnetUtils.buildMagnet(hash, displayName),
            quality = MagnetUtils.extractQuality(displayName),
            reportsHealth = true,
            isPack = MagnetUtils.isSeasonOrBatchPack(displayName),
        )
    }

    private suspend fun searchBitTorrentedMovie(payload: TorlinkPayload): List<TorrentResult> {
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        val q = listOfNotNull(cleanTitle.takeIf { it.isNotBlank() }, payload.year?.toString())
            .joinToString(" ")
        return fetchBitTorrented(q).mapNotNull { item ->
            val result = item.toTorrentResult() ?: return@mapNotNull null
            if (!MagnetUtils.titleMatches(result.name, payload.title, payload.originalTitle, payload.year)) {
                return@mapNotNull null
            }
            result
        }
    }

    private suspend fun searchBitTorrentedTv(payload: TorlinkPayload): List<TorrentResult> {
        val season = payload.season ?: return emptyList()
        val episode = payload.episode ?: return emptyList()
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        if (cleanTitle.isBlank()) return emptyList()

        val sxe = MagnetUtils.formatSeasonEpisode(season, episode)
        return fetchBitTorrented("$cleanTitle $sxe").mapNotNull { item ->
            val result = item.toTorrentResult() ?: return@mapNotNull null
            if (!MagnetUtils.titleMatches(result.name, payload.title, payload.originalTitle)) {
                return@mapNotNull null
            }
            if (!MagnetUtils.matchesTvEpisode(result.name, season, episode)) {
                return@mapNotNull null
            }
            result
        }
    }

    private suspend fun rawSearchBitTorrented(query: String): List<TorrentResult> {
        return fetchBitTorrented(query).mapNotNull { it.toTorrentResult() }
    }

    // -------------------------------------------------------------------------
    // 5. Nyaa (nyaa.si RSS — Anime, including English & Indo/Multi-sub)
    // -------------------------------------------------------------------------

    private suspend fun fetchNyaaRss(query: String, category: String = "1_0"): List<TorrentResult> {
        val encoded = MagnetUtils.urlEncode(query.trim())
        val xml = runCatching {
            app.get(
                "${NYAA_BASE}?page=rss&q=$encoded&c=$category&f=0&s=seeders&o=desc",
                headers = HEADERS,
                timeout = HTTP_TIMEOUT,
            ).text
        }.getOrNull() ?: return emptyList()

        if (!xml.contains("<item>")) return emptyList()
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val out = mutableListOf<TorrentResult>()
        for (item in doc.select("item")) {
            val hash = item.getElementsByTag("nyaa:infoHash").first()?.text()?.trim()?.lowercase(Locale.US)
                ?: continue
            if (!MagnetUtils.isValidHexHash(hash)) continue
            val name = item.selectFirst("title")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val seeders = item.getElementsByTag("nyaa:seeders").first()?.text()?.trim()?.toIntOrNull() ?: 0
            val leechers = item.getElementsByTag("nyaa:leechers").first()?.text()?.trim()?.toIntOrNull() ?: 0
            val sizeBytes = MagnetUtils.parseSizeBytes(item.getElementsByTag("nyaa:size").first()?.text())

            out += TorrentResult(
                infoHash = hash,
                name = name,
                sizeBytes = sizeBytes,
                seeders = seeders,
                leechers = leechers,
                source = "Nyaa",
                magnet = MagnetUtils.buildMagnet(hash, name),
                quality = MagnetUtils.extractQuality(name),
                reportsHealth = true,
                isPack = MagnetUtils.isSeasonOrBatchPack(name),
            )
        }
        return out
    }

    private suspend fun searchNyaa(payload: TorlinkPayload): List<TorrentResult> {
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        if (cleanTitle.isBlank()) return emptyList()

        if (!payload.isTv) {
            val q = listOfNotNull(cleanTitle, payload.year?.toString()).joinToString(" ")
            val results = fetchNyaaRss(q, "1_0").ifEmpty { fetchNyaaRss(cleanTitle, "1_0") }
            return results.filter {
                MagnetUtils.titleMatches(it.name, payload.title, payload.originalTitle, payload.year)
            }
        }

        val season = payload.season ?: return emptyList()
        val episode = payload.episode ?: return emptyList()
        val absEp = payload.absoluteEpisode
        val epPad = episode.toString().padStart(2, '0')
        val sxe = MagnetUtils.formatSeasonEpisode(season, episode)

        val queries = linkedSetOf(
            "$cleanTitle $epPad",
            "$cleanTitle $sxe",
        )
        if (absEp != null && absEp != episode) {
            queries += "$cleanTitle ${absEp.toString().padStart(2, '0')}"
        }

        val results = coroutineScope {
            queries.map { q ->
                async { runCatching { fetchNyaaRss(q, "1_0") }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }

        return results.filter {
            MagnetUtils.titleMatches(it.name, payload.title, payload.originalTitle) &&
                MagnetUtils.matchesAnimeEpisode(it.name, season, episode, absEp)
        }
    }

    private suspend fun rawSearchNyaa(query: String): List<TorrentResult> {
        return fetchNyaaRss(query, "0_0")
    }

    // -------------------------------------------------------------------------
    // 6. SubsPlease (subsplease.org/api/ — Anime)
    // -------------------------------------------------------------------------

    private suspend fun fetchSubsPlease(query: String): List<SubsPleaseEntry> {
        val encoded = MagnetUtils.urlEncode(query.trim())
        val text = runCatching {
            app.get(
                "${SUBSPLEASE_API}?tz=UTC&f=search&s=$encoded",
                headers = HEADERS,
                timeout = HTTP_TIMEOUT,
            ).text.trim()
        }.getOrNull() ?: return emptyList()

        if (!text.startsWith("{")) return emptyList()
        return runCatching {
            val map: Map<String, SubsPleaseEntry> = mapper.readValue(
                text,
                object : TypeReference<Map<String, SubsPleaseEntry>>() {},
            )
            map.values.toList()
        }.getOrDefault(emptyList())
    }

    private fun SubsPleaseEntry.toTorrentResults(): List<TorrentResult> {
        val showName = show?.trim()?.takeIf { it.isNotEmpty() } ?: "Unknown"
        val epSuffix = episode?.trim()?.takeIf { it.isNotEmpty() }?.let { " - $it" }.orEmpty()
        val out = mutableListOf<TorrentResult>()
        for (dl in downloads.orEmpty()) {
            val rawMagnet = dl.magnet?.trim() ?: continue
            val hash = MagnetUtils.extractInfoHash(rawMagnet) ?: continue
            val resTag = dl.res?.trim()?.takeIf { it.isNotEmpty() }?.let { " [${it}p]" }.orEmpty()
            val name = "$showName$epSuffix$resTag"
            val sizeBytes = Regex("""[?&]xl=(\d+)""").find(rawMagnet)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val mergedMagnet = MagnetUtils.mergeMagnetTrackers(rawMagnet, listOf(MagnetUtils.buildMagnet(hash, name)))
            out += TorrentResult(
                infoHash = hash,
                name = name,
                sizeBytes = sizeBytes,
                seeders = 0,
                leechers = 0,
                source = "SubsPlease",
                magnet = mergedMagnet,
                quality = MagnetUtils.extractQuality(name),
                reportsHealth = false,
                isPack = false,
            )
        }
        return out
    }

    private suspend fun searchSubsPlease(payload: TorlinkPayload): List<TorrentResult> {
        val episode = payload.episode ?: return emptyList()
        val absEp = payload.absoluteEpisode
        val cleanTitle = MagnetUtils.cleanQueryTitle(payload.title)
        if (cleanTitle.isBlank()) return emptyList()

        val entries = fetchSubsPlease(cleanTitle)
        val targets = setOfNotNull(episode, absEp)

        return entries.filter { entry ->
            val epNum = entry.episode?.trim()?.replace(Regex("""v\d+$""", RegexOption.IGNORE_CASE), "")
                ?.toIntOrNull()
            epNum != null && epNum in targets
        }.flatMap { it.toTorrentResults() }
    }

    private suspend fun rawSearchSubsPlease(query: String): List<TorrentResult> {
        return fetchSubsPlease(query).flatMap { it.toTorrentResults() }
    }

    // -------------------------------------------------------------------------
    // Merge, deduplicate by infoHash, and rank
    // -------------------------------------------------------------------------

    private fun dedupeAndRank(results: List<TorrentResult>): List<TorrentResult> {
        val byHash = LinkedHashMap<String, TorrentResult>()
        for (item in results) {
            if (item.reportsHealth && item.seeders <= 0) continue
            val existing = byHash[item.infoHash]
            if (existing == null) {
                byHash[item.infoHash] = item
            } else {
                val mergedMagnet = MagnetUtils.mergeMagnetTrackers(existing.magnet, listOf(item.magnet))
                val mergedSource = if (existing.source.contains(item.source)) {
                    existing.source
                } else {
                    "${existing.source}+${item.source}"
                }
                byHash[item.infoHash] = existing.copy(
                    name = if (item.name.length > existing.name.length) item.name else existing.name,
                    sizeBytes = maxOf(existing.sizeBytes, item.sizeBytes),
                    seeders = maxOf(existing.seeders, item.seeders),
                    leechers = maxOf(existing.leechers, item.leechers),
                    source = mergedSource,
                    magnet = mergedMagnet,
                    quality = maxOf(existing.quality, item.quality),
                    reportsHealth = existing.reportsHealth || item.reportsHealth,
                    isPack = existing.isPack && item.isPack,
                )
            }
        }

        // Prioritize single-file torrents (CloudStream TorrServer plays file index=0 by default),
        // then prefer healthy swarm counts and higher resolutions.
        return byHash.values.sortedWith(
            compareBy<TorrentResult> { it.isPack }
                .thenByDescending { effectiveSeedScore(it) }
                .thenByDescending { it.quality }
                .thenByDescending { it.seeders }
        ).take(MAX_RESULTS)
    }

    private fun effectiveSeedScore(r: TorrentResult): Int {
        // SubsPlease doesn't expose seeder counts, so treat it as a healthy moderate swarm
        val s = if (!r.reportsHealth) 50 else r.seeders
        return when {
            s >= 100 -> 4
            s >= 25 -> 3
            s >= 5 -> 2
            s >= 1 -> 1
            else -> 0
        }
    }
}
