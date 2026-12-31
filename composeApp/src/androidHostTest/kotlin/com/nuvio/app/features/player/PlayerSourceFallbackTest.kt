package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import androidx.compose.ui.Modifier
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerSourceFallbackTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val failedUrl = "https://example.com/failed.mkv"
    private val candidates = (1..5).map { index ->
        StreamItem(name = "Source $index", url = "https://example.com/source-$index.mkv", addonName = "Test", addonId = "test")
    }

    @Before
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_watch_progress", "nuvio_player_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        PlayerSettingsStorage.initialize(context)
        WatchProgressStorage.initialize(context)
        WatchProgressRepository.clearLocalState()
    }

    @After
    fun cleanup() {
        scope.cancel()
        WatchProgressRepository.clearLocalState()
    }

    @Test
    fun nextCandidateIsTheFirstMatchNotTriedYet() {
        val tried = setOfNotNull(candidates[0].playerSourceIdentityKey())

        val next = nextSourceFallbackCandidate(candidates, settings(), tried)

        assertEquals(candidates[1], next)
    }

    @Test
    fun otherCopiesOfTheFailedTorrentAreSkipped() {
        val sameTorrent = StreamItem(name = "Same", url = "https://example.com/same.mkv", infoHash = HASH, addonName = "Test", addonId = "test")
        val other = candidates[0]

        val next = nextSourceFallbackCandidate(listOf(sameTorrent, other), settings(), emptySet(), failedInfoHash = HASH)

        assertEquals(other, next)
    }

    @Test
    fun noCandidateWhenEverySourceWasTried() {
        val tried = candidates.mapNotNull { it.playerSourceIdentityKey() }.toSet()

        assertNull(nextSourceFallbackCandidate(candidates, settings(), tried))
    }

    @Test
    fun regexModeOnlyFallsBackToMatchingSources() {
        val regexSettings = settings().copy(streamAutoPlayMode = StreamAutoPlayMode.REGEX_MATCH, streamAutoPlayRegex = "Source 3")

        assertEquals(candidates[2], nextSourceFallbackCandidate(candidates, regexSettings, emptySet()))
    }

    @Test
    fun replacementBeforePlaybackStartedKeepsTheResumePosition() {
        val runtime = runtime(initialPositionMs = 120_000L)

        runtime.playReplacementSource(candidates[0], candidates[0].url!!, "tt2026")

        assertEquals(candidates[0].url, runtime.activeSourceUrl)
        assertEquals(120_000L, runtime.activeInitialPositionMs)
        assertEquals(candidates[0].url, runtime.autoSelectedSourceUrl)
    }

    @Test
    fun anEarlyEndArmsTheDeadSourceFallbackAtTheRealPosition() {
        val runtime = runtime()
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(
            isLoading = false, isPlaying = true, positionMs = 420_000L, durationMs = 1_200_000L,
        ))
        // The stream dies: mpv with keep-open reports EOF at the end of the file.
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(
            isLoading = false, isEnded = true, positionMs = 1_200_000L, durationMs = 1_200_000L,
        ))

        assertTrue(runtime.playbackSnapshot.endedEarly)
        assertFalse(runtime.playbackSnapshot.isEnded)
        assertEquals(420_000L, runtime.playbackSnapshot.positionMs)
        assertEquals(420_000L, runtime.abruptEndPositionMs)
    }

    @Test
    fun noFallbackAfterTheConfiguredNumberOfSources() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayFallbackMaxSources = 2)
        runtime.sourceFallbackAttempts = 2

        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun sourcePickedByTheUserFallsBackToo() {
        val runtime = runtime(autoSelected = false)

        assertTrue(runtime.tryFallbackToNextSourceAfterError("HTTP 404 [ERROR_CODE_IO_BAD_HTTP_STATUS]"))
        assertEquals(candidates[0].url, runtime.activeSourceUrl)
    }

    @Test
    fun engineSwitchOnErrorDoesNotBlockDeadSourceFallback() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(autoSwitchPlaybackEngineOnError = true)

        assertTrue(runtime.tryFallbackToNextSourceAfterError("HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]"))
        assertEquals(candidates[0].url, runtime.activeSourceUrl)
    }

    @Test
    fun failureAfterPlaybackStartedFallsBackKeepingPosition() {
        val runtime = runtime()
        runtime.initialLoadCompleted = true
        runtime.playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 754_000L)

        assertTrue(runtime.tryFallbackToNextSourceAfterError("Source error [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]"))
        assertEquals(candidates[0].url, runtime.activeSourceUrl)
        assertEquals(754_000L, runtime.activeInitialPositionMs)
    }

    @Test
    fun manualSourceSelectionModeFallsBack() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL)

        assertTrue(runtime.tryFallbackToNextSourceAfterError("failed"))
        assertEquals(candidates[0].url, runtime.activeSourceUrl)
    }

    @Test
    fun startupTimeoutFallsBackForManualAndAutoSelectedSource() {
        // Origin PR#652: fonte pendurada sem comecar troca tenha sido
        // escolhida na mao ou automaticamente (contagem/cancelar na tela).
        assertTrue(runtime(autoSelected = false).tryFallbackToNextSourceAfterError("slow", startupTimeout = true))
        assertTrue(runtime(autoSelected = true).tryFallbackToNextSourceAfterError("slow", startupTimeout = true))
    }

    @Test
    fun fallbackOffInSettingsNeverFallsBack() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayFallbackOnFailure = false)

        assertFalse(runtime.tryFallbackToNextSourceAfterError("HTTP 404"))
    }

    @Test
    fun errorClassificationSeparatesDeadSourceFromDeviceCodec() {
        assertEquals(
            SourceFallbackErrorKind.DEAD_SOURCE,
            classifySourceFallbackError("HTTP 404 [ERROR_CODE_IO_BAD_HTTP_STATUS]", null),
        )
        assertEquals(
            SourceFallbackErrorKind.DEVICE_CODEC,
            classifySourceFallbackError("Decoder init failed [ERROR_CODE_DECODER_INIT_FAILED]", null),
        )
        assertEquals(
            SourceFallbackErrorKind.DEVICE_CODEC,
            classifySourceFallbackError(
                "Esta stream usa um formato que seu dispositivo pode não suportar. Tente outra fonte. []",
                null,
            ),
        )
    }

    @Test
    fun deadSourceCandidateKeepsTheAudioGroupOfTheFailedSource() {
        val failed = StreamItem(
            name = "Filme 720p Dublado",
            url = failedUrl,
            addonName = "Test",
            addonId = "test",
        )
        val subtitled = StreamItem(
            name = "Filme 1080p Legendado",
            url = "https://example.com/sub.mkv",
            addonName = "Test",
            addonId = "test",
        )
        val dubbed = StreamItem(
            name = "Filme 480p Dublado",
            url = "https://example.com/dub.mkv",
            addonName = "Test",
            addonId = "test",
        )

        val next = nextDeadSourceFallbackCandidate(
            streams = listOf(subtitled, dubbed),
            triedKeys = emptySet(),
            failedUrls = setOf(failedUrl),
            failedAddonId = "test",
            failedInfoHash = null,
            failedStream = failed,
            runtimeSeconds = 120 * 60,
            debridEnabled = false,
        )

        assertEquals(dubbed, next)
    }

    @Test
    fun deadSourceCandidateSkipsTriedAndUnsupportedProtocol() {
        val tried = candidates[0]
        val acestream = StreamItem(
            name = "Ace 1080p",
            url = "acestream://0123456789abcdef0123456789abcdef01234567",
            addonName = "Test",
            addonId = "test",
        )

        val next = nextDeadSourceFallbackCandidate(
            streams = listOf(tried, acestream, candidates[1]),
            triedKeys = setOfNotNull(tried.playerSourceIdentityKey()),
            failedUrls = setOf(failedUrl),
            failedAddonId = "test",
            failedInfoHash = null,
            failedStream = null,
            runtimeSeconds = 120 * 60,
            debridEnabled = false,
        )

        assertEquals(candidates[1], next)
    }

    @Test
    fun theNextEpisodeAutoPlayPickedStartsTheFallbackOver() {
        val runtime = runtime()
        runtime.sourceFallbackAttempts = 2
        runtime.sourceFallbackTriedKeys += "earlier episode"
        val nextUrl = "https://example.com/next-episode.mkv"
        runtime.activeSourceUrl = nextUrl

        runtime.restartSourceFallback(nextUrl, PlayerSourceFallbackTried(keys = setOf("tried while resolving"), attempts = 1))

        assertEquals(nextUrl, runtime.autoSelectedSourceUrl)
        assertEquals(1, runtime.sourceFallbackAttempts)
        assertEquals(setOf("tried while resolving"), runtime.sourceFallbackTriedKeys)
    }

    @Test
    fun anEpisodeTheUserPickedRestartsTheFallbackSession() {
        val runtime = runtime()
        val pickedUrl = "https://example.com/picked-episode.mkv"
        runtime.activeSourceUrl = pickedUrl
        runtime.sourceFallbackAttempts = 2

        runtime.restartSourceFallback(pickedUrl, autoSelection = null)

        assertNull(runtime.autoSelectedSourceUrl)
        assertEquals(0, runtime.sourceFallbackAttempts)
        // Erro duro e relogio de abertura trocam tambem no episodio escolhido.
        assertTrue(runtime.tryFallbackToNextSourceAfterError("slow", startupTimeout = true))
    }

    private fun settings() = PlayerSettingsUiState(
        streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        streamAutoPlayFallbackOnFailure = true,
        autoSwitchPlaybackEngineOnError = false,
        streamReuseLastLinkEnabled = false,
    )

    private fun nextSourceFallbackCandidate(
        streams: List<StreamItem>,
        settings: PlayerSettingsUiState,
        triedKeys: Set<String>,
        failedInfoHash: String? = null,
    ) = nextSourceFallbackCandidate(
        streams = streams,
        settings = settings,
        triedKeys = triedKeys,
        failedAddonId = "test",
        failedInfoHash = failedInfoHash,
        installedAddonNames = setOf("Test"),
        debridEnabled = false,
        activeResolverProviderId = null,
    )

    private fun runtime(autoSelected: Boolean = true, initialPositionMs: Long = 0L) = PlayerScreenRuntime(
        PlayerScreenArgs(
            profileId = 1,
            title = "Movie",
            sourceUrl = failedUrl,
            sourceAudioUrl = null,
            sourceHeaders = emptyMap(),
            sourceResponseHeaders = emptyMap(),
            streamType = null,
            providerName = "Test",
            streamTitle = "Failed",
            streamSubtitle = null,
            initialBingeGroup = null,
            pauseDescription = null,
            onBack = {},
            onOpenInExternalPlayer = null,
            onOpenExternalUrl = null,
            modifier = Modifier,
            logo = null,
            poster = null,
            background = null,
            seasonNumber = null,
            episodeNumber = null,
            episodeTitle = null,
            episodeThumbnail = null,
            contentType = "movie",
            videoId = "tt2026",
            parentMetaId = "tt2026",
            parentMetaType = "movie",
            providerAddonId = "test",
            torrentInfoHash = null,
            torrentFileIdx = null,
            torrentFilename = null,
            torrentTrackers = emptyList(),
            initialPositionMs = initialPositionMs,
            initialProgressFraction = null,
            stream = StreamItem(name = "Failed", url = failedUrl, addonName = "Test", addonId = "test"),
            sourceAutoSelected = autoSelected,
        ),
    ).apply {
        scope = this@PlayerSourceFallbackTest.scope
        playerSettingsUiState = settings()
        sourceStreamsState = StreamsUiState(
            groups = listOf(AddonStreamGroup(addonName = "Test", addonId = "test", streams = candidates)),
        )
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef01234567"
    }
}
