package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvLocalPlaylistTest {
    @Test
    fun vodLocalFileSourceRoundTripsThroughProfileBlob() {
        val source = LiveTvVodSource(
            id = "vod:m3ulocalfile:abc",
            name = "Minha lista",
            type = LiveTvVodSourceType.M3uLocalFile,
            url = "content://com.android.externalstorage.documents/document/primary%3Alista.m3u8",
        )
        assertTrue(source.isConfigured)
        val decoded = decodeLiveTvVodSources(encodeLiveTvVodSources(listOf(source)))
        assertEquals(listOf(source), decoded)
    }

    @Test
    fun vodLocalFileSourceNeedsReference() {
        val source = LiveTvVodSource(
            id = "vod:m3ulocalfile:empty",
            name = "Sem arquivo",
            type = LiveTvVodSourceType.M3uLocalFile,
            url = "",
        )
        assertFalse(source.isConfigured)
    }

    @Test
    fun resolvedVodSourcesIncludeLocalFile() {
        val state = LiveTvUiState(
            vodSources = listOf(
                LiveTvVodSource(
                    id = "vod:m3ulocalfile:abc",
                    name = "Minha lista",
                    type = LiveTvVodSourceType.M3uLocalFile,
                    url = "content://example/lista.m3u",
                ),
            ),
        )
        val resolved = liveTvResolvedVodSources(state)
        assertEquals(1, resolved.size)
        assertEquals(LiveTvVodSourceType.M3uLocalFile, resolved.single().type)
    }
}
