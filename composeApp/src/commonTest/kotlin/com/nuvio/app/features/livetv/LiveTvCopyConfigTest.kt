package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvCopyConfigTest {
    @Test
    fun copiesSourcesGuideAndSwitchesOnly() {
        val copied = LiveTvConfigCopyStringKeys + LiveTvConfigCopyBooleanKeys
        assertTrue("playlists_blob" in copied)
        assertTrue("xtream_settings" in copied)
        assertTrue("stalker_settings" in copied)
        assertTrue("epg_sources_blob" in copied)
        assertTrue("epg_overrides_blob" in copied)
        assertTrue("vod_sources_blob" in copied)
        // Do perfil, nao copiam.
        assertFalse("favorite_channel_ids_blob" in copied)
        assertFalse("recent_channel_ids" in copied)
        assertFalse("last_watched_channel_id" in copied)
        assertFalse("program_reminders_blob" in copied)
        assertFalse("sports_followed_teams_blob" in copied)
        assertFalse("navigation_enabled" in copied)
        assertFalse("channel_view_mode" in copied)
    }

    @Test
    fun sourceDetectionNeedsARealSource() {
        assertFalse(liveTvStoredConfigHasSource(null, null, null, null))
        assertFalse(liveTvStoredConfigHasSource("", "[]", null, null))
        assertFalse(
            liveTvStoredConfigHasSource(
                null,
                null,
                "\u001F\u001F\u001F\u001Ftrue",
                "\u001F\u001F\u001Ftrue",
            ),
        )
        assertTrue(liveTvStoredConfigHasSource("https://example.com/list.m3u", null, null, null))
        assertTrue(liveTvStoredConfigHasSource(null, "[{\"id\":\"1\"}]", null, null))
        assertTrue(
            liveTvStoredConfigHasSource(
                null,
                null,
                "https://portal.example\u001F00:11:22:33:44:55\u001F\u001F\u001Ftrue",
                null,
            ),
        )
        assertTrue(
            liveTvStoredConfigHasSource(
                null,
                null,
                null,
                "https://server.example\u001Fuser\u001Fpass\u001Ftrue",
            ),
        )
        // So fonte VOD tambem conta como config de verdade.
        assertTrue(
            liveTvStoredConfigHasSource(
                null,
                null,
                null,
                null,
                vodSourcesBlob = encodeLiveTvVodSources(
                    listOf(
                        LiveTvVodSource(
                            id = "vod:m3u:1",
                            name = "Lista",
                            type = LiveTvVodSourceType.M3uUrl,
                            url = "https://host.example/lista.m3u",
                        ),
                    ),
                ),
            ),
        )
    }
}
