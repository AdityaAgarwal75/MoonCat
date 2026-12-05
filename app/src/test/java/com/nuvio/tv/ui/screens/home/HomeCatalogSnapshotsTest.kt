package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeCatalogSnapshotsTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun restoresRowsOnlyForTheSameProfileEndpointAndLocale() {
        val cache = HomeCatalogSnapshots(files.root)
        val key = listOf("1", "https://a.example", "films", "en")
        val film = MetaPreview(id = "film", type = ContentType.MOVIE, name = "My film", poster = null,
            posterShape = PosterShape.POSTER, background = null, logo = null, description = null,
            releaseInfo = null, imdbRating = null, genres = emptyList())
        val row = CatalogRow("a", "Catalogue", key[1], "films", "Films", ContentType.MOVIE, items = listOf(film))
        cache.save(key, row)
        assertEquals(row, HomeCatalogSnapshots(files.root).read(key))
        assertNull(cache.read(listOf("2", key[1], "films", "en")))
        assertNull(cache.read(listOf("1", "https://b.example", "films", "en")))
        assertNull(cache.read(listOf("1", key[1], "films", "hi")))
        cache.save(key, row.copy(items = emptyList()))
        assertNull(cache.read(key))
    }
}
