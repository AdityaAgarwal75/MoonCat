package com.nuvio.tv.core.catalog

/** Direct editions of the Blender Foundation's open films on their distribution hosts. */
internal object OpenFilms {
    private const val SINTEL = "tt1727587"
    private const val TEARS = "tt2285752"

    private fun film(id: String, title: String, year: String) = mapOf(
        "id" to id, "type" to "movie", "name" to title, "releaseInfo" to year,
        "poster" to "https://images.metahub.space/poster/medium/$id/img",
        "description" to "$title is a Blender Foundation open movie, distributed under CC BY 3.0."
    )

    val titles = mapOf(SINTEL to film(SINTEL, "Sintel", "2010"), TEARS to film(TEARS, "Tears of Steel", "2012"))

    private fun edition(provider: String, quality: String, url: String) =
        mapOf("name" to "$provider · $quality", "title" to "English · Official open movie", "url" to url)

    fun streams(id: String) = when (id) {
        SINTEL -> listOf(edition("Blender", "1080p", "https://download.blender.org/durian/movies/Sintel.2010.1080p.mkv"))
        TEARS -> listOf(
            edition("Xiph", "1080p", "https://media.xiph.org/tearsofsteel/tears_of_steel_1080p.webm"),
            edition("Blender", "720p", "https://download.blender.org/demo/movies/ToS/tears_of_steel_720p.mov")
        )
        else -> emptyList()
    }
}
