package com.torlink

import com.fasterxml.jackson.annotation.JsonProperty

data class TorlinkPayload(
    @JsonProperty("tmdbId") val tmdbId: Int? = null,
    @JsonProperty("imdbId") val imdbId: String? = null,
    @JsonProperty("title") val title: String = "",
    @JsonProperty("originalTitle") val originalTitle: String? = null,
    @JsonProperty("year") val year: Int? = null,
    @JsonProperty("isTv") val isTv: Boolean = false,
    @JsonProperty("isAnime") val isAnime: Boolean = false,
    @JsonProperty("season") val season: Int? = null,
    @JsonProperty("episode") val episode: Int? = null,
    @JsonProperty("absoluteEpisode") val absoluteEpisode: Int? = null,
    @JsonProperty("rawMagnet") val rawMagnet: String? = null,
    @JsonProperty("rawName") val rawName: String? = null,
    @JsonProperty("rawSource") val rawSource: String? = null,
    @JsonProperty("rawSizeBytes") val rawSizeBytes: Long? = null,
    @JsonProperty("rawSeeders") val rawSeeders: Int? = null,
)

data class TorrentResult(
    val infoHash: String,
    val name: String,
    val sizeBytes: Long = 0L,
    val seeders: Int = 0,
    val leechers: Int = 0,
    val source: String,
    val magnet: String,
    val quality: Int = 0,
    val reportsHealth: Boolean = true,
    val isPack: Boolean = false,
)

// --- TMDB DTOs ---

data class TmdbPageResponse(
    @JsonProperty("results") val results: List<TmdbMediaItem>? = null,
    @JsonProperty("page") val page: Int? = null,
    @JsonProperty("total_pages") val totalPages: Int? = null,
)

data class TmdbMediaItem(
    @JsonProperty("id") val id: Int? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("original_title") val originalTitle: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("original_name") val originalName: String? = null,
    @JsonProperty("poster_path") val posterPath: String? = null,
    @JsonProperty("backdrop_path") val backdropPath: String? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
    @JsonProperty("release_date") val releaseDate: String? = null,
    @JsonProperty("first_air_date") val firstAirDate: String? = null,
    @JsonProperty("media_type") val mediaType: String? = null,
    @JsonProperty("genre_ids") val genreIds: List<Int>? = null,
    @JsonProperty("original_language") val originalLanguage: String? = null,
) {
    fun displayTitle(): String = title ?: name ?: originalTitle ?: originalName ?: ""
    fun isTvMedia(): Boolean = mediaType == "tv" || (mediaType == null && name != null && title == null)
    fun isAnimeMedia(): Boolean =
        originalLanguage.equals("ja", ignoreCase = true) && (genreIds?.contains(16) == true)
    fun releaseYear(): Int? = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull()
}

data class TmdbExternalIds(
    @JsonProperty("imdb_id") val imdbId: String? = null,
    @JsonProperty("tvdb_id") val tvdbId: Int? = null,
)

data class TmdbGenre(
    @JsonProperty("id") val id: Int? = null,
    @JsonProperty("name") val name: String? = null,
)

data class TmdbCastMember(
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("character") val character: String? = null,
    @JsonProperty("profile_path") val profilePath: String? = null,
)

data class TmdbCredits(
    @JsonProperty("cast") val cast: List<TmdbCastMember>? = null,
)

data class TmdbVideo(
    @JsonProperty("key") val key: String? = null,
    @JsonProperty("site") val site: String? = null,
    @JsonProperty("type") val type: String? = null,
)

data class TmdbVideos(
    @JsonProperty("results") val results: List<TmdbVideo>? = null,
)

data class TmdbSeasonSummary(
    @JsonProperty("season_number") val seasonNumber: Int? = null,
    @JsonProperty("episode_count") val episodeCount: Int? = null,
)

data class TmdbMovieDetail(
    @JsonProperty("id") val id: Int? = null,
    @JsonProperty("imdb_id") val imdbId: String? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("original_title") val originalTitle: String? = null,
    @JsonProperty("original_language") val originalLanguage: String? = null,
    @JsonProperty("overview") val overview: String? = null,
    @JsonProperty("poster_path") val posterPath: String? = null,
    @JsonProperty("backdrop_path") val backdropPath: String? = null,
    @JsonProperty("release_date") val releaseDate: String? = null,
    @JsonProperty("runtime") val runtime: Int? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
    @JsonProperty("genres") val genres: List<TmdbGenre>? = null,
    @JsonProperty("external_ids") val externalIds: TmdbExternalIds? = null,
    @JsonProperty("credits") val credits: TmdbCredits? = null,
    @JsonProperty("videos") val videos: TmdbVideos? = null,
    @JsonProperty("recommendations") val recommendations: TmdbPageResponse? = null,
)

