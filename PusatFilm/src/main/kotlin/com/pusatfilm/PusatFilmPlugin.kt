package com.pusatfilm

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class PusatFilmPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(PusatFilm())
        registerExtractorAPI(KotakAjaib())
        registerExtractorAPI(PlayHydraX())
        registerExtractorAPI(AbyssPlayer())
    }
}
