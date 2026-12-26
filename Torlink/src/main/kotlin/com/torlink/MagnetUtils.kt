package com.torlink

import com.lagradost.cloudstream3.utils.Qualities
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

object MagnetUtils {
    // Public UDP + HTTP(S) trackers ported from github.com/baairon/torlink (src/sources/magnet.ts)
    val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.dler.org:6969/announce",
        // HTTP(S) endpoints help peer discovery when UDP/DHT is throttled or blocked
        "http://tracker.opentrackr.org:1337/announce",
        "http://tracker.openbittorrent.com:80/announce",
        "http://tracker.dler.org:6969/announce",
        "https://tracker.tamersunion.org:443/announce",
    )

    private val MAGNET_HASH_RE = Regex("""xt=urn:btih:([a-f0-9]{40}|[a-z2-7]{32})""", RegexOption.IGNORE_CASE)
    private val HEX_40_RE = Regex("""^[a-f0-9]{40}$""", RegexOption.IGNORE_CASE)
    private val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val SIZE_RE = Regex("""([\d.]+)\s*(TiB|TB|GiB|GB|MiB|MB|KiB|KB|B)\b""", RegexOption.IGNORE_CASE)
    private val TRACKER_PARAM_RE = Regex("""[?&]tr=([^&]+)""")

    fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun buildMagnet(
        infoHash: String,
        name: String,
        extraTrackers: List<String> = emptyList(),
        fallback: List<String> = DEFAULT_TRACKERS,
    ): String {
        val normalized = normalizeInfoHash(infoHash.trim())
        val dn = urlEncode(name)
        val seen = LinkedHashSet<String>()
        val trBuilder = StringBuilder()
        for (raw in extraTrackers + fallback) {
            val t = raw.trim()
            if (t.isNotEmpty() && seen.add(t)) {
                trBuilder.append("&tr=").append(urlEncode(t))
            }
        }
        return "magnet:?xt=urn:btih:$normalized&dn=$dn$trBuilder"
    }

    fun normalizeInfoHash(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length == 32) {
            return base32ToHex(trimmed) ?: trimmed.lowercase(Locale.US)
        }
        return trimmed.lowercase(Locale.US)
    }

    fun isValidHexHash(hash: String): Boolean = HEX_40_RE.matches(hash)

    private fun base32ToHex(b32: String): String? {
        var bits = 0
        var value = 0
        val out = StringBuilder(40)
        for (ch in b32.uppercase(Locale.US)) {
            val idx = BASE32_ALPHABET.indexOf(ch)
            if (idx == -1) return null
            value = (value shl 5) or idx
            bits += 5
            if (bits >= 8) {
                bits -= 8
                val byteVal = (value ushr bits) and 0xff
                out.append(byteVal.toString(16).padStart(2, '0'))
                value = value and ((1 shl bits) - 1)
            }
        }
        return if (out.length == 40) out.toString() else null
    }

    fun extractInfoHash(magnet: String): String? {
        val match = MAGNET_HASH_RE.find(magnet.trim()) ?: return null
        return normalizeInfoHash(match.groupValues[1])
    }

    fun extractTrackers(magnet: String): List<String> {
        return TRACKER_PARAM_RE.findAll(magnet).mapNotNull { match ->
            runCatching { URLDecoder.decode(match.groupValues[1], "UTF-8").trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
        }.toList()
    }

    fun mergeMagnetTrackers(primary: String, others: List<String>): String {
        val own = extractTrackers(primary).toMutableSet()
        val extra = StringBuilder()
        for (other in others) {
            for (tracker in extractTrackers(other)) {
                if (own.add(tracker)) {
                    extra.append("&tr=").append(urlEncode(tracker))
                }
            }
        }
        return if (extra.isEmpty()) primary.trim() else primary.trim() + extra.toString()
    }

    fun parseSizeBytes(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val m = SIZE_RE.find(text) ?: return 0L
        val value = m.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (m.groupValues[2].lowercase(Locale.US)) {
            "tib" -> 1024.0 * 1024 * 1024 * 1024
            "tb" -> 1000.0 * 1000 * 1000 * 1000
            "gib" -> 1024.0 * 1024 * 1024
            "gb" -> 1000.0 * 1000 * 1000
            "mib" -> 1024.0 * 1024
            "mb" -> 1000.0 * 1000
            "kib" -> 1024.0
            "kb" -> 1000.0
            else -> 1.0
        }
        return (value * mult).toLong()
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.0f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun extractQuality(name: String): Int {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.contains("2160p") || Regex("""\b4k\b|\buhd\b""").containsMatchIn(lower) -> Qualities.P2160.value
            lower.contains("1440p") -> Qualities.P1440.value
            lower.contains("1080p") || lower.contains("1080i") -> Qualities.P1080.value
            lower.contains("720p") -> Qualities.P720.value
            lower.contains("480p") -> Qualities.P480.value
            lower.contains("360p") -> Qualities.P360.value
            else -> Qualities.Unknown.value
        }
    }

    fun cleanQueryTitle(title: String): String {
        return title
            .replace(Regex("""['’]"""), "")
            .replace(Regex("""[:/\\|!?&,.\-_]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun formatSeasonEpisode(season: Int, episode: Int): String =
        "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"

    fun isSeasonOrBatchPack(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        if (Regex("""\b(complete|batch|anthology|trilogy|collection|season\s*\d+\s*[-–~]\s*\d+)\b""").containsMatchIn(lower)) {
            return true
        }
        // Matches S01 without E01 (season pack)
        if (Regex("""\bs\d{1,2}\b(?!\s*e\d)""").containsMatchIn(lower) &&
            !Regex("""\bs\d{1,2}e\d{1,3}\b""").containsMatchIn(lower) &&
            !Regex("""\b\d{1,2}x\d{1,3}\b""").containsMatchIn(lower)
        ) {
            return true
        }
        // Matches episode ranges like 01-12 or E01-E12
        if (Regex("""\b(?:e|ep)?\d{1,3}\s*[-~]\s*(?:e|ep)?\d{1,3}\b""").containsMatchIn(lower)) {
            return true
        }
        return false
    }

    fun matchesTvEpisode(name: String, season: Int, episode: Int): Boolean {
        val sPad = season.toString().padStart(2, '0')
        val ePad = episode.toString().padStart(2, '0')
        val patterns = listOf(
            Regex("""\bS0*$season\s*E0*$episode\b""", RegexOption.IGNORE_CASE),
            Regex("""\b${sPad}E${ePad}\b""", RegexOption.IGNORE_CASE),
            Regex("""\b0*$season\s*x\s*0*$episode\b""", RegexOption.IGNORE_CASE),
            Regex("""\bSeason\s*0*$season\b.*\bEpisode\s*0*$episode\b""", RegexOption.IGNORE_CASE),
        )
        return patterns.any { it.containsMatchIn(name) }
    }

    fun matchesAnimeEpisode(
        name: String,
        season: Int,
        episode: Int,
        absoluteEpisode: Int?,
    ): Boolean {
        if (matchesTvEpisode(name, season, episode)) return true
        val targets = listOfNotNull(episode, absoluteEpisode).distinct()
        return targets.any { ep ->
            val patterns = listOf(
                Regex("""(?:^|[\s\-_\[])0*$ep(?:v\d)?(?=[\s\]\.\(\[_]|$)""", RegexOption.IGNORE_CASE),
                Regex("""\b(?:EP|E|Episode)\s*0*$ep(?:v\d)?\b""", RegexOption.IGNORE_CASE),
            )
            // Guard against matching resolution numbers or years (only apply bare number pattern after a dash or space)
            if (ep in setOf(264, 265, 360, 480, 720, 1080, 2160)) {
                Regex("""\b(?:EP|E|Episode)\s*0*$ep(?:v\d)?\b""", RegexOption.IGNORE_CASE).containsMatchIn(name)
            } else {
                // Reject range packs like "01 - 12"
                if (isSeasonOrBatchPack(name)) false else patterns.any { it.containsMatchIn(name) }
            }
        }
    }

    fun titleMatches(
        torrentName: String,
        title: String,
        originalTitle: String? = null,
        year: Int? = null,
    ): Boolean {
        val normName = cleanQueryTitle(torrentName).lowercase(Locale.US)
        val candidates = listOfNotNull(title, originalTitle)
            .map { cleanQueryTitle(it).lowercase(Locale.US) }
            .filter { it.isNotBlank() && it.any { c -> c in 'a'..'z' || c in '0'..'9' } }
            .distinct()

        if (candidates.isEmpty()) return true

        val matchedAnyTitle = candidates.any { candidate ->
            val tokens = candidate.split(" ").filter { it.length >= 2 }
            if (tokens.isEmpty()) {
                normName.contains(candidate)
            } else {
                val hits = tokens.count { token ->
                    Regex("""\b${Regex.escape(token)}\b""").containsMatchIn(normName)
                }
                // Require all tokens for short titles (<=2 words), >= 70% for longer titles
                if (tokens.size <= 2) hits == tokens.size
                else hits.toDouble() / tokens.size >= 0.7
            }
        }
        if (!matchedAnyTitle) return false

        // If a movie year is known and the torrent specifies a clearly different 4-digit year, reject
        if (year != null) {
            val yearsInName = Regex("""\b(19\d{2}|20\d{2})\b""").findAll(torrentName)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
            if (yearsInName.isNotEmpty() && yearsInName.none { kotlin.math.abs(it - year) <= 1 }) {
                return false
            }
        }
        return true
    }

    fun formatDisplayName(result: TorrentResult): String {
        val sizeStr = formatSize(result.sizeBytes)
        val seedStr = if (result.reportsHealth) "👤 ${result.seeders}" else ""
        val meta = listOf(sizeStr, seedStr).filter { it.isNotBlank() }.joinToString(" • ")
        val shortName = if (result.name.length > 72) result.name.take(69) + "..." else result.name
        return if (meta.isNotBlank()) {
            "[${result.source}] $shortName ($meta)"
        } else {
            "[${result.source}] $shortName"
        }
    }
}
