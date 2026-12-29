package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvVodMatchTest {

    private fun item(
        id: String,
        categoryId: String? = null,
        addedSeconds: Long? = null,
    ) = LiveTvVodItem(
        id = id,
        remoteId = id,
        kind = LiveTvVodKind.Movies,
        name = "Titulo $id",
        categoryId = categoryId,
        addedSeconds = addedSeconds,
    )

    @Test
    fun sectionsRecentFirstThenCategoriesThenUncategorized() {
        val categories = listOf(
            LiveTvVodCategory(id = "acao", name = "Acao"),
            LiveTvVodCategory(id = "drama", name = "Drama"),
            LiveTvVodCategory(id = "vazia", name = "Vazia"),
        )
        val items = listOf(
            item("1", categoryId = "drama", addedSeconds = 100),
            item("2", categoryId = "acao", addedSeconds = 300),
            item("3", categoryId = "acao"),
            item("4", categoryId = null),
            item("5", categoryId = "desconhecida"),
        )
        val sections = buildLiveTvVodSections(
            categories = categories,
            items = items,
            recentlyAddedTitle = "Recentes",
            uncategorizedTitle = "Sem categoria",
        )
        assertEquals(listOf("Recentes", "Acao", "Drama", "Sem categoria"), sections.map { it.title })
        assertEquals(listOf("2", "1"), sections[0].items.map { it.id })
        assertEquals(2, sections[1].totalCount)
        assertEquals(listOf("4", "5"), sections[3].items.map { it.id })
    }

    @Test
    fun sectionsCapRowButKeepTotal() {
        val items = (1..45).map { index -> item(index.toString(), categoryId = "acao") }
        val sections = buildLiveTvVodSections(
            categories = listOf(LiveTvVodCategory(id = "acao", name = "Acao")),
            items = items,
            recentlyAddedTitle = "Recentes",
            uncategorizedTitle = "Sem categoria",
        )
        assertEquals(1, sections.size)
        assertEquals(LIVE_TV_VOD_ROW_MAX_ITEMS, sections[0].items.size)
        assertEquals(45, sections[0].totalCount)
    }

    @Test
    fun cleanQueryStripsQualityTagsAndYear() {
        assertEquals("O Anjo da Liberdade", cleanVodMatchQuery("O Anjo da Liberdade 4K"))
        assertEquals("Cidade de Deus", cleanVodMatchQuery("Cidade de Deus (2002) [L] Dublado"))
        assertEquals("Gravity of Her", cleanVodMatchQuery("Gravity of Her [L]"))
    }

    @Test
    fun extractImdbIdFromPastedText() {
        assertEquals("tt0111161", extractVodMatchImdbId("tt0111161"))
        assertEquals("tt0111161", extractVodMatchImdbId("https://www.imdb.com/title/tt0111161/"))
        assertNull(extractVodMatchImdbId("Um Sonho de Liberdade"))
    }

    @Test
    fun parseSearchResultsMovieAndTv() {
        val moviePayload = """
            {"results":[{"id":278,"title":"Um Sonho de Liberdade","release_date":"1994-09-23",
            "poster_path":"/poster.jpg","overview":"Sinopse","vote_average":8.7}]}
        """.trimIndent()
        val movies = parseVodMatchResults(moviePayload, "movie")
        assertEquals(1, movies.size)
        assertEquals(278, movies[0].tmdbId)
        assertEquals("1994", movies[0].year)
        assertEquals("https://image.tmdb.org/t/p/w500/poster.jpg", movies[0].posterUrl)

        val findPayload = """
            {"movie_results":[],"tv_results":[{"id":1396,"name":"Breaking Bad",
            "first_air_date":"2008-01-20","poster_path":null,"overview":"","vote_average":0}]}
        """.trimIndent()
        val series = parseVodMatchResults(findPayload, "tv")
        assertEquals(1, series.size)
        assertEquals("Breaking Bad", series[0].name)
        assertNull(series[0].posterUrl)
        assertNull(series[0].plot)
        assertNull(series[0].rating)
    }

    @Test
    fun overrideChangesDisplayKeepsSourceFields() {
        val original = item("1", categoryId = "acao").copy(
            name = "Nome Errado 4K",
            posterUrl = "https://img.example/errado.jpg",
            streamUrl = "https://cdn.example/filme.mp4",
        )
        val corrected = original.withVodMatchOverride(
            LiveTvVodMatchOverride(
                tmdbId = 278,
                mediaType = "movie",
                name = "Um Sonho de Liberdade",
                posterUrl = "https://image.tmdb.org/t/p/w500/poster.jpg",
                year = "1994",
            ),
        )
        assertEquals("Um Sonho de Liberdade", corrected.name)
        assertEquals("1994", corrected.year)
        assertEquals("https://cdn.example/filme.mp4", corrected.streamUrl)
        assertEquals("acao", corrected.categoryId)
        assertTrue(original.withVodMatchOverride(null) === original)
    }
}
