package com.nuvio.app.features.streams

import android.app.Application
import com.nuvio.app.features.servers.ServerStreamSource
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StreamSearchSessionsTest {
    private var loads = 0

    @Before
    fun reset() = runBlocking {
        StreamSearchSessions.clear()
        loads = 0
    }

    @Test
    fun aSecondSearchForTheSameEpisodeReusesTheResults() = runBlocking {
        val first = StreamSearchSessions.search(PROFILE, targets(), forceRefresh = false).toList()
        val second = StreamSearchSessions.search(PROFILE, targets(), forceRefresh = false).toList()

        assertEquals(1, loads)
        assertEquals(first, second)
    }

    @Test
    fun forceRefreshStartsANewSearch() = runBlocking {
        StreamSearchSessions.search(PROFILE, targets(), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(), forceRefresh = true).toList()

        assertEquals(2, loads)
    }

    @Test
    fun anotherEpisodeIsASeparateSearch() = runBlocking {
        StreamSearchSessions.search(PROFILE, targets(episode = 1), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(episode = 2), forceRefresh = false).toList()

        assertEquals(2, loads)
    }

    @Test
    fun anotherProfileIsASeparateSearch() = runBlocking {
        StreamSearchSessions.search(PROFILE, targets(), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE + 1, targets(), forceRefresh = false).toList()

        assertEquals(2, loads)
    }

    @Test
    fun aChangedSourceSetupIsASeparateSearch() = runBlocking {
        StreamSearchSessions.search(PROFILE, targets(), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(sourceId = "server:other"), forceRefresh = false).toList()

        assertEquals(2, loads)
    }

    @Test
    fun aGenuinelyEmptySearchIsReusedBriefly() = runBlocking {
        val first = StreamSearchSessions.search(PROFILE, emptyTargets(), forceRefresh = false).toList()
        val second = StreamSearchSessions.search(PROFILE, emptyTargets(), forceRefresh = false).toList()

        assertEquals(1, loads)
        assertEquals(first, second)
    }

    @Test
    fun concurrentSearchesForTheSameEpisodeShareOneRound() = runBlocking {
        val slowTargets = targets(loader = {
            delay(200)
            listOf(StreamItem(name = "1080p", url = "https://example.com/1.mkv", addonName = "Server", addonId = "server:test"))
        })
        val first = async { StreamSearchSessions.search(PROFILE, slowTargets, forceRefresh = false).toList() }
        val second = async { StreamSearchSessions.search(PROFILE, slowTargets, forceRefresh = false).toList() }

        assertEquals(first.await(), second.await())
        assertEquals(1, loads)
    }

    @Test
    fun reuseTtlDependsOnHowTheSearchEnded() {
        val stream = StreamItem(name = "1080p", url = "https://example.com/1.mkv", addonName = "Addon", addonId = "addon:test")
        val clean = listOf(StreamLoadCompletion.Addon(AddonStreamGroup("Addon", "addon:test", listOf(stream))))
        val partial = clean + StreamLoadCompletion.PluginScraper("plugin:test", emptyList(), error = "timeout")
        val genuineEmpty = listOf(StreamLoadCompletion.Addon(AddonStreamGroup("Addon", "addon:test", emptyList())))
        val errorEmpty = listOf(
            StreamLoadCompletion.Addon(AddonStreamGroup("Addon", "addon:test", emptyList(), error = "timeout")),
        )
        val pluginErrorEmpty = listOf(StreamLoadCompletion.PluginScraper("plugin:test", emptyList(), error = "timeout"))

        assertEquals(STREAM_SEARCH_COMPLETED_TTL_MS, streamSearchReuseTtlMs(clean, pluginsSkipped = false, abandoned = false))
        assertEquals(STREAM_SEARCH_SHORT_TTL_MS, streamSearchReuseTtlMs(partial, pluginsSkipped = false, abandoned = false))
        assertEquals(STREAM_SEARCH_SHORT_TTL_MS, streamSearchReuseTtlMs(genuineEmpty, pluginsSkipped = false, abandoned = false))
        assertNull(streamSearchReuseTtlMs(errorEmpty, pluginsSkipped = false, abandoned = false))
        assertNull(streamSearchReuseTtlMs(pluginErrorEmpty, pluginsSkipped = false, abandoned = false))
        assertNull(streamSearchReuseTtlMs(clean, pluginsSkipped = true, abandoned = false))
        assertNull(streamSearchReuseTtlMs(clean, pluginsSkipped = false, abandoned = true))
        // Parked for playback (play pressed before the search ended): what
        // was found is kept even with plugins skipped or no subscriber left.
        assertEquals(
            STREAM_SEARCH_COMPLETED_TTL_MS,
            streamSearchReuseTtlMs(clean, pluginsSkipped = true, abandoned = true, parked = true),
        )
        assertEquals(
            STREAM_SEARCH_COMPLETED_TTL_MS,
            streamSearchReuseTtlMs(partial, pluginsSkipped = true, abandoned = false, parked = true),
        )
        // But an empty parked result with an error is still never kept.
        assertNull(streamSearchReuseTtlMs(errorEmpty, pluginsSkipped = true, abandoned = false, parked = true))
    }

    @Test
    fun releaseIdleSessionsKeepsTheTwoMostRecentSearches() = runBlocking {
        StreamSearchSessions.search(PROFILE, targets(episode = 1), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(episode = 2), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(episode = 3), forceRefresh = false).toList()
        assertEquals(3, loads)

        StreamSearchSessions.releaseIdleSessions()
        delay(300)

        // The two most recent survive the release; the oldest is searched again.
        StreamSearchSessions.search(PROFILE, targets(episode = 3), forceRefresh = false).toList()
        StreamSearchSessions.search(PROFILE, targets(episode = 2), forceRefresh = false).toList()
        assertEquals(3, loads)
        StreamSearchSessions.search(PROFILE, targets(episode = 1), forceRefresh = false).toList()
        assertEquals(4, loads)
    }

    @Test
    fun screenStateReuseFollowsTheSameRule() {
        val now = 1_000_000L
        val stream = StreamItem(name = "1080p", url = "https://example.com/1.mkv", addonName = "Addon", addonId = "addon:test")
        val withStreams = listOf(AddonStreamGroup("Addon", "addon:test", listOf(stream)))
        val empty = listOf(AddonStreamGroup("Addon", "addon:test", emptyList()))

        // Still loading: join it.
        assertTrue(StreamsUiState(groups = empty, isAnyLoading = true).isReusableStreamSearch(now))
        // Empty with an error: never reused, however fresh.
        assertFalse(
            StreamsUiState(groups = empty, searchFinishedAtMs = now, searchHadError = true)
                .isReusableStreamSearch(now),
        )
        // Genuinely empty: brief reuse only.
        assertTrue(StreamsUiState(groups = empty, searchFinishedAtMs = now).isReusableStreamSearch(now))
        assertFalse(
            StreamsUiState(groups = empty, searchFinishedAtMs = now - STREAM_SEARCH_SHORT_TTL_MS)
                .isReusableStreamSearch(now),
        )
        // Partial (streams plus an error): brief reuse only.
        assertTrue(
            StreamsUiState(groups = withStreams, searchFinishedAtMs = now, searchHadError = true)
                .isReusableStreamSearch(now),
        )
        assertFalse(
            StreamsUiState(
                groups = withStreams,
                searchFinishedAtMs = now - STREAM_SEARCH_SHORT_TTL_MS,
                searchHadError = true,
            ).isReusableStreamSearch(now),
        )
        // Clean: reused until the completed TTL, then searched again (links expire).
        assertTrue(StreamsUiState(groups = withStreams, searchFinishedAtMs = now).isReusableStreamSearch(now))
        assertFalse(
            StreamsUiState(groups = withStreams, searchFinishedAtMs = now - STREAM_SEARCH_COMPLETED_TTL_MS)
                .isReusableStreamSearch(now),
        )
        // Not from a search: streams are kept, an empty config state is rechecked.
        assertTrue(StreamsUiState(groups = withStreams).isReusableStreamSearch(now))
        assertFalse(StreamsUiState(groups = empty).isReusableStreamSearch(now))
    }

    @Test
    fun sharedInFlightSearchRunsOnceAndKeepsNothingAfterwards() = runBlocking {
        val shared = SharedInFlightSearches<String, Int>()
        var runs = 0
        val first = async {
            shared.share("same") {
                runs++
                delay(100)
                runs
            }
        }
        val second = async {
            shared.share("same") {
                runs++
                runs
            }
        }
        assertEquals(1, first.await())
        assertEquals(1, second.await())
        assertEquals(1, runs)

        // Finished: the next identical request searches again instead of reusing a cache.
        assertEquals(2, shared.share("same") { ++runs })

        // Failed: nothing is kept either.
        assertFailsWith<IllegalStateException> {
            shared.share("failing") { throw IllegalStateException("timeout") }
        }
        assertEquals(3, shared.share("failing") { ++runs })
    }

    private fun emptyTargets() = StreamSearchTargets(
        type = "series",
        videoId = "tt2026:1:1",
        season = 1,
        episode = 1,
        streamAddons = emptyList(),
        serverSources = listOf(
            ServerStreamSource(addonId = "server:test", addonName = "Server", preferred = false) {
                loads++
                emptyList()
            },
        ),
        pluginProviderGroups = emptyList(),
    )

    private fun targets(
        episode: Int = 1,
        sourceId: String = "server:test",
        loader: (suspend () -> List<StreamItem>)? = null,
    ) = StreamSearchTargets(
        type = "series",
        videoId = "tt2026:1:$episode",
        season = 1,
        episode = episode,
        streamAddons = emptyList(),
        serverSources = listOf(
            ServerStreamSource(addonId = sourceId, addonName = "Server", preferred = false) {
                loads++
                loader?.invoke() ?: listOf(
                    StreamItem(name = "1080p", url = "https://example.com/$episode.mkv", addonName = "Server", addonId = sourceId),
                )
            },
        ),
        pluginProviderGroups = emptyList(),
    )

    private companion object {
        const val PROFILE = 1
    }
}
