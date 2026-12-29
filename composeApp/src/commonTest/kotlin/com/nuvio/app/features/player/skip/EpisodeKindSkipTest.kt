package com.nuvio.app.features.player.skip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EpisodeKindSkipTest {

    private fun advance(
        kinds: Map<Int, Set<SkipEpisodeKind>?>,
        enabled: Set<SkipEpisodeKind>,
        first: Int = 1,
        last: Int = 10,
    ): Pair<Int, Int> = advancePastSkippedEpisodes(
        first = first,
        enabledKinds = enabled,
        kindsOf = { episode -> kinds[episode] },
        nextOf = { episode -> (episode + 1).takeIf { it <= last } },
    )

    @Test
    fun jumpsOverEnabledKindsOnly() {
        val kinds = mapOf(
            1 to setOf(SkipEpisodeKind.FILLER),
            2 to setOf(SkipEpisodeKind.RECAP),
            3 to emptySet(),
        )
        assertEquals(3 to 2, advance(kinds, setOf(SkipEpisodeKind.FILLER, SkipEpisodeKind.RECAP)))
        assertEquals(2 to 1, advance(kinds, setOf(SkipEpisodeKind.FILLER)))
        assertEquals(1 to 0, advance(kinds, emptySet()))
    }

    @Test
    fun unknownKindNeverSkips() {
        assertEquals(1 to 0, advance(emptyMap(), setOf(SkipEpisodeKind.FILLER)))
        val kinds = mapOf(1 to setOf(SkipEpisodeKind.FILLER))
        assertEquals(2 to 1, advance(kinds, setOf(SkipEpisodeKind.FILLER)))
    }

    @Test
    fun fillerFinaleStillPlays() {
        val kinds = (1..10).associateWith { setOf(SkipEpisodeKind.FILLER) }
        assertEquals(10 to 9, advance(kinds, setOf(SkipEpisodeKind.FILLER)))
    }

    @Test
    fun parseJikanFlags() {
        assertEquals(
            setOf(SkipEpisodeKind.FILLER),
            parseJikanEpisodeKinds("""{"data":{"mal_id":26,"filler":true,"recap":false}}"""),
        )
        assertEquals(
            setOf(SkipEpisodeKind.RECAP),
            parseJikanEpisodeKinds("""{"data":{"filler":false,"recap":true}}"""),
        )
        assertEquals(emptySet(), parseJikanEpisodeKinds("""{"data":{"filler":false,"recap":false}}"""))
        assertNull(parseJikanEpisodeKinds("""{"status":404}"""))
        assertNull(parseJikanEpisodeKinds("not json"))
    }
}
