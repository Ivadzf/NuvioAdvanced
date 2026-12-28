package com.nuvio.app.features.player

import com.nuvio.app.features.autosync.AutoSyncPlayerController
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.CastStateListener
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage
import com.nuvio.app.core.logging.InAppLogger
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private const val CAST_PROGRESS_INTERVAL_MS = 500L
private const val CAST_METADATA_GRACE_MS = 1_500L
private const val CAST_STOP_DELAY_MS = 1_200L

internal data class PlayerCastSubtitle(
    val url: String,
    val language: String,
    val name: String?,
    val hasHeaders: Boolean,
)

internal data class PlayerCastSource(
    val url: String,
    val audioUrl: String?,
    /** Request headers the source declares it needs (Referer/User-Agent/Cookie/...). */
    val requestHeaders: Map<String, String> = emptyMap(),
    val responseHeaders: Map<String, String>,
    val streamType: String?,
    val initialPositionMs: Long?,
    val liveStream: Boolean = false,
    /** ClearKey pairs exist for this stream (the values never reach the bridge). */
    val clearKeysPresent: Boolean = false,
    val externalSubtitles: List<PlayerCastSubtitle> = emptyList(),
)

/**
 * Why a source cannot go to the receiver. The receiver fetches the media
 * directly from the source — never through the phone or a server proxy — so
 * anything that only works with the phone in the middle stays on the phone,
 * with a clear message instead of a silent failure on the TV.
 */
internal enum class PlayerCastBlockReason {
    /** Source needs a request header (Referer/User-Agent/Cookie/...); the receiver cannot send it. */
    HEADER_REQUIRED,

    /** Audio comes from a second stream (audio from another source); one URL only reaches the TV. */
    SEPARATE_AUDIO,

    /** ClearKey-encrypted stream; the default receiver has no license for it. */
    DRM,

    /** Not a plain http(s) URL the receiver can fetch (file, localhost, torrent/P2P, ...). */
    UNSUPPORTED_URL,
}

internal fun playerCastBlockReason(source: PlayerCastSource): PlayerCastBlockReason? {
    if (source.requestHeaders.values.any { it.isNotBlank() }) {
        return PlayerCastBlockReason.HEADER_REQUIRED
    }
    if (!source.audioUrl.isNullOrBlank()) return PlayerCastBlockReason.SEPARATE_AUDIO
    if (source.clearKeysPresent) return PlayerCastBlockReason.DRM
    val scheme = source.url.substringBefore("://", missingDelimiterValue = "").lowercase()
    if (scheme != "http" && scheme != "https") return PlayerCastBlockReason.UNSUPPORTED_URL
    val authority = source.url.substringAfter("://")
        .substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfterLast('@')
    val host = if (authority.startsWith("[")) {
        authority.substringBefore(']').removePrefix("[")
    } else {
        authority.substringBefore(':')
    }.lowercase()
    return when (host) {
        "", "localhost", "127.0.0.1", "0.0.0.0", "::1" -> PlayerCastBlockReason.UNSUPPORTED_URL
        else -> null
    }
}

/**
 * Subtitle format the default Cast receiver accepts as a text track, or null.
 * SRT/ASS have no clean path without converting/serving from the phone, so
 * they are left behind and the limit is shown on screen instead.
 */
internal fun playerCastSubtitleContentType(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".vtt") -> "text/vtt"
        path.endsWith(".ttml") || path.endsWith(".dfxp") -> "application/ttml+xml"
        else -> null
    }
}

internal class PlayerCastBridge(private val hostContext: Context) {

    private val appContext: Context = hostContext.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val castContext: CastContext? = runCatching {
        val availability = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        if (availability == ConnectionResult.SUCCESS) CastContext.getSharedInstance(appContext) else null
    }.getOrNull()

