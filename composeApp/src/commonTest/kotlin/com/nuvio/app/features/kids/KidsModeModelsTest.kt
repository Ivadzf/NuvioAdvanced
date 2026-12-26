package com.nuvio.app.features.kids

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KidsModeModelsTest {

    private fun activeConfig(
        maxAge: Int? = 12,
        hideUnknownRating: Boolean = true,
        kidsOnlyPack: Boolean = false,
        noHorrorPack: Boolean = false,
        noAdultChannelsPack: Boolean = true,
        onlyPortuguesePack: Boolean = false,
        adultKeywordsExtra: List<String> = emptyList(),
    ) = KidsModeConfig(
        enabled = true,
        pinSalt = "salt",
        pinHash = "hash",
        maxAge = maxAge,
        hideUnknownRating = hideUnknownRating,
        kidsOnlyPack = kidsOnlyPack,
        noHorrorPack = noHorrorPack,
        noAdultChannelsPack = noAdultChannelsPack,
        onlyPortuguesePack = onlyPortuguesePack,
        adultKeywordsExtra = adultKeywordsExtra,
    )

    private fun title(
        ageRatingRaw: String? = null,
        genres: List<String> = emptyList(),
        language: String? = null,
        name: String = "Titulo",
    ) = KidsContent(
        kind = KidsContentKind.TITLE,
        title = name,
        genres = genres,
        ageRatingRaw = ageRatingRaw,
        language = language,
    )

    @Test
    fun parsesBrazilianAndInternationalRatings() {
        assertEquals(0, parseKidsAgeRating("L"))
        assertEquals(0, parseKidsAgeRating("Livre"))
        assertEquals(10, parseKidsAgeRating("10"))
        assertEquals(12, parseKidsAgeRating("BR:12"))
        assertEquals(14, parseKidsAgeRating("14 anos"))
        assertEquals(16, parseKidsAgeRating("A16"))
        assertEquals(18, parseKidsAgeRating("18+"))
        assertEquals(0, parseKidsAgeRating("TV-Y"))
        assertEquals(7, parseKidsAgeRating("TV-Y7"))
        assertEquals(10, parseKidsAgeRating("TV-PG"))
        assertEquals(10, parseKidsAgeRating("PG"))
        assertEquals(13, parseKidsAgeRating("PG-13"))
        assertEquals(14, parseKidsAgeRating("TV-14"))
        assertEquals(17, parseKidsAgeRating("R"))
        assertEquals(18, parseKidsAgeRating("TV-MA"))
        assertEquals(18, parseKidsAgeRating("NC-17"))
    }

    @Test
    fun unknownRatingIsNeverInvented() {
        assertNull(parseKidsAgeRating(null))
        assertNull(parseKidsAgeRating(""))
        assertNull(parseKidsAgeRating("NR"))
        assertNull(parseKidsAgeRating("unrated"))
        assertNull(parseKidsAgeRating("sem classificacao"))
        assertNull(parseKidsAgeRating("banana"))
    }

    @Test
    fun maxAgeBlocksAboveAndUnknownFollowsSetting() {
        val config = activeConfig(maxAge = 12)
        assertTrue(kidsAllows(config, title(ageRatingRaw = "L")))
        assertTrue(kidsAllows(config, title(ageRatingRaw = "12")))
        assertFalse(kidsAllows(config, title(ageRatingRaw = "14")))
        assertFalse(kidsAllows(config, title(ageRatingRaw = "TV-MA")))
        // Desconhecido: padrao esconder.
        assertFalse(kidsAllows(config, title(ageRatingRaw = null)))

        val showingUnknown = activeConfig(maxAge = 12, hideUnknownRating = false)
        assertTrue(kidsAllows(showingUnknown, title(ageRatingRaw = null)))
        assertFalse(kidsAllows(showingUnknown, title(ageRatingRaw = "16")))

        val noCap = activeConfig(maxAge = null)
        assertTrue(kidsAllows(noCap, title(ageRatingRaw = "18")))
        assertTrue(kidsAllows(noCap, title(ageRatingRaw = null)))
    }

    @Test
    fun channelWithoutRatingIsDecidedByPacks() {
        val config = activeConfig(maxAge = 0, hideUnknownRating = true)
        val channel = KidsContent(
            kind = KidsContentKind.CHANNEL,
            title = "Globo",
            category = "Abertos",
        )
        assertTrue(kidsAllows(config, channel))

        val adult = channel.copy(title = "Canal Adulto", category = "Adultos")
        assertFalse(kidsAllows(config, adult))

        val kidsOnly = activeConfig(maxAge = null, kidsOnlyPack = true)
        assertFalse(kidsAllows(kidsOnly, channel))
        assertTrue(
            kidsAllows(
                kidsOnly,
                channel.copy(title = "Discovery Kids", category = "Infantil"),
            ),
        )
    }

    @Test
    fun packsCombine() {
        val config = activeConfig(
            maxAge = null,
            kidsOnlyPack = true,
            noHorrorPack = true,
            onlyPortuguesePack = true,
        )
        assertTrue(
            kidsAllows(
                config,
                title(genres = listOf("Animação", "Família"), language = "pt-BR"),
            ),
        )
        assertFalse(
            kidsAllows(config, title(genres = listOf("Drama"), language = "pt")),
        )
        assertFalse(
            kidsAllows(
                config,
                title(genres = listOf("Animation", "Horror"), language = "pt"),
            ),
        )
        assertFalse(
            kidsAllows(
                config,
                title(genres = listOf("Animation"), language = "en"),
            ),
        )
        // Sem idioma declarado fica, como no filtro so PT do Lote 1.
        assertTrue(kidsAllows(config, title(genres = listOf("Animation"))))
    }

    @Test
    fun adultKeywordsMatchWholeWordsAndExtras() {
        assertTrue(kidsKeywordMatches("Canais Adultos HD", "adulto"))
        assertTrue(kidsKeywordMatches("XXX Premium", "xxx"))
        assertTrue(kidsKeywordMatches("Filmes 18+", "18+"))
        assertFalse(kidsKeywordMatches("Hot Wheels TV", "adulto"))
        assertFalse(kidsKeywordMatches("Adulting Series", "kids"))

        val config = activeConfig(
            maxAge = null,
            adultKeywordsExtra = listOf("noite"),
        )
        val vod = KidsContent(
            kind = KidsContentKind.USER_VOD,
            title = "Sessao da Noite",
            category = "Filmes",
        )
        assertFalse(kidsAllows(config, vod))
    }

    @Test
    fun disabledModeAllowsEverything() {
        val off = KidsModeConfig(enabled = false, maxAge = 0, kidsOnlyPack = true)
        assertTrue(kidsAllows(off, title(ageRatingRaw = "18")))
        // Ligado sem PIN nunca filtra (nao da pra ligar sem PIN).
        val noPin = KidsModeConfig(enabled = true, maxAge = 0)
        assertTrue(kidsAllows(noPin, title(ageRatingRaw = "18")))
    }

    @Test
    fun pinValidationHashAndGrowingWait() {
        assertTrue(kidsPinIsValid("1234"))
        assertFalse(kidsPinIsValid("123"))
        assertFalse(kidsPinIsValid("12a4"))
        assertTrue(kidsPinHashMatches("abc123", "abc123"))
        assertFalse(kidsPinHashMatches("abc123", "abc124"))
        assertFalse(kidsPinHashMatches("", "abc123"))

        assertEquals(0, kidsPinWaitSeconds(0))
        assertEquals(0, kidsPinWaitSeconds(2))
        assertEquals(5, kidsPinWaitSeconds(3))
        assertEquals(15, kidsPinWaitSeconds(4))
        assertEquals(30, kidsPinWaitSeconds(5))
        assertEquals(60, kidsPinWaitSeconds(6))
        assertEquals(120, kidsPinWaitSeconds(7))
        assertEquals(300, kidsPinWaitSeconds(20))
    }

    @Test
    fun configEncodeDecodeRoundTrip() {
        val config = activeConfig(
            maxAge = null,
            hideUnknownRating = false,
            kidsOnlyPack = true,
            adultKeywordsExtra = listOf("noite", "premium 18"),
        ).copy(failedPinAttempts = 4, pinLockedUntilEpochMs = 123456L)
        assertEquals(config, decodeKidsModeConfig(encodeKidsModeConfig(config)))
        assertEquals(KidsModeConfig(), decodeKidsModeConfig(null))
        assertEquals(KidsModeConfig(), decodeKidsModeConfig("lixo sem igual"))
        // Payload antigo sem os campos novos mantem os padroes.
        val partial = decodeKidsModeConfig("enabled=1\nsalt=s\nhash=h")
        assertTrue(partial.isActive)
        assertEquals(12, partial.maxAge)
        assertTrue(partial.hideUnknownRating)
        assertTrue(partial.noAdultChannelsPack)
    }
}
