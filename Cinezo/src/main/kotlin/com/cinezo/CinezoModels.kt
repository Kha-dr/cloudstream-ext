package com.cinezo

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.utils.ExtractorLinkType

internal data class OsSubtitlesResponse(
    @JsonProperty("subtitles")
    val subtitles: List<OsSubtitleItem>? = null,
)

internal data class OsSubtitleItem(
    @JsonProperty("id")
    val id: String? = null,
    @JsonProperty("lang")
    val lang: String? = null,
    @JsonProperty("url")
    val url: String? = null,
)

internal data class TmdbExternalIds(
    @JsonProperty("imdb_id")
    val imdbId: String? = null,
)

internal data class CapturedManifest(
    val capturedAt: Long,
    val url: String,
    val userAgent: String?,
    val origin: String?,
    val referer: String?,
)

internal data class ExtractedStream(
    val serverName: String,
    val url: String,
    val streamType: ExtractorLinkType?,
    val userAgent: String?,
    val origin: String?,
    val referer: String?,
)

internal data class PlayerServer(
    val name: String,
    val status: String,
)
