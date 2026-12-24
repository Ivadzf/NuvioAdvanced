package com.nuvio.app.features.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SearchEpisodeQueryTest {
    @Test
    fun parsesSeasonEpisodeForms() {
        assertEquals(
            EpisodeSearchQuery("reacher", 2, 5),
            parseEpisodeSearchQuery("reacher s2e5"),
        )
        assertEquals(
            EpisodeSearchQuery("Reacher", 2, 5),
            parseEpisodeSearchQuery("Reacher T2E5"),
        )
        assertEquals(
            EpisodeSearchQuery("reacher", 2, 5),
            parseEpisodeSearchQuery("reacher 2x05"),
        )
        assertEquals(
            EpisodeSearchQuery("the boys", 4, 1),
            parseEpisodeSearchQuery("s4e1 the boys"),
        )
        assertEquals(
            EpisodeSearchQuery("dark", 0, 3),
            parseEpisodeSearchQuery("dark s0e3"),
        )
    }

    @Test
    fun plainTitlesAreNotEpisodeQueries() {
        assertNull(parseEpisodeSearchQuery("reacher"))
        assertNull(parseEpisodeSearchQuery("24 horas"))
        assertNull(parseEpisodeSearchQuery(""))
    }

    @Test
    fun tokenAloneOrInsideWordDoesNotMatch() {
        assertNull(parseEpisodeSearchQuery("s2e5"))
        assertNull(parseEpisodeSearchQuery("reacher xs2e5"))
        assertNull(parseEpisodeSearchQuery("reacher s2e5x"))
        assertNull(parseEpisodeSearchQuery("reacher s2e0"))
    }
}