    private val mediaRouter: MediaRouter? = runCatching { MediaRouter.getInstance(appContext) }.getOrNull()
    private val routeListener = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = onRoutesChanged()
    }

    var isCasting by mutableStateOf(false)
        private set

    var deviceName by mutableStateOf<String?>(null)
        private set

    /** External subtitles exist but none can go to the TV; the overlay says so. */
    var externalSubtitleDropped by mutableStateOf(false)
        private set

    private var castState: Int = castContext?.castState ?: CastState.NO_DEVICES_AVAILABLE
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var delegate: PlayerEngineController? = null
    private var source: PlayerCastSource? = null
    private var nowPlaying: PlayerNowPlayingInfo? = null
    private var snapshotSink: (PlayerPlaybackSnapshot) -> Unit = {}
    private var controllerSink: (PlayerEngineController) -> Unit = {}
    private var latestLocal = PlayerPlaybackSnapshot()
    private var loadedUrl: String? = null
    private var pendingStartMs: Long = 0L
    private var metadataGraceOver = false
    private var metadataGraceScheduled = false
    private var warnedUrl: String? = null
    private var lastRemotePositionMs: Long = 0L
    private var lastRemotePlaying: Boolean = false
    private var lastRemoteEnded: Boolean = false
    private var started = false

    // DLNA (UPnP Play to) shares this bridge: same button, overlay, snapshot
    // and controller routing as Cast, so the player UI needs no second path.
    var dlnaDevices by mutableStateOf<List<PlayerDlnaDevice>>(emptyList())
        private set
    var pickerVisible by mutableStateOf(false)
        private set
    var dlnaDiscovering by mutableStateOf(false)
        private set
    private var dlnaSession: PlayerDlnaSession? = null
    private var dlnaDevice: PlayerDlnaDevice? = null
    private var dlnaLoadedUrl: String? = null
    private var dlnaDiscoveryRunning = false
    val isDlnaActive: Boolean get() = dlnaSession != null

    // AirPlay shares the same bridge for the same reason as DLNA.
    var airPlayDevices by mutableStateOf<List<PlayerAirPlayDevice>>(emptyList())
        private set
    var airPlayDiscovering by mutableStateOf(false)
        private set
    var airPlayPinVisible by mutableStateOf(false)
        private set
    var airPlayPinAgain by mutableStateOf(false)
        private set
    private var airPlaySession: PlayerAirPlaySession? = null
    private var airPlayDevice: PlayerAirPlayDevice? = null
    private var airPlayLoadedUrl: String? = null
    private var airPlayDiscovery: PlayerAirPlayDiscovery? = null
    val isAirPlayActive: Boolean get() = airPlaySession != null

    private val castStateListener = CastStateListener { state ->
        castState = state
        if (!isCasting) emitLocal()
    }

    private fun onRoutesChanged() {
        if (started && !isCasting) emitLocal()
    }

    private fun hasCastRoutes(): Boolean = runCatching {
        val selector = castContext?.mergedSelector ?: return@runCatching false
        mediaRouter?.routes?.any { it.isEnabled && it.matchesSelector(selector) } == true
    }.getOrDefault(false)

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStarted(session: CastSession, sessionId: String) = onSessionAvailable(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            InAppLogger.warn("Player/Cast", "session start failed error=$error")
            showMessage(Res.string.player_cast_connect_failed)
        }
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionEnded(session: CastSession, error: Int) = onSessionGone(session)
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = onSessionAvailable(session)
        override fun onSessionResumeFailed(session: CastSession, error: Int) = onSessionGone(session)
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    private val remoteCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = onRemoteStatus()
        override fun onMetadataUpdated() = onRemoteStatus()
    }

    private val progressListener = RemoteMediaClient.ProgressListener { _, _ ->
        if (isCasting) emitRemote()
    }

    fun start() {
        if (started) return
        val cast = castContext
        if (cast == null) {
            // No Google Play services: Chromecast is out, DLNA still works.
            started = true
            emitLocal()
            discoverDlna()
            discoverAirPlay()
            return
        }
        started = true
        pendingStop?.let { stopHandler.removeCallbacks(it) }
        pendingStop = null
        castState = cast.castState
        cast.mergedSelector?.let { selector ->
            runCatching {
                mediaRouter?.addCallback(selector, routeCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
                mediaRouter?.addCallback(selector, routeListener, 0)
            }
        }
        cast.addCastStateListener(castStateListener)
        cast.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
        cast.sessionManager.currentCastSession
            ?.takeIf { it.isConnected }
            ?.let(::onSessionAvailable)
        emitLocal()
        discoverDlna()
        discoverAirPlay()
    }

    /** Bonjour discovery for AirPlay receivers, multicast lock held while it runs. */
    fun discoverAirPlay() {
        if (airPlayDiscovery != null) return
        airPlayDiscovering = true
        val wifi = runCatching {
            appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()
        val lock = runCatching {
            wifi?.createMulticastLock("nuvio-airplay-discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        val discovery = PlayerAirPlayDiscovery(appContext) { device ->
            mainHandler.post {
                if (airPlayDevices.none { it.id == device.id }) {
                    airPlayDevices = airPlayDevices + device
                    InAppLogger.info("Player/AirPlay", "receiver found count=${airPlayDevices.size}")
                    if (!isCasting) emitLocal()
                }
            }
        }
        airPlayDiscovery = discovery
        discovery.start(durationMs = 8_000L) {
            runCatching { if (lock?.isHeld == true) lock.release() }
            mainHandler.post {
                if (airPlayDiscovery === discovery) {
                    airPlayDiscovery = null
                    airPlayDiscovering = false
                }
            }
        }
    }

    /** SSDP discovery on a background thread, multicast lock held while it runs. */
    fun discoverDlna() {
        if (dlnaDiscoveryRunning) return
        dlnaDiscoveryRunning = true
        dlnaDiscovering = true
        Thread({
            val wifi = runCatching {
                appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            }.getOrNull()
            val lock = runCatching {
                wifi?.createMulticastLock("nuvio-dlna-discovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
            try {
                discoverDlnaDevices(durationMs = 6_000L) { device ->
                    mainHandler.post {
                        if (dlnaDevices.none { it.udn == device.udn }) {
                            dlnaDevices = dlnaDevices + device
                            InAppLogger.info("Player/DLNA", "renderer found count=${dlnaDevices.size}")
                            if (!isCasting) emitLocal()
                        }
                    }
                }
            } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
                mainHandler.post {
                    dlnaDiscoveryRunning = false
                    dlnaDiscovering = false
                }
            }
        }, "nuvio-dlna-discovery").apply { isDaemon = true; start() }
    }

    fun release() {
        val cast = castContext
        if (cast != null && started) {
            cast.removeCastStateListener(castStateListener)
            runCatching { mediaRouter?.removeCallback(routeListener) }
            cast.sessionManager.removeSessionManagerListener(sessionListener, CastSession::class.java)
        }
        started = false
        pickerVisible = false
        airPlayPinVisible = false
        airPlayDiscovery?.stop()
        airPlayDiscovery = null
        airPlaySession?.stop()
        airPlaySession = null
        airPlayDevice = null
        airPlayLoadedUrl = null
        dlnaSession?.stop()
        dlnaSession = null
        dlnaDevice = null
        dlnaLoadedUrl = null
        val hadMedia = isCasting && loadedUrl != null
        detachClient()
        mainHandler.removeCallbacksAndMessages(null)
        if (hadMedia) scheduleRemoteStop(appContext)
    }

    fun bind(
        source: PlayerCastSource,
        snapshotSink: (PlayerPlaybackSnapshot) -> Unit,
        controllerSink: (PlayerEngineController) -> Unit,
    ) {
        val changed = this.source != source
        this.source = source
        this.snapshotSink = snapshotSink
        this.controllerSink = controllerSink
        if (changed && started) refreshMode()
    }

    fun onLocalControllerReady(controller: PlayerEngineController) {
        delegate = controller
        controllerSink(
            if (controller is AutoSyncPlayerController) {
                AutoSyncCastAwareController(controller, this, controller)
            } else {
                PlayerCastAwareController(controller, this)
            },
        )
        if (isCasting) controller.pause()
    }

    fun onLocalSnapshot(snapshot: PlayerPlaybackSnapshot) {
        latestLocal = snapshot
        if (isCasting) {
            if (snapshot.isPlaying) delegate?.pause()
        } else {
            emitLocal()
        }
    }

    fun onNowPlaying(info: PlayerNowPlayingInfo) {
        nowPlaying = info
        if (isCasting) ensureLoaded()
    }

    fun showDialog() {
        discoverDlna()
        discoverAirPlay()
        // With a DLNA/AirPlay TV around (or already playing on one) the
        // picker lists every kind of receiver; pure Chromecast keeps the
        // system dialog.
        if (dlnaDevices.isNotEmpty() || dlnaSession != null ||
            airPlayDevices.isNotEmpty() || airPlaySession != null
        ) {
            pickerVisible = true
            return
        }
        showCastDialog()
    }

    fun showCastDialog() {
        pickerVisible = false
        val cast = castContext ?: return
        val activity = hostContext.findHostActivity() ?: return
        if (activity.isFinishing) return
        runCatching {
            if (cast.castState == CastState.CONNECTED || cast.castState == CastState.CONNECTING) {
                MediaRouteControllerDialog(activity).show()
            } else {
                val selector = cast.mergedSelector ?: return
                MediaRouteChooserDialog(activity).also { it.routeSelector = selector }.show()
            }
        }
    }

    fun dismissPicker() {
        pickerVisible = false
    }

    fun chooseDlna(device: PlayerDlnaDevice) {
        pickerVisible = false
        val src = source ?: return
        val blockReason = playerCastBlockReason(src)
        if (blockReason != null) {
            // Same limit as Cast: the TV fetches the link itself and cannot
            // send the header this source needs. Say so, keep playing here.
            InAppLogger.warn(
                "Player/DLNA",
                "source not playable on TV reason=$blockReason live=${src.liveStream} " +
                    "requestHeaders=${InAppLogger.headerKeys(src.requestHeaders)} " +
                    "url=${InAppLogger.redactUrl(src.url)}",
            )
            showMessage(
                when (blockReason) {
                    PlayerCastBlockReason.HEADER_REQUIRED -> Res.string.player_cast_header_required
                    PlayerCastBlockReason.SEPARATE_AUDIO -> Res.string.player_cast_separate_audio
                    PlayerCastBlockReason.DRM,
                    PlayerCastBlockReason.UNSUPPORTED_URL -> Res.string.player_cast_stream_unsupported
                },
            )
            return
        }
        startDlnaSession(device, src)
    }

    /** Stop playing on the DLNA TV and come back to the phone where it was. */
    fun disconnectDlna() {
        pickerVisible = false
        val session = dlnaSession ?: return
        val resumeAt = lastRemotePositionMs
        val resumePlaying = lastRemotePlaying
        val ended = lastRemoteEnded
        session.stop()
        dlnaSession = null
        dlnaDevice = null
        dlnaLoadedUrl = null
        isCasting = false
        deviceName = null
        externalSubtitleDropped = false
        if (!ended) {
            if (source?.liveStream == true) {
                delegate?.play()
            } else {
                delegate?.seekTo(resumeAt)
                if (resumePlaying) delegate?.play()
            }
        }
        emitLocal()
    }

    fun chooseAirPlay(device: PlayerAirPlayDevice) {
        pickerVisible = false
        val src = source ?: return
        val blockReason = playerCastBlockReason(src)
        if (blockReason != null) {
            // Same limit as Cast/DLNA: the Apple TV fetches the link itself
            // and cannot send the header this source needs.
            InAppLogger.warn(
                "Player/AirPlay",
                "source not playable on TV reason=$blockReason live=${src.liveStream} " +
                    "requestHeaders=${InAppLogger.headerKeys(src.requestHeaders)} " +
                    "url=${InAppLogger.redactUrl(src.url)}",
            )
            showMessage(
                when (blockReason) {
                    PlayerCastBlockReason.HEADER_REQUIRED -> Res.string.player_cast_header_required
                    PlayerCastBlockReason.SEPARATE_AUDIO -> Res.string.player_cast_separate_audio
                    PlayerCastBlockReason.DRM,
                    PlayerCastBlockReason.UNSUPPORTED_URL -> Res.string.player_cast_stream_unsupported
                },
            )
            return
        }
        val mimeType = playbackMediaItemFromUrl(
            url = src.url,
            responseHeaders = src.responseHeaders,
            streamType = src.streamType,
        ).localConfiguration?.mimeType
        if (!airPlayFormatSupported(src.url, src.streamType, mimeType)) {
            // The Apple TV opens the link itself and cannot open MKV/DASH.
            InAppLogger.warn(
                "Player/AirPlay",
                "format not playable on Apple TV streamType=${src.streamType ?: "unknown"} " +
                    "mime=${mimeType ?: "unknown"} url=${InAppLogger.redactUrl(src.url)}",
            )
            showMessage(Res.string.player_airplay_format_unsupported)
            return
        }
        startAirPlaySession(device, src)
    }

    /** The 4-digit code typed for the TV, or null when pairing was cancelled. */
    fun submitAirPlayPin(pin: String?) {
        airPlayPinVisible = false
        airPlaySession?.submitPin(pin)
    }

    /** Stop playing on the Apple TV and come back to the phone where it was. */
    fun disconnectAirPlay() {
        pickerVisible = false
        airPlayPinVisible = false
        val session = airPlaySession ?: return
        val resumeAt = lastRemotePositionMs
        val resumePlaying = lastRemotePlaying
        val ended = lastRemoteEnded
        session.stop()
        airPlaySession = null
        airPlayDevice = null
        airPlayLoadedUrl = null
        isCasting = false
        deviceName = null
        externalSubtitleDropped = false
        if (!ended) {
            if (source?.liveStream == true) {
                delegate?.play()
            } else {
                delegate?.seekTo(resumeAt)
                if (resumePlaying) delegate?.play()
            }
        }
        emitLocal()
    }

    private fun startAirPlaySession(device: PlayerAirPlayDevice, src: PlayerCastSource) {
        airPlaySession?.stop()
        dlnaSession?.stop()
        dlnaSession = null
        dlnaDevice = null
        dlnaLoadedUrl = null
        // A Cast session and an AirPlay session never play at the same time.
        if (session != null) runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        val startMs = if (src.liveStream) {
            0L
        } else {
            latestLocal.positionMs.takeIf { it > 0L } ?: src.initialPositionMs ?: 0L
        }
        pendingStartMs = startMs
        lastRemotePositionMs = startMs
        lastRemotePlaying = false
        lastRemoteEnded = false
        airPlayDevice = device
        airPlayLoadedUrl = src.url
        deviceName = device.name
        isCasting = true
        externalSubtitleDropped = src.externalSubtitles.isNotEmpty()
        delegate?.pause()
        InAppLogger.info(
            "Player/AirPlay",
            "loading on Apple TV live=${src.liveStream} startMs=$startMs " +
                "streamType=${src.streamType ?: "unknown"} url=${InAppLogger.redactUrl(src.url)}",
        )
        val newSession = PlayerAirPlaySession(
            context = appContext,
            device = device,
            url = src.url,
            startPositionMs = startMs,
            onStatus = { status -> mainHandler.post { onAirPlayStatus(status) } },
        )
        airPlaySession = newSession
        newSession.start()
        emitAirPlayRemote()
    }

    private fun onAirPlayStatus(status: PlayerAirPlayStatus) {
        if (airPlaySession == null) return
        when (status.state) {
            PlayerAirPlayState.PIN -> {
                airPlayPinAgain = status.pinAgain
                airPlayPinVisible = true
                emitAirPlayRemote(status)
            }
            PlayerAirPlayState.FAILED -> {
                airPlayPinVisible = false
                InAppLogger.warn("Player/AirPlay", "Apple TV playback failed; back on phone")
                showMessage(Res.string.player_airplay_playback_failed)
                disconnectAirPlayAfterFailure(status)
            }
            PlayerAirPlayState.ENDED -> {
                airPlayPinVisible = false
                lastRemotePositionMs = status.positionMs
                lastRemotePlaying = false
                lastRemoteEnded = true
                emitAirPlayRemote(status)
            }
            else -> {
                airPlayPinVisible = false
                lastRemotePositionMs = status.positionMs
                lastRemotePlaying = status.state == PlayerAirPlayState.PLAYING
                lastRemoteEnded = false
                emitAirPlayRemote(status)
            }
        }
    }

    private fun disconnectAirPlayAfterFailure(status: PlayerAirPlayStatus) {
        val resumeAt = status.positionMs.takeIf { it > 0L } ?: lastRemotePositionMs
        airPlaySession = null
        airPlayDevice = null
        airPlayLoadedUrl = null
        isCasting = false
        deviceName = null
        externalSubtitleDropped = false
        if (source?.liveStream == true) {
            delegate?.play()
        } else {
            delegate?.seekTo(resumeAt)
            delegate?.play()
        }
        emitLocal()
    }

    private fun emitAirPlayRemote(status: PlayerAirPlayStatus? = airPlaySession?.lastStatus) {
        val current = status ?: return
        val durationMs = current.durationMs.takeIf { it > 0L } ?: latestLocal.durationMs
        snapshotSink(
            latestLocal.copy(
                isLoading = current.state == PlayerAirPlayState.CONNECTING ||
                    current.state == PlayerAirPlayState.PIN,
                isPlaying = current.state == PlayerAirPlayState.PLAYING,
                isEnded = current.state == PlayerAirPlayState.ENDED,
                durationMs = durationMs,
                positionMs = current.positionMs,
                bufferedPositionMs = current.positionMs,
                castAvailable = true,
                castDeviceName = deviceName,
            ),
        )
    }

    private fun chooseDlnaWarningOnly(src: PlayerCastSource) {
        val blockReason = playerCastBlockReason(src) ?: return
        if (warnedUrl == src.url) return
        warnedUrl = src.url
        showMessage(
            when (blockReason) {
                PlayerCastBlockReason.HEADER_REQUIRED -> Res.string.player_cast_header_required
                PlayerCastBlockReason.SEPARATE_AUDIO -> Res.string.player_cast_separate_audio
                PlayerCastBlockReason.DRM,
                PlayerCastBlockReason.UNSUPPORTED_URL -> Res.string.player_cast_stream_unsupported
            },
        )
    }

    private fun startDlnaSession(device: PlayerDlnaDevice, src: PlayerCastSource) {
        dlnaSession?.stop()
        airPlaySession?.stop()
        airPlaySession = null
        airPlayDevice = null
        airPlayLoadedUrl = null
        airPlayPinVisible = false
        // A Cast session and a DLNA session never play at the same time.
        if (session != null) runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        val startMs = if (src.liveStream) {
            0L
        } else {
            latestLocal.positionMs.takeIf { it > 0L } ?: src.initialPositionMs ?: 0L
        }
        pendingStartMs = startMs
        lastRemotePositionMs = startMs
        lastRemotePlaying = false
        lastRemoteEnded = false
        dlnaDevice = device
        dlnaLoadedUrl = src.url
        deviceName = device.name
        isCasting = true
        externalSubtitleDropped = src.externalSubtitles.isNotEmpty()
        delegate?.pause()
        InAppLogger.info(
            "Player/DLNA",
            "loading on TV live=${src.liveStream} startMs=$startMs " +
                "streamType=${src.streamType ?: "unknown"} url=${InAppLogger.redactUrl(src.url)}",
        )
        val mimeType = dlnaMimeType(
            url = src.url,
            declaredMimeType = playbackMediaItemFromUrl(
                url = src.url,
                responseHeaders = src.responseHeaders,
                streamType = src.streamType,
            ).localConfiguration?.mimeType,
        )
        val newSession = PlayerDlnaSession(
            device = device,
            url = src.url,
            title = nowPlaying?.title,
            mimeType = mimeType,
            startPositionMs = startMs,
            liveStream = src.liveStream,
            onStatus = { status -> mainHandler.post { onDlnaStatus(status) } },
        )
        dlnaSession = newSession
        newSession.start()
        emitDlnaRemote()
    }

    private fun onDlnaStatus(status: PlayerDlnaStatus) {
        if (dlnaSession == null) return
        when (status.state) {
            PlayerDlnaState.FAILED -> {
                InAppLogger.warn("Player/DLNA", "TV playback failed; back on phone")
                showMessage(Res.string.player_dlna_playback_failed)
                disconnectDlnaAfterFailure(status)
            }
            PlayerDlnaState.STOPPED -> Unit // disconnectDlna already handled the return
            else -> {
                lastRemotePositionMs = status.positionMs
                lastRemotePlaying = status.state == PlayerDlnaState.PLAYING ||
                    status.state == PlayerDlnaState.BUFFERING
                lastRemoteEnded = status.state == PlayerDlnaState.ENDED
                emitDlnaRemote(status)
            }
        }
    }

    private fun disconnectDlnaAfterFailure(status: PlayerDlnaStatus) {
        val resumeAt = status.positionMs.takeIf { it > 0L } ?: lastRemotePositionMs
        dlnaSession = null
        dlnaDevice = null
        dlnaLoadedUrl = null
        isCasting = false
        deviceName = null
        externalSubtitleDropped = false
        if (source?.liveStream == true) {
            delegate?.play()
        } else {
            delegate?.seekTo(resumeAt)
            delegate?.play()
        }
        emitLocal()
    }

    private fun emitDlnaRemote(status: PlayerDlnaStatus? = dlnaSession?.lastStatus) {
        val current = status ?: return
        val durationMs = current.durationMs.takeIf { it > 0L } ?: latestLocal.durationMs
        snapshotSink(
            latestLocal.copy(
                isLoading = current.state == PlayerDlnaState.CONNECTING ||
                    current.state == PlayerDlnaState.BUFFERING,
                isPlaying = current.state == PlayerDlnaState.PLAYING ||
                    current.state == PlayerDlnaState.BUFFERING,
                isEnded = current.state == PlayerDlnaState.ENDED,
                durationMs = durationMs,
                positionMs = current.positionMs,
                bufferedPositionMs = current.positionMs,
                castAvailable = true,
                castDeviceName = deviceName,
            ),
        )
    }

    fun play(): Boolean {
        if (!isCasting) return false
        airPlaySession?.let { it.play(); return true }
        dlnaSession?.let { it.play(); return true }
        client?.takeIf { loadedUrl != null }?.play()
        return true
    }

    fun pause(): Boolean {
        if (!isCasting) return false
        airPlaySession?.let { it.pause(); return true }
        dlnaSession?.let { it.pause(); return true }
        client?.takeIf { loadedUrl != null }?.pause()
        return true
    }

    fun seekTo(positionMs: Long): Boolean {
        if (!isCasting) return false
        // Live TV has no position to seek to on the receiver; swallow the
        // seek instead of moving the paused local player behind the cast.
        if (source?.liveStream == true) return true
        airPlaySession?.let { it.seekTo(positionMs.coerceAtLeast(0L)); return true }
        dlnaSession?.let { it.seekTo(positionMs.coerceAtLeast(0L)); return true }
        val target = positionMs.coerceAtLeast(0L)
        client?.takeIf { loadedUrl != null }?.seek(
            MediaSeekOptions.Builder().setPosition(target).build(),
        )
        return true
    }

    fun seekBy(offsetMs: Long): Boolean {
        if (!isCasting) return false
        val current = airPlaySession?.lastStatus?.positionMs
            ?: dlnaSession?.lastStatus?.positionMs
            ?: client?.approximateStreamPosition
            ?: lastRemotePositionMs
        val duration = airPlaySession?.lastStatus?.durationMs?.takeIf { it > 0L }
            ?: dlnaSession?.lastStatus?.durationMs?.takeIf { it > 0L }
            ?: client?.streamDuration?.takeIf { it > 0L }
            ?: Long.MAX_VALUE
        return seekTo((current + offsetMs).coerceIn(0L, duration))
    }

    fun setSpeed(speed: Float): Boolean {
        if (!isCasting) return false
        if (source?.liveStream == true) return true
        airPlaySession?.let { it.setSpeed(speed.coerceIn(0.5f, 2f)); return true }
        dlnaSession?.let { it.setSpeed(speed.coerceIn(0.5f, 2f)); return true }
        client?.takeIf { loadedUrl != null }?.setPlaybackRate(speed.toDouble().coerceIn(0.5, 2.0))
        return true
    }

    fun retry(): Boolean {
        if (!isCasting) return false
        val src = source
        val airPlay = airPlayDevice
        if (airPlay != null && src != null) {
            startAirPlaySession(airPlay, src)
            return true
        }
        val device = dlnaDevice
        if (device != null && src != null) {
            startDlnaSession(device, src)
            return true
        }
        loadedUrl = null
        ensureLoaded()
        return true
    }

    fun remoteVolume(): PlayerAudioLevel? {
        if (!isCasting) return null
        airPlaySession?.volumeFraction?.let { fraction ->
            return PlayerAudioLevel(fraction = fraction, isMuted = fraction <= 0.001f)
        }
        dlnaSession?.volumeFraction?.let { fraction ->
            return PlayerAudioLevel(fraction = fraction, isMuted = fraction <= 0.001f)
        }
        val current = session ?: return null
        return runCatching {
            PlayerAudioLevel(
                fraction = current.volume.toFloat().coerceIn(0f, 1f),
                isMuted = current.isMute,
            )
        }.getOrNull()
    }

    fun setRemoteVolume(level: Float): PlayerAudioLevel? {
        if (!isCasting) return null
        airPlaySession?.let { airPlay ->
            val target = level.coerceIn(0f, 1f)
            airPlay.setVolume(target)
            return PlayerAudioLevel(fraction = target, isMuted = target <= 0.001f)
        }
        dlnaSession?.let { dlna ->
            val target = level.coerceIn(0f, 1f)
            dlna.setVolume(target)
            return PlayerAudioLevel(fraction = target, isMuted = target <= 0.001f)
        }
        val current = session ?: return null
        val target = level.coerceIn(0f, 1f)
        return runCatching {
            current.volume = target.toDouble()
            PlayerAudioLevel(fraction = target, isMuted = target <= 0.001f)
        }.getOrNull()
    }

    private fun onSessionAvailable(newSession: CastSession) {
        // DLNA is playing: a Cast session appearing must not steal the
        // overlay/snapshot from the TV that is actually playing.
        if (dlnaSession != null || airPlaySession != null) return
        detachClient()
        session = newSession
        deviceName = newSession.castDevice?.friendlyName
        // Receiver name/IP stay off the log; the overlay shows the name on screen only.
        InAppLogger.info("Player/Cast", "receiver connected live=${source?.liveStream == true}")
        val remote = newSession.remoteMediaClient
        client = remote
        remote?.registerCallback(remoteCallback)
        remote?.addProgressListener(progressListener, CAST_PROGRESS_INTERVAL_MS)
        loadedUrl = null
        refreshMode()
        if (!isCasting) emitLocal()
    }

    private fun onSessionGone(endedSession: CastSession) {
        if (dlnaSession != null || airPlaySession != null) return
        if (session != null && session !== endedSession) return
        val wasCasting = isCasting
        val resumeAt = lastRemotePositionMs
        val resumePlaying = lastRemotePlaying
        val ended = lastRemoteEnded
        val hadMedia = loadedUrl != null
        detachClient()
        session = null
        loadedUrl = null
        isCasting = false
        deviceName = null
        if (wasCasting && hadMedia && !ended) {
            if (source?.liveStream == true) {
                // Back to the phone at the live edge, not at the receiver's clock.
                InAppLogger.info("Player/Cast", "cast stopped; live playback back on phone")
                delegate?.play()
            } else {
                InAppLogger.info(
                    "Player/Cast",
                    "cast stopped; back on phone at positionMs=$resumeAt playing=$resumePlaying",
                )
                delegate?.seekTo(resumeAt)
                if (resumePlaying) delegate?.play()
            }
        }
        externalSubtitleDropped = false
        emitLocal()
    }

    private fun detachClient() {
        client?.unregisterCallback(remoteCallback)
        client?.removeProgressListener(progressListener)
        client = null
    }

    private fun refreshMode() {
        val src = source
        val activeAirPlayDevice = airPlayDevice
        if (activeAirPlayDevice != null && airPlaySession != null) {
            val mimeType = src?.let {
                playbackMediaItemFromUrl(
                    url = it.url,
                    responseHeaders = it.responseHeaders,
                    streamType = it.streamType,
                ).localConfiguration?.mimeType
            }
            val playable = src != null && playerCastBlockReason(src) == null &&
                airPlayFormatSupported(src.url, src.streamType, mimeType)
            if (!playable) {
                if (src != null && playerCastBlockReason(src) != null) {
                    chooseDlnaWarningOnly(src)
                } else if (src != null && warnedUrl != src.url) {
                    warnedUrl = src.url
                    showMessage(Res.string.player_airplay_format_unsupported)
                }
                disconnectAirPlay()
            } else if (src != null && airPlayLoadedUrl != src.url) {
                startAirPlaySession(activeAirPlayDevice, src)
            }
            return
        }
        val activeDlnaDevice = dlnaDevice
        if (activeDlnaDevice != null && dlnaSession != null) {
            if (src == null || playerCastBlockReason(src) != null) {
                // New source cannot play on the TV (header/DRM/...): stop
                // there and keep playing on the phone, with the same warning.
                if (src != null) chooseDlnaWarningOnly(src)
                disconnectDlna()
            } else if (dlnaLoadedUrl != src.url) {
                startDlnaSession(activeDlnaDevice, src)
            }
            return
        }
        val connected = session?.isConnected == true && client != null
        val blockReason = src?.let(::playerCastBlockReason)
        val castable = src != null && blockReason == null
        val shouldCast = connected && castable
        if (connected && src != null && blockReason != null && warnedUrl != src.url) {
            warnedUrl = src.url
            InAppLogger.warn(
                "Player/Cast",
                "source not castable reason=$blockReason live=${src.liveStream} " +
                    "requestHeaders=${InAppLogger.headerKeys(src.requestHeaders)} " +
                    "url=${InAppLogger.redactUrl(src.url)}",
            )
            showMessage(
                when (blockReason) {
                    PlayerCastBlockReason.HEADER_REQUIRED -> Res.string.player_cast_header_required
                    PlayerCastBlockReason.SEPARATE_AUDIO -> Res.string.player_cast_separate_audio
                    PlayerCastBlockReason.DRM,
                    PlayerCastBlockReason.UNSUPPORTED_URL -> Res.string.player_cast_stream_unsupported
                },
            )
        }
        if (shouldCast && !isCasting) {
            isCasting = true
            delegate?.pause()
        } else if (!shouldCast && isCasting) {
            // Source changed to one the receiver cannot play: stop the old
            // media on the TV instead of leaving it playing behind the phone.
            if (loadedUrl != null) runCatching { client?.stop() }
            isCasting = false
            loadedUrl = null
            externalSubtitleDropped = false
            emitLocal()
            return
        }
        if (isCasting) {
            ensureLoaded()
            emitRemote()
        }
    }

    private fun ensureLoaded() {
        val remote = client ?: return
        val src = source ?: return
        if (loadedUrl == src.url) return
        if (nowPlaying == null && !metadataGraceOver) {
            if (!metadataGraceScheduled) {
                metadataGraceScheduled = true
                mainHandler.postDelayed(
                    {
                        metadataGraceOver = true
                        if (isCasting) ensureLoaded()
                    },
                    CAST_METADATA_GRACE_MS,
                )
            }
            return
        }
        // Live starts at the live edge; VOD resumes where the phone is.
        val startMs = if (src.liveStream) {
            0L
        } else {
            latestLocal.positionMs.takeIf { it > 0L }
                ?: src.initialPositionMs
                ?: 0L
        }
        pendingStartMs = startMs
        loadedUrl = src.url
        lastRemoteEnded = false
        val subtitleTracks = castableSubtitleTracks(src)
        externalSubtitleDropped =
            src.externalSubtitles.isNotEmpty() && subtitleTracks.isEmpty()
        InAppLogger.info(
            "Player/Cast",
            "loading on receiver live=${src.liveStream} startMs=$startMs " +
                "streamType=${src.streamType ?: "unknown"} " +
                "subtitleTracks=${subtitleTracks.size}/${src.externalSubtitles.size} " +
                "url=${InAppLogger.redactUrl(src.url)}",
        )
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(buildMediaInfo(src, subtitleTracks))
            .setAutoplay(true)
            .setCurrentTime(startMs)
            .apply {
                // Portuguese first, like the rest of the player; the receiver
                // has no track picker of its own in the default UI.
                val activeTrack = subtitleTracks.firstOrNull {
                    it.language?.lowercase()?.startsWith("pt") == true
                } ?: subtitleTracks.firstOrNull()
                if (activeTrack != null) setActiveTrackIds(longArrayOf(activeTrack.id))
            }
            .build()
        remote.load(request).setResultCallback { result ->
            if (loadedUrl != src.url) return@setResultCallback
            if (!result.status.isSuccess) {
                InAppLogger.warn(
                    "Player/Cast",
                    "receiver load failed status=${result.status.statusCode} live=${src.liveStream}",
                )
                onRemoteFailure()
            }
        }
        emitRemote()
    }

    /** External subtitles the receiver can fetch itself: WebVTT/TTML, http(s), no headers. */
    private fun castableSubtitleTracks(src: PlayerCastSource): List<MediaTrack> =
        src.externalSubtitles.mapNotNull { subtitle ->
            val contentType = playerCastSubtitleContentType(subtitle.url) ?: return@mapNotNull null
            if (subtitle.hasHeaders) return@mapNotNull null
            val scheme = subtitle.url.substringBefore("://", missingDelimiterValue = "").lowercase()
            if (scheme != "http" && scheme != "https") return@mapNotNull null
            subtitle to contentType
        }.mapIndexed { index, (subtitle, contentType) ->
            MediaTrack.Builder(index + 1L, MediaTrack.TYPE_TEXT)
                .setName(subtitle.name?.takeIf { it.isNotBlank() } ?: subtitle.language)
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .setContentId(subtitle.url)
                .setContentType(contentType)
                .setLanguage(subtitle.language)
                .build()
        }

    private fun buildMediaInfo(src: PlayerCastSource, subtitleTracks: List<MediaTrack>): MediaInfo {
        val metadata = MediaMetadata(
            if (src.liveStream) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE,
        )
        nowPlaying?.let { info ->
            metadata.putString(MediaMetadata.KEY_TITLE, info.title)
            info.subtitle?.takeIf { it.isNotBlank() }
                ?.let { metadata.putString(MediaMetadata.KEY_SUBTITLE, it) }
            info.artworkUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?.let { metadata.addImage(WebImage(Uri.parse(it))) }
        }
        val mimeType = playbackMediaItemFromUrl(
            url = src.url,
            responseHeaders = src.responseHeaders,
            streamType = src.streamType,
        ).localConfiguration?.mimeType ?: "video/mp4"
        return MediaInfo.Builder(src.url)
            .setContentUrl(src.url)
            .setStreamType(
                if (src.liveStream) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED,
            )
            .setContentType(mimeType)
            .setMetadata(metadata)
            .apply { if (subtitleTracks.isNotEmpty()) setMediaTracks(subtitleTracks) }
            .build()
    }

    private fun onRemoteStatus() {
        val remote = client ?: return
        val status = remote.mediaStatus
        val matches = loadedUrl != null && status?.mediaInfo?.contentId == loadedUrl
        if (matches && status != null &&
            status.playerState == MediaStatus.PLAYER_STATE_IDLE &&
            status.idleReason == MediaStatus.IDLE_REASON_ERROR
        ) {
            onRemoteFailure()
            return
        }
        if (isCasting) emitRemote()
    }

    private fun onRemoteFailure() {
        InAppLogger.warn(
            "Player/Cast",
            "receiver playback failed live=${source?.liveStream == true}; back on phone",
        )
        showMessage(Res.string.player_cast_playback_failed)
        runCatching { castContext?.sessionManager?.endCurrentSession(true) }
    }

    private fun emitLocal() {
        snapshotSink(
            latestLocal.copy(
                castAvailable = dlnaDevices.isNotEmpty() || dlnaSession != null ||
                    airPlayDevices.isNotEmpty() || airPlaySession != null ||
                    (castContext != null && (castState != CastState.NO_DEVICES_AVAILABLE || hasCastRoutes())),
                castDeviceName = deviceName,
            ),
        )
    }

    private fun emitRemote() {
        val remote = client
        val status = remote?.mediaStatus
        val matches = remote != null && loadedUrl != null && status?.mediaInfo?.contentId == loadedUrl
        val state = if (matches) status?.playerState else null
        val ended = matches && state == MediaStatus.PLAYER_STATE_IDLE &&
            status?.idleReason == MediaStatus.IDLE_REASON_FINISHED
        val positionMs = if (matches) {
            remote?.approximateStreamPosition?.coerceAtLeast(0L) ?: pendingStartMs
        } else {
            pendingStartMs
        }
        val durationMs = remote?.streamDuration?.takeIf { matches && it > 0L } ?: latestLocal.durationMs
        val playing = state == MediaStatus.PLAYER_STATE_PLAYING || state == MediaStatus.PLAYER_STATE_BUFFERING
        lastRemotePositionMs = if (ended && durationMs > 0L) durationMs else positionMs
        lastRemotePlaying = playing
        lastRemoteEnded = ended
        snapshotSink(
            latestLocal.copy(
                isLoading = !matches ||
                    state == MediaStatus.PLAYER_STATE_LOADING ||
                    state == MediaStatus.PLAYER_STATE_BUFFERING,
                isPlaying = playing,
                isEnded = ended,
                durationMs = durationMs,
                positionMs = lastRemotePositionMs,
                bufferedPositionMs = lastRemotePositionMs,
                playbackSpeed = status?.playbackRate?.toFloat() ?: 1f,
                castAvailable = true,
                castDeviceName = deviceName,
            ),
        )
    }

    private fun showMessage(resource: StringResource) {
        val text = runBlocking { getString(resource) }
        Toast.makeText(appContext, text, Toast.LENGTH_LONG).show()
    }

    private companion object {
        val stopHandler = Handler(Looper.getMainLooper())
        val routeCallback = object : MediaRouter.Callback() {}
        var pendingStop: Runnable? = null

        fun scheduleRemoteStop(context: Context) {
            pendingStop?.let { stopHandler.removeCallbacks(it) }
            val stop = Runnable {
                pendingStop = null
                runCatching {
                    CastContext.getSharedInstance(context)
                        .sessionManager
                        .currentCastSession
                        ?.remoteMediaClient
                        ?.stop()
                }
            }
            pendingStop = stop
            stopHandler.postDelayed(stop, CAST_STOP_DELAY_MS)
        }
    }
}

private open class PlayerCastAwareController(
    private val base: PlayerEngineController,
    private val bridge: PlayerCastBridge,
) : PlayerEngineController by base {

    override fun play() {
        if (!bridge.play()) base.play()
    }

    override fun pause() {
        if (!bridge.pause()) base.pause()
    }

    override fun seekTo(positionMs: Long) {
        if (!bridge.seekTo(positionMs)) base.seekTo(positionMs)
    }

    override fun seekBy(offsetMs: Long) {
        if (!bridge.seekBy(offsetMs)) base.seekBy(offsetMs)
    }

    override fun retry() {
        if (!bridge.retry()) base.retry()
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (!bridge.setSpeed(speed)) base.setPlaybackSpeed(speed)
    }

    override fun currentPlayerVolume(): PlayerAudioLevel =
        bridge.remoteVolume() ?: base.currentPlayerVolume()

    override fun setPlayerVolume(level: Float): PlayerAudioLevel =
        bridge.setRemoteVolume(level) ?: base.setPlayerVolume(level)

    override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {
        bridge.onNowPlaying(info)
        base.updateNowPlayingMetadata(info)
    }

    override fun showCastDialog() {
        bridge.showDialog()
    }
}

@Composable
internal fun rememberPlayerCastBridge(enabled: Boolean): PlayerCastBridge? {
    if (!enabled) return null
    val context = LocalContext.current
    val bridge = remember(context) { PlayerCastBridge(context) }
    DisposableEffect(bridge) {
        bridge.start()
        onDispose { bridge.release() }
    }
    return bridge
}

@Composable
internal fun PlayerCastOverlay(bridge: PlayerCastBridge, modifier: Modifier = Modifier) {
    if (bridge.pickerVisible) {
        AlertDialog(
            onDismissRequest = { bridge.dismissPicker() },
            title = { Text(text = stringResource(Res.string.player_cast)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (bridge.dlnaDevices.isEmpty() && bridge.airPlayDevices.isEmpty()) {
                        Text(
                            text = stringResource(
                                if (bridge.dlnaDiscovering || bridge.airPlayDiscovering) {
                                    Res.string.player_dlna_searching
                                } else {
                                    Res.string.player_dlna_none_found
                                },
                            ),
                        )
                    }
                    bridge.airPlayDevices.forEach { device ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { bridge.chooseAirPlay(device) }
                                .padding(vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tv,
                                contentDescription = null,
                            )
                            Column {
                                Text(text = device.name)
                                Text(
                                    text = stringResource(Res.string.player_airplay_tv),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    bridge.dlnaDevices.forEach { device ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { bridge.chooseDlna(device) }
                                .padding(vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tv,
                                contentDescription = null,
                            )
                            Column {
                                Text(text = device.name)
                                Text(
                                    text = stringResource(Res.string.player_dlna_tv),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { bridge.showCastDialog() }
                            .padding(vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = null,
                        )
                        Text(text = stringResource(Res.string.player_cast_chromecast))
                    }
                    if (bridge.isDlnaActive) {
                        TextButton(onClick = { bridge.disconnectDlna() }) {
                            Text(text = stringResource(Res.string.player_dlna_disconnect))
                        }
                    }
                    if (bridge.isAirPlayActive) {
                        TextButton(onClick = { bridge.disconnectAirPlay() }) {
                            Text(text = stringResource(Res.string.player_dlna_disconnect))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { bridge.dismissPicker() }) {
                    Text(text = stringResource(Res.string.player_dlna_close))
                }
            },
        )
    }
    if (bridge.airPlayPinVisible) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { bridge.submitAirPlayPin(null) },
            title = { Text(text = stringResource(Res.string.player_airplay_pin_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(
                            if (bridge.airPlayPinAgain) {
                                Res.string.player_airplay_pin_wrong
                            } else {
                                Res.string.player_airplay_pin_text
                            },
                            bridge.deviceName.orEmpty(),
                        ),
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { value ->
                            pin = value.filter { it.isDigit() }.take(4)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        label = { Text(text = stringResource(Res.string.player_airplay_pin_label)) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { bridge.submitAirPlayPin(pin) },
                    enabled = pin.length == 4,
                ) {
                    Text(text = stringResource(Res.string.player_airplay_pin_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { bridge.submitAirPlayPin(null) }) {
                    Text(text = stringResource(Res.string.player_airplay_pin_cancel))
                }
            },
        )
    }
    if (!bridge.isCasting) return
    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CastConnected,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(56.dp),
            )
            Text(
                text = stringResource(Res.string.player_cast_casting_to, bridge.deviceName.orEmpty()),
                color = Color.White,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
            )
            if (bridge.externalSubtitleDropped) {
                Text(
                    text = stringResource(Res.string.player_cast_subtitle_not_sent),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostActivity()
        else -> null
    }

private class AutoSyncCastAwareController(
    base: PlayerEngineController,
    bridge: PlayerCastBridge,
    autoSync: AutoSyncPlayerController,
) : PlayerCastAwareController(base, bridge), AutoSyncPlayerController by autoSync
