package com.nuvio.app.features.privatehome

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivateHomeModelsTest {

    @Test
    fun disabledVaultHidesNothing() {
        val state = PrivateHomeState(
            config = PrivateHomeConfig(enabled = false, pinSalt = "s", pinHash = "h"),
            items = listOf(
                PrivateHomeItem(type = "movie", id = "tt1234567", name = "Filme"),
            ),
        )
        assertFalse(state.isActive)
        assertTrue(state.vaultKeys.isEmpty())
        assertFalse(state.isPrivateTitle("movie", "tt1234567"))
    }

    @Test
    fun sameTitleMatchesAcrossImdbTmdbAndAddonIds() {
        val item = PrivateHomeItem(
            type = "series",
            id = "tmdb:1399",
            name = "Serie",
            keys = privateTitleKeys(
                type = "series",
                id = "tmdb:1399",
                imdbId = "tt0944947",
                tmdbId = 1399,
            ),
        )
        val vaultKeys = privateVaultKeys(listOf(item))
        // Biblioteca conhece IMDb+TMDB, continuar assistindo so o pai,
        // busca pode trazer o id do addon: todos casam.
        assertTrue(
            isPrivateTitle(
                vaultKeys,
                privateTitleKeys("series", "tt0944947", imdbId = "tt0944947", tmdbId = 1399),
            ),
        )
        assertTrue(isPrivateTitle(vaultKeys, privateTitleKeys("tv", "tmdb:1399")))
        assertFalse(isPrivateTitle(vaultKeys, privateTitleKeys("movie", "tmdb:1399")))
        assertFalse(isPrivateTitle(vaultKeys, privateTitleKeys("series", "tt1111111")))
    }

    @Test
    fun episodeStyleIdStillFindsImdbKey() {
        val keys = privateTitleKeys("series", "tt0944947:1:2")
        assertTrue("imdb:tt0944947" in keys)
    }

    @Test
    fun upsertEnrichesAliasesInsteadOfDuplicating() {
        val first = PrivateHomeItem(
            type = "movie",
            id = "addon:42",
            name = "Filme",
            keys = privateTitleKeys("movie", "addon:42", imdbId = "tt1234567"),
        )
        val enriched = PrivateHomeItem(
            type = "movie",
            id = "tt1234567",
            name = "Filme",
            poster = "https://example.invalid/p.jpg",
            keys = privateTitleKeys("movie", "tt1234567", tmdbId = 42),
        )
        val items = upsertPrivateHomeItem(listOf(first), enriched)
        assertEquals(1, items.size)
        assertTrue("tmdb:movie:42" in items.single().keys)
        assertEquals("https://example.invalid/p.jpg", items.single().poster)
    }

    @Test
    fun removeByAnyAlias() {
        val item = PrivateHomeItem(
            type = "movie",
            id = "tt1234567",
            name = "Filme",
            keys = privateTitleKeys("movie", "tt1234567", tmdbId = 42),
        )
        val remaining = removePrivateHomeItem(
            listOf(item),
            privateTitleKeys("movie", "tmdb:42"),
        )
        assertTrue(remaining.isEmpty())
    }

    @Test
    fun payloadRoundTripsAndCorruptPayloadFallsBackToDefaults() {
        val payload = PrivateHomePayload(
            config = PrivateHomeConfig(
                enabled = true,
                pinSalt = "salt",
                pinHash = "hash",
                hideSettingsEntry = true,
                failedPinAttempts = 3,
                pinLockedUntilEpochMs = 123L,
            ),
            items = listOf(
                PrivateHomeItem(
                    type = "movie",
                    id = "tt1234567",
                    name = "Filme: Parte \"Um\"\n",
                    poster = "https://example.invalid/p.jpg",
                    keys = privateTitleKeys("movie", "tt1234567"),
                    addedAtEpochMs = 99L,
                ),
            ),
        )
        assertEquals(payload, decodePrivateHomePayload(encodePrivateHomePayload(payload)))
        assertEquals(PrivateHomePayload(), decodePrivateHomePayload("{quebrado"))
        assertEquals(PrivateHomePayload(), decodePrivateHomePayload(null))
    }
}
