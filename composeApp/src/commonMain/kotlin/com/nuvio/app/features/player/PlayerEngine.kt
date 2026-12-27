package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

interface PlayerEngineController {
    val playbackEngine: AndroidPlaybackEngine? get() = null
    val supportsNightMode: Boolean get() = true
    /** Whether [setVideoColor] changes the video; the panel says so when it does not. */
    val supportsVideoColor: Boolean get() = false
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun seekBy(offsetMs: Long)
    fun retry()
    fun isPictureInPictureSupported(): Boolean = false
    fun startPictureInPicture() {}
    fun setVideoZoom(scale: Float) {}
    fun releaseForExit() {}
    fun showCastDialog() {}
    fun setPlaybackSpeed(speed: Float)
    fun networkSpeedBytesPerSecond(): Long? = null
    fun currentPlayerVolume(): PlayerAudioLevel = PlayerAudioLevel(
        fraction = 1f,
        isMuted = false,
    )
    fun setPlayerVolume(level: Float): PlayerAudioLevel = PlayerAudioLevel(
        fraction = 1f,
        isMuted = false,
    )
    fun setMuted(muted: Boolean) {}
    fun getAudioTracks(): List<AudioTrack>
    fun getSubtitleTracks(): List<SubtitleTrack>
    fun applyAudioLanguagePreferences(languages: List<String>)
    fun selectAudioTrack(index: Int)
    fun selectSubtitleTrack(index: Int)
    /**
     * Segunda legenda simultânea. Motores sem suporte ficam nos defaults:
     * nada é selecionado e o painel avisa em vez de fingir que ligou.
     */
    val supportsSecondarySubtitle: Boolean get() = false
    /**
     * True quando a segunda embutida só entra se a principal for externa
     * (ExoPlayer: um renderer de texto só p/ faixas do arquivo). O painel
     * desabilita as opções embutidas nesse caso; addon continua valendo.
     */
    val secondaryEmbeddedNeedsExternalPrimary: Boolean get() = false
    /** Faixa embutida como segunda legenda; -1 limpa. Nunca mexe na principal. */
    fun selectSecondarySubtitleTrack(index: Int) {}
    /** Legenda externa (addon) como segunda; nunca mexe na principal/TTS/autosync. */
    fun setSecondarySubtitleUri(url: String, title: String?, language: String?) {}
    fun clearSecondarySubtitle() {}
    fun setSubtitleUri(url: String)
    fun clearExternalSubtitle()
    fun clearExternalSubtitleAndSelect(trackIndex: Int)
    fun applySubtitleStyle(style: SubtitleStyleState) {}
    fun applySubtitlePreferences(
        preferredLanguage: String,
        secondaryPreferredLanguage: String? = null,
        useForcedSubtitles: Boolean,
        autoSelectionApplied: Boolean,
        hasActiveSubtitle: Boolean,
        useCustomSubtitles: Boolean = false,
    ) {}
    /**
     * Enables or disables hardware-keyboard shortcuts that a platform handles outside Compose
     * (currently only iOS/mpv). Disabled while an overlay owns the keyboard or the controls
     * are locked.
     */
    fun setKeyboardShortcutsEnabled(enabled: Boolean) {}

    /**
     * Routes a shortcut the platform recognised back into the player runtime, so a key press
     * takes exactly the same path as the equivalent tap or gesture.
     */
    fun setKeyboardShortcutHandler(handler: ((PlayerKeyboardShortcut) -> Unit)?) {}
    fun setSubtitleDelayMs(delayMs: Int) {}
    val supportsAssStyleCustomization: Boolean get() = false
    val rendersAssNatively: Boolean get() = false
    /** Whether [setAudioDelayMs] has an effect; the player hides the audio delay control otherwise. */
    val supportsAudioDelay: Boolean get() = false
    /** Plays the audio [delayMs] later than the video; negative values play it earlier. */
    fun setAudioDelayMs(delayMs: Int) {}
    /** Whether [setAudioAmplificationDb] has an effect; the player hides the amplification control otherwise. */
    val supportsAudioAmplification: Boolean get() = false
    /** Boosts the audio by [db] decibels, from 0 (off) to [AUDIO_AMPLIFICATION_MAX_DB]. */
    fun setAudioAmplificationDb(db: Int) {}
    /** Whether the audio playing now goes through a downmix whose center level [setCenterMixLevelDb] changes. */
    fun isCenterMixActive(): Boolean = false
    /** Center channel level in the downmix, from [CENTER_MIX_LEVEL_MIN_DB] to [CENTER_MIX_LEVEL_MAX_DB]. */
    fun setCenterMixLevelDb(db: Int) {}
    /** Lifts dialogue and quiet sounds by the [mode]'s level; [NightMode.OFF] leaves the audio as mixed. */
    fun setNightMode(mode: NightMode) {}
    /** Presence EQ for speech intelligibility; [ClearDialogueMode.OFF] leaves the audio as mixed. */
    fun setClearDialogueMode(mode: ClearDialogueMode) {}
    /** Applies the video-only color adjustment; the interface never changes. */
    fun setVideoColor(settings: VideoColorSettings) {}
    fun configureIosVideoOutput(settings: PlayerSettingsUiState) {}
    fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {}
    fun clearNowPlayingInfo() {}
    suspend fun getMediaInfo(): PlayerMediaInfo = PlayerMediaInfo()
    /** The loaded file's chapters, unsorted; empty when the engine cannot read them. */
    suspend fun getChapters(): List<PlayerChapter> = emptyList()
    fun selectDiscTitle(index: Int) {}
    fun loadDiscTitleDetails() {}
}

internal fun sanitizePlaybackHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        if (key.equals("Range", ignoreCase = true)) return@forEach
        sanitized[key] = value
    }
    return sanitized
}

internal fun sanitizePlaybackResponseHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        sanitized[key] = value
    }
    return sanitized
}

@Composable
expect fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String? = null,
    sourceHeaders: Map<String, String> = emptyMap(),
    sourceResponseHeaders: Map<String, String> = emptyMap(),
    // ClearKey DRM pairs (`kid:key,kid:key`, hex) of the stream, or null.
    clearKeys: String? = null,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle> = emptyList(),
    streamType: String? = null,
    useYoutubeChunkedPlayback: Boolean = false,
    modifier: Modifier = Modifier,
    playWhenReady: Boolean = true,
    initialPositionMs: Long? = null,
    initialProgressFraction: Float? = null,
    initialPositionRequestKey: String? = null,
    resizeMode: PlayerResizeMode = PlayerResizeMode.Fit,
    playbackEngine: AndroidPlaybackEngine? = null,
    animeContent: Boolean = false,
    useNativeController: Boolean = false,
    discPlaybackEnabled: Boolean = false,
    /** A Live TV channel: an endless stream that gets live-specific buffering and recovery. */
    liveStream: Boolean = false,
    controlsVisible: Boolean = false,
    /** Multiview secondary window: cap video height so a small tile never pulls 4K. */
    maxVideoHeightPx: Int? = null,
    /** Start silent (multiview tile); audio follows the tapped window. */
    startMuted: Boolean = false,
    /**
     * Multiview secondary window: no Cast, no audio-focus request (it would
     * pause the main window), no Now Playing, hardware-decoder engine.
     */
    secondaryWindow: Boolean = false,
    /**
     * Duration of a local trecho/gravacao file whose container declares
     * none; lets the engine build a seekable timeline for it.
     */
    knownDurationMs: Long? = null,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit = { _, _ -> },
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
)
