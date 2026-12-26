package com.torlink

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import java.util.Locale

object SubtitleFetcher {
    private const val OPENSUBTITLES_V3_BASE = "https://opensubtitles-v3.strem.io/subtitles"
    private const val MAX_PER_LANGUAGE = 6

    private val PRIORITY_LANGUAGES = linkedMapOf(
        "ind" to "Indonesian",
        "id" to "Indonesian",
        "eng" to "English",
        "en" to "English",
    )

    suspend fun fetchSubtitles(
        payload: TorlinkPayload,
        subtitleCallback: (SubtitleFile) -> Unit,
    ) {
        val imdbId = payload.imdbId?.trim()?.takeIf { it.startsWith("tt") } ?: return
        val path = if (payload.isTv && payload.season != null && payload.episode != null) {
            "series/$imdbId:${payload.season}:${payload.episode}.json"
        } else {
            "movie/$imdbId.json"
        }

        val response = runCatching {
            app.get(
                "$OPENSUBTITLES_V3_BASE/$path",
                timeout = 10L,
            ).parsedSafe<StremioSubtitlesResponse>()
        }.getOrNull() ?: return

        val subtitles = response.subtitles.orEmpty()
        if (subtitles.isEmpty()) return

        val seenUrls = HashSet<String>()
        val countsByLang = mutableMapOf<String, Int>()

        // Emit Indonesian first, then English, so both appear cleanly at the top of CloudStream's subtitle picker
        val orderedLangs = listOf("Indonesian", "English")
        for (targetLabel in orderedLangs) {
            for (sub in subtitles) {
                val url = sub.url?.trim().orEmpty()
                if (url.isBlank()) continue
                val code = sub.lang?.trim()?.lowercase(Locale.US).orEmpty()
                val label = PRIORITY_LANGUAGES[code] ?: continue
                if (label != targetLabel) continue

                val count = countsByLang[label] ?: 0
                if (count >= MAX_PER_LANGUAGE) break
                if (!seenUrls.add(url)) continue

                val displayLabel = if (count == 0) label else "$label #${count + 1}"
                countsByLang[label] = count + 1
                subtitleCallback(newSubtitleFile(displayLabel, url))
            }
        }
    }
}
