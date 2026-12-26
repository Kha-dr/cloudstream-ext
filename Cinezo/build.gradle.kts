// Plugin version is dynamically set based on git commit count in root build.gradle.kts
cloudstream {
    language = "en"
    description = "Cinezo - Streaming Movies & Series with English & Indonesian Subtitles"
    authors = listOf("Kha-dr")
    status = 1
    iconUrl = "https://www.google.com/s2/favicons?domain=cinezo.st&sz=%size%"
    tvTypes = listOf(
        "Movie",
        "TvSeries",
        "Anime",
        "AnimeMovie",
    )
}
