// Plugin version is dynamically set based on git commit count in root build.gradle.kts
cloudstream {
    language = "en"
    description = "Torlink - Curated Torrent Streaming (YTS, EZTV, TPB, BitTorrented, Nyaa, SubsPlease) with EN & ID Subtitles"
    authors = listOf("Kha-dr")
    status = 1
    iconUrl = "https://github.com/baairon.png"
    tvTypes = listOf(
        "Movie",
        "TvSeries",
        "Anime",
        "AnimeMovie",
        "Torrent",
    )
}
