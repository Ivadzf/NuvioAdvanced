package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogRedaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvVodM3uTest {
    private val payload = """
        #EXTM3U
        #EXTINF:-1 tvg-logo="https://img.example/filme.jpg" group-title="Filmes | Ação",Cidade de Deus (2002)
        https://cdn.example/movie/usuario/senha/1.mp4
        #EXTINF:-1 group-title="Filmes | Ação",Tropa de Elite
        #EXTVLCOPT:http-user-agent=AgenteTeste/1.0
        https://cdn.example/filme2.mkv
        #EXTINF:-1 tvg-logo="https://img.example/serie.jpg" group-title="Séries",Minha Série S01E02 - O Começo
        https://cdn.example/series/usuario/senha/12.mp4
        #EXTINF:-1 group-title="Séries",Minha Série S01E01 - Piloto
        https://cdn.example/series/usuario/senha/11.mp4
        #EXTINF:-1 tvg-name="Outra Série S02E03" group-title="Séries",Episódio Solto
        https://cdn.example/series/usuario/senha/23.mp4
        #EXTINF:-1 group-title="Séries",Sem Padrao Nenhum
        https://cdn.example/filme3.mp4
    """.trimIndent()

    @Test
    fun moviesSeriesCategoriesAndEpisodes() {
        val catalog = parseLiveTvVodM3u(payload, sourceId = "vod:test", sourceName = "Minha lista")

        assertEquals(3, catalog.movies.items.size)
        val cidade = catalog.movies.items.first { it.name == "Cidade de Deus" }
        assertEquals("2002", cidade.year)
        assertEquals("https://img.example/filme.jpg", cidade.posterUrl)
        assertEquals("mp4", cidade.extension)
        assertEquals("vod:test", cidade.sourceId)
        assertEquals(listOf("Filmes | Ação", "Séries"), catalog.movies.categories.map { it.name })

        val tropa = catalog.movies.items.first { it.name == "Tropa de Elite" }
        assertEquals("AgenteTeste/1.0", tropa.headers["User-Agent"])

        assertEquals(2, catalog.series.items.size)
        val minha = catalog.series.items.first { it.name == "Minha Série" }
        val episodes = catalog.episodesBySeriesId[minha.id].orEmpty()
        assertEquals(listOf(1, 2), episodes.map { it.episodeNumber })
        assertEquals("Piloto", episodes.first().title)
        assertTrue(episodes.all { it.streamUrl.startsWith("https://") })

        // SxxExx so no tvg-name tambem agrupa como serie.
        val outra = catalog.series.items.first { it.name == "Outra Série" }
        val outraEpisodes = catalog.episodesBySeriesId[outra.id].orEmpty()
        assertEquals(1, outraEpisodes.size)
        assertEquals(2, outraEpisodes.first().season)
        assertEquals(3, outraEpisodes.first().episodeNumber)
    }

    @Test
    fun seriesAfterManyMoviesAreNotCutByMovieBudget() {
        // Regressao: lista real vem com dezenas de milhares de filmes
        // primeiro e as series depois; teto unico em ordem de arquivo
        // cortava antes da primeira serie (Sob demanda so com filmes).
        // O teto e por tipo: filme alem do orcamento nao consome o
        // orcamento de series/episodios, e vice-versa.
        val bigPayload = buildString {
            appendLine("#EXTM3U")
            repeat(5) { index ->
                appendLine(
                    "#EXTINF:-1 group-title=\"FILMES | Drama\",Filme $index",
                )
                appendLine("https://cdn.example/movie/$index.mp4")
            }
            appendLine(
                "#EXTINF:-1 tvg-name=\"Minha Série S01E01\" " +
                    "group-title=\"SÉRIES | NETFLIX\",Minha Série S01E01",
            )
            appendLine("https://cdn.example/series/1.mp4")
            appendLine(
                "#EXTINF:-1 tvg-name=\"Minha Série S01E02\" " +
                    "group-title=\"SÉRIES | NETFLIX\",Minha Série S01E02",
            )
            appendLine("https://cdn.example/series/2.mp4")
            appendLine(
                "#EXTINF:-1 group-title=\"SÉRIES | NETFLIX\",Outra Série S01E01",
            )
            appendLine("https://cdn.example/series/3.mp4")
        }

        val catalog = parseLiveTvVodM3u(
            bigPayload,
            sourceId = "vod:test",
            sourceName = "Minha lista",
            maxMovies = 3,
            maxSeries = 1,
            maxEpisodes = 10,
        )

        assertEquals(3, catalog.movies.items.size)
        assertEquals(listOf("FILMES | Drama"), catalog.movies.categories.map { it.name })
        // Serie que vem depois dos filmes entra com os episodios;
        // serie nova alem do teto de series fica fora.
        assertEquals(1, catalog.series.items.size)
        val minha = catalog.series.items.single()
        assertEquals("Minha Série", minha.name)
        assertEquals(listOf("SÉRIES | NETFLIX"), catalog.series.categories.map { it.name })
        assertEquals(
            listOf(1, 2),
            catalog.episodesBySeriesId[minha.id].orEmpty().map { it.episodeNumber },
        )
    }

    @Test
    fun invalidAndEmptyListsAreClearErrors() {
        val invalid = assertFailsWith<LiveTvVodException> {
            parseLiveTvVodM3u("<html><body>erro</body></html>", "vod:x", "Lista")
        }
        assertEquals(LiveTvVodError.InvalidList, invalid.error)

        val empty = assertFailsWith<LiveTvVodException> {
            parseLiveTvVodM3u("#EXTM3U\n", "vod:x", "Lista")
        }
        assertEquals(LiveTvVodError.EmptyCatalog, empty.error)
    }

    @Test
    fun vodSourcesCodecRoundTrip() {
        val sources = listOf(
            LiveTvVodSource(
                id = "vod:m3u:1",
                name = "Lista 100% filmes",
                type = LiveTvVodSourceType.M3uUrl,
                url = "https://host.example/get.php?username=u&password=p&type=m3u_plus",
            ),
            LiveTvVodSource(
                id = "vod:xtream:2",
                name = "Painel",
                type = LiveTvVodSourceType.Xtream,
                url = "https://painel.example:8080",
                username = "usuario",
                password = "senha",
                isEnabled = false,
            ),
        )
        assertEquals(sources, decodeLiveTvVodSources(encodeLiveTvVodSources(sources)))
        assertEquals(emptyList(), decodeLiveTvVodSources(""))
        assertTrue(sources.all { it.isConfigured })
    }

    @Test
    fun hostLabelAndErrorSanitizingHideCredentials() {
        assertEquals(
            "host.example:8080",
            liveTvVodSourceHostLabel("https://usuario:senha@host.example:8080/get.php?password=senha"),
        )
        val sanitized = sanitizeVodErrorMessage(
            "Failed https://host.example/movie/usuario/senha/1.mp4?token=abc",
        )
        assertFalse(sanitized.contains("usuario"))
        assertFalse(sanitized.contains("senha"))
        assertFalse(sanitized.contains("token=abc"))
    }

    @Test
    fun logRedactionCoversXtreamVodPaths() {
        val movie = InAppLogRedaction.redactUrl("https://host.example/movie/usuario/senha/1.mp4")
        assertFalse(movie.contains("usuario"))
        assertFalse(movie.contains("senha"))
        val series = InAppLogRedaction.redactUrl("https://host.example/series/usuario/senha/2.mp4")
        assertFalse(series.contains("usuario"))
        assertFalse(series.contains("senha"))
        val api = InAppLogRedaction.redact(
            "GET https://host.example/player_api.php?username=usuario&password=senha&action=get_vod_streams",
        )
        assertFalse(api.contains("usuario"))
        assertFalse(api.contains("senha"))
    }
}
