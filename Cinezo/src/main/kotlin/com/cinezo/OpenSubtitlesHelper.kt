package com.cinezo

import android.util.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.metaproviders.TmdbLink
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.SubtitleHelper

internal object OpenSubtitlesHelper {
    private const val TAG = "CinezoSubs"
    private const val OPENSUBTITLES_ADDON = "https://opensubtitles-v3.strem.io"

    private val BIBLIOGRAPHIC_TO_TERMINOLOGY = mapOf(
        "alb" to "sqi",
        "arm" to "hye",
        "baq" to "eus",
        "bur" to "mya",
        "chi" to "zho",
        "cze" to "ces",
        "dut" to "nld",
        "fre" to "fra",
        "geo" to "kat",
        "ger" to "deu",
        "gre" to "ell",
        "ice" to "isl",
        "mac" to "mkd",
        "mao" to "mri",
        "may" to "msa",
        "per" to "fas",
        "rum" to "ron",
        "slo" to "slk",
        "tib" to "bod",
        "wel" to "cym",
    )

    suspend fun fetchSubtitles(
        link: TmdbLink,
        showImdbId: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
    ) {
        val isSeries = link.season != null && link.episode != null
        val imdbId = if (isSeries) {
            // OpenSubtitles Stremio addon requires the show-level IMDb ID for series episodes.
            showImdbId?.takeIf { it.startsWith("tt") }
                ?: link.imdbID?.takeIf { it.startsWith("tt") }
        } else {
            link.imdbID?.takeIf { it.startsWith("tt") }
        } ?: return

        val resourcePath = if (isSeries) {
            "series/$imdbId:${link.season}:${link.episode}"
        } else {
            "movie/$imdbId"
        }

        val items = try {
            app.get("$OPENSUBTITLES_ADDON/subtitles/$resourcePath.json")
                .parsedSafe<OsSubtitlesResponse>()
                ?.subtitles
        } catch (e: Exception) {
            Log.d(TAG, "OpenSubtitles fetch failed for $resourcePath: ${e.message}")
            null
        }.orEmpty()

        val normalized = items
            .asSequence()
            .filter { item ->
                val url = item.url?.trim()
                val lang = item.lang?.trim()
                !url.isNullOrBlank() &&
                    (url.startsWith("http://") || url.startsWith("https://")) &&
                    !lang.isNullOrBlank()
            }
            .distinctBy { it.url!!.trim() }
            .map { item ->
                val language = resolveLanguageName(item.lang!!.trim())
                language to item.url!!.trim()
            }
            .sortedWith(
                compareBy<Pair<String, String>>(
                    { languagePriority(it.first) },
                    { it.first },
                )
            )
            .toList()

        normalized.forEach { (language, url) ->
            subtitleCallback(newSubtitleFile(language, url))
        }
        Log.d(TAG, "Emitted ${normalized.size} subtitles for $resourcePath")
    }

    internal fun resolveLanguageName(code: String): String {
        val low = code.lowercase().trim()
        return when {
            low == "ind" || low == "id" || low == "in" || low.startsWith("id-") || low.startsWith("in-") ->
                "Indonesian"
            low == "eng" || low == "en" || low.startsWith("en-") ->
                "English"
            low == "pob" || low == "pt-br" || low == "pt_br" ->
                "Portuguese (Brazil)"
            else -> {
                val mapped = BIBLIOGRAPHIC_TO_TERMINOLOGY[low] ?: low
                SubtitleHelper.fromTagToEnglishLanguageName(mapped) ?: code
            }
        }
    }

    private fun languagePriority(languageName: String): Int = when (languageName) {
        "Indonesian" -> 0
        "English" -> 1
        else -> 2
    }
}