data class TmdbTvDetail(
    @JsonProperty("id") val id: Int? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("original_name") val originalName: String? = null,
    @JsonProperty("original_language") val originalLanguage: String? = null,
    @JsonProperty("overview") val overview: String? = null,
    @JsonProperty("poster_path") val posterPath: String? = null,
    @JsonProperty("backdrop_path") val backdropPath: String? = null,
    @JsonProperty("first_air_date") val firstAirDate: String? = null,
    @JsonProperty("episode_run_time") val episodeRunTime: List<Int>? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
    @JsonProperty("status") val status: String? = null,
    @JsonProperty("genres") val genres: List<TmdbGenre>? = null,
    @JsonProperty("seasons") val seasons: List<TmdbSeasonSummary>? = null,
    @JsonProperty("external_ids") val externalIds: TmdbExternalIds? = null,
    @JsonProperty("credits") val credits: TmdbCredits? = null,
    @JsonProperty("videos") val videos: TmdbVideos? = null,
    @JsonProperty("recommendations") val recommendations: TmdbPageResponse? = null,
)

data class TmdbEpisodeItem(
    @JsonProperty("id") val id: Int? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("overview") val overview: String? = null,
    @JsonProperty("season_number") val seasonNumber: Int? = null,
    @JsonProperty("episode_number") val episodeNumber: Int? = null,
    @JsonProperty("still_path") val stillPath: String? = null,
    @JsonProperty("air_date") val airDate: String? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
    @JsonProperty("runtime") val runtime: Int? = null,
)

data class TmdbSeasonDetail(
    @JsonProperty("season_number") val seasonNumber: Int? = null,
    @JsonProperty("episodes") val episodes: List<TmdbEpisodeItem>? = null,
)

// --- Torlink Source DTOs ---

data class YtsResponse(
    @JsonProperty("data") val data: YtsData? = null,
)

data class YtsData(
    @JsonProperty("movies") val movies: List<YtsMovie>? = null,
)

data class YtsMovie(
    @JsonProperty("imdb_code") val imdbCode: String? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("title_long") val titleLong: String? = null,
    @JsonProperty("year") val year: Int? = null,
    @JsonProperty("torrents") val torrents: List<YtsTorrent>? = null,
)

data class YtsTorrent(
    @JsonProperty("hash") val hash: String? = null,
    @JsonProperty("quality") val quality: String? = null,
    @JsonProperty("type") val type: String? = null,
    @JsonProperty("size_bytes") val sizeBytes: Long? = null,
    @JsonProperty("seeds") val seeds: Int? = null,
    @JsonProperty("peers") val peers: Int? = null,
)

data class EztvResponse(
    @JsonProperty("torrents_count") val torrentsCount: Int? = null,
    @JsonProperty("torrents") val torrents: List<EztvTorrent>? = null,
)

data class EztvTorrent(
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("filename") val filename: String? = null,
    @JsonProperty("hash") val hash: String? = null,
    @JsonProperty("magnet_url") val magnetUrl: String? = null,
    @JsonProperty("imdb_id") val imdbId: String? = null,
    @JsonProperty("season") val season: String? = null,
    @JsonProperty("episode") val episode: String? = null,
    @JsonProperty("seeds") val seeds: Int? = null,
    @JsonProperty("peers") val peers: Int? = null,
    @JsonProperty("size_bytes") val sizeBytes: String? = null,
)

data class ApibayItem(
    @JsonProperty("id") val id: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("info_hash") val infoHash: String? = null,
    @JsonProperty("seeders") val seeders: String? = null,
    @JsonProperty("leechers") val leechers: String? = null,
    @JsonProperty("num_files") val numFiles: String? = null,
    @JsonProperty("size") val size: String? = null,
    @JsonProperty("category") val category: String? = null,
)

data class BitTorrentedResponse(
    @JsonProperty("results") val results: List<BitTorrentedItem>? = null,
)

data class BitTorrentedItem(
    @JsonProperty("torrent_infohash") val infoHash: String? = null,
    @JsonProperty("torrent_name") val name: String? = null,
    @JsonProperty("torrent_total_size") val totalSize: Long? = null,
    @JsonProperty("torrent_seeders") val seeders: Int? = null,
    @JsonProperty("torrent_leechers") val leechers: Int? = null,
    @JsonProperty("torrent_file_count") val fileCount: Int? = null,
)

data class SubsPleaseEntry(
    @JsonProperty("show") val show: String? = null,
    @JsonProperty("episode") val episode: String? = null,
    @JsonProperty("downloads") val downloads: List<SubsPleaseDownload>? = null,
)

data class SubsPleaseDownload(
    @JsonProperty("res") val res: String? = null,
    @JsonProperty("magnet") val magnet: String? = null,
)

// --- Subtitles DTOs ---

data class StremioSubtitlesResponse(
    @JsonProperty("subtitles") val subtitles: List<StremioSubtitleItem>? = null,
)

data class StremioSubtitleItem(
    @JsonProperty("id") val id: String? = null,
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("lang") val lang: String? = null,
)
