package com.nuvio.app.features.player

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.nuvio.app.core.logging.InAppLogger
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * AirPlay video ("Play to" an Apple TV or AirPlay TV).
 *
 * Discovery is Bonjour/mDNS (`_airplay._tcp`, video feature bit only, so
 * speakers and HomePods stay out). Playback hands the TV the stream link and
 * the TV fetches it itself, exactly like Cast and DLNA: nothing goes through
 * the phone or a proxy, so a source that needs a request header cannot play
 * there either and is blocked up front by [playerCastBlockReason]. Apple TVs
 * only accept paired senders, so the first connection shows a 4-digit code
 * on the TV (HomeKit pair-setup); the long-term keys stay in private
 * preferences and every later session pair-verifies. A TV set to let
 * everyone AirPlay pairs transiently and asks for no code.
 *
 * Only MP4/HLS links play: the TV opens the link itself and cannot open MKV.
 * Adapted from the AirPlay support in MKCinema by Dee Lavish
 * (https://github.com/itbelikethatbruh/MKCinema), GPL-3.0, rewritten in
 * Kotlin for this player in December 2026. See NOTICE.md.
 */

/** An AirPlay receiver found on the local network. Host/IP never reach the log. */
internal data class PlayerAirPlayDevice(
    val id: String,
    val name: String,
    val model: String?,
    val host: InetAddress,
    val port: Int,
    val features: String?,
    val flags: String?,
)

internal enum class PlayerAirPlayState {
    CONNECTING,
    PIN,
    PLAYING,
    PAUSED,
    ENDED,
    FAILED,
}

internal data class PlayerAirPlayStatus(
    val state: PlayerAirPlayState,
    val positionMs: Long,
    val durationMs: Long,
    val pinAgain: Boolean = false,
)

/**
 * Whether the Apple TV can open this link itself: MP4-family files and HLS
 * only. The declared stream type / mime wins over the file extension, so an
 * HLS playlist behind a bare path still counts and an MKV behind an .mp4
 * looking path does not slip through on extension alone when the type is
 * known.
 */
internal fun airPlayFormatSupported(url: String, streamType: String?, mimeType: String?): Boolean {
    val type = (streamType ?: "").lowercase(Locale.US)
    val mime = (mimeType ?: "").lowercase(Locale.US)
    if (type.contains("hls") || mime.contains("mpegurl")) return true
    if (type.contains("dash") || mime.contains("dash+xml")) return false
    if (mime == "video/mp4" || mime == "video/quicktime" || mime == "video/x-m4v") return true
    if (mime.isNotBlank() && mime.startsWith("video/")) return false
    val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
    return path.endsWith(".mp4") || path.endsWith(".m4v") ||
        path.endsWith(".mov") || path.endsWith(".m3u8")
}

/** Speakers, receivers and HomePods advertise AirPlay without video. */
internal fun airPlayShowsVideo(features: String?): Boolean =
    features != null && (
        AirPlayProtocol.feature(features, AirPlayProtocol.F_VIDEO) ||
            AirPlayProtocol.feature(features, 4) ||
            AirPlayProtocol.feature(features, 7)
        )

// ---------------------------------------------------------------- discovery

/**
 * Bonjour discovery for `_airplay._tcp`. Resolve runs one service at a time
 * (older Android resolves fail when queued in parallel). Callbacks arrive on
 * binder threads; [onFound] must hop to the main thread itself. Discovery
 * stops itself after [durationMs] or when [stop] is called.
 */
internal class PlayerAirPlayDiscovery(
    context: Context,
    private val onFound: (PlayerAirPlayDevice) -> Unit,
) {
    private val appContext: Context = context.applicationContext
    private val nsd: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    @Volatile private var stopped = false

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            InAppLogger.warn("Player/AirPlay", "discovery start failed error=$errorCode")
        }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            synchronized(this@PlayerAirPlayDiscovery) { toResolve.addLast(serviceInfo) }
            resolveNext()
        }
    }

    fun start(durationMs: Long, onDone: () -> Unit) {
        val manager = nsd
        if (manager == null) {
            onDone()
            return
        }
        stopped = false
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            InAppLogger.warn("Player/AirPlay", "discovery failed: ${it.javaClass.simpleName}")
            onDone()
            return
        }
        Thread({
            try {
                Thread.sleep(durationMs)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            stop()
            onDone()
        }, "nuvio-airplay-discovery").apply { isDaemon = true; start() }
    }

    fun stop() {
        stopped = true
        runCatching { nsd?.stopServiceDiscovery(listener) }
    }

    private fun resolveNext() {
        val manager = nsd ?: return
        val next: NsdServiceInfo
        synchronized(this) {
            if (resolving || stopped) return
            next = toResolve.removeFirstOrNull() ?: return
            resolving = true
        }
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = done()
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                runCatching { describe(serviceInfo) }
                    .onFailure {
                        InAppLogger.warn(
                            "Player/AirPlay",
                            "resolve describe failed: ${it.javaClass.simpleName}",
                        )
                    }
                done()
            }
            private fun done() {
                synchronized(this@PlayerAirPlayDiscovery) { resolving = false }
                resolveNext()
            }
        }
        runCatching { manager.resolveService(next, resolveListener) }
            .onFailure {
                synchronized(this) { resolving = false }
                resolveNext()
            }
    }

    private fun describe(info: NsdServiceInfo) {
        val host = resolvedHost(info) ?: return
        val attributes = info.attributes
        fun txt(key: String): String? =
            attributes[key]?.let { String(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() }
        var features = txt("features")
        var flags = txt("flags")
        var model = txt("model")
        var id = txt("deviceid")
        if (features == null) {
            // Some receivers keep the TXT record sparse; /info says the rest.
            val remote = AirPlayProtocol.info(host, info.port) ?: return
            features = remote["features"]
            flags = flags ?: remote["flags"]
            model = model ?: remote["model"]
            id = id ?: remote["deviceID"]
        }
        if (!airPlayShowsVideo(features)) return
        onFound(
            PlayerAirPlayDevice(
                id = id ?: info.serviceName,
                name = info.serviceName,
                model = model,
                host = host,
                port = info.port,
                features = features,
                flags = flags,
            ),
        )
    }

    private fun resolvedHost(info: NsdServiceInfo): InetAddress? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            info.host
        }

    private companion object {
        const val SERVICE_TYPE = "_airplay._tcp"
    }
}

// ---------------------------------------------------------------- session

/**
 * One film on one Apple TV. Runs the protocol session on its own thread;
 * status arrives through [onStatus] (any thread). Pairing keys live in
 * private preferences keyed by the TV id and never reach the log.
 */
internal class PlayerAirPlaySession(
    context: Context,
    private val device: PlayerAirPlayDevice,
    url: String,
    startPositionMs: Long,
    private val onStatus: (PlayerAirPlayStatus) -> Unit,
) {
    private val appContext: Context = context.applicationContext
    private val pins = LinkedBlockingQueue<String>()
    @Volatile private var stopped = false
    @Volatile var lastStatus: PlayerAirPlayStatus =
        PlayerAirPlayStatus(PlayerAirPlayState.CONNECTING, startPositionMs, 0L)
        private set
    @Volatile var volumeFraction: Float? = null
        private set

    private val events = object : AirPlayEvents {
        override fun askPin(again: Boolean): String? {
            emit(
                PlayerAirPlayStatus(
                    PlayerAirPlayState.PIN,
                    lastStatus.positionMs,
                    lastStatus.durationMs,
                    pinAgain = again,
                ),
            )
            val pin = try {
                pins.poll(3, TimeUnit.MINUTES)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
            return pin?.takeIf { it.isNotBlank() }
        }

        override fun paired(creds: AirPlayCreds) {
            prefs().edit().putString(credsKey(), creds.toString()).apply()
            InAppLogger.info("Player/AirPlay", "paired with TV; keys kept on device")
        }

        override fun forget() {
            prefs().edit().remove(credsKey()).apply()
        }

        override fun state(state: String, posSec: Double, durSec: Double, msg: String?) {
            val mapped = when (state) {
                "connecting" -> PlayerAirPlayState.CONNECTING
                "pin" -> PlayerAirPlayState.PIN
                "playing" -> PlayerAirPlayState.PLAYING
                "paused" -> PlayerAirPlayState.PAUSED
                "ended" -> PlayerAirPlayState.ENDED
                else -> PlayerAirPlayState.FAILED
            }
            if (mapped == PlayerAirPlayState.FAILED) {
                // The protocol message can carry the TV's refusal code; the
                // URL and the TV address stay out of the log.
                InAppLogger.warn("Player/AirPlay", "session failed: ${msg ?: "unknown"}")
            }
            emit(
                PlayerAirPlayStatus(
                    state = mapped,
                    positionMs = (posSec * 1_000).toLong().coerceAtLeast(0L),
                    durationMs = (durSec * 1_000).toLong().coerceAtLeast(0L),
                    pinAgain = lastStatus.pinAgain && mapped == PlayerAirPlayState.PIN,
                ),
            )
        }
    }

    private val session = AirPlaySession(
        host = device.host,
        port = device.port,
        features = device.features,
        flags = device.flags,
        creds = AirPlayCreds.parse(prefs().getString(credsKey(), null)),
        url = url,
        startSec = startPositionMs.coerceAtLeast(0L) / 1_000.0,
        events = events,
    )

    fun start() {
        Thread(session, "nuvio-airplay-session").apply { isDaemon = true; start() }
    }

    /** The code typed for the TV, or null when pairing was cancelled. */
    fun submitPin(pin: String?) {
        pins.offer(pin?.filter { it.isDigit() } ?: "")
    }

    fun play() = session.command("play", null)

    fun pause() = session.command("pause", null)

    fun seekTo(positionMs: Long) =
        session.command("seek", (positionMs.coerceAtLeast(0L) / 1_000.0).toString())

    fun setSpeed(speed: Float) = session.command("rate", speed.toString())

    fun setVolume(fraction: Float) {
        val target = fraction.coerceIn(0f, 1f)
        volumeFraction = target
        session.command("volume", target.toString())
    }

    fun stop() {
        if (stopped) return
        stopped = true
        pins.offer("")
        session.stop()
    }

    private fun emit(status: PlayerAirPlayStatus) {
        lastStatus = status
        if (!stopped || status.state == PlayerAirPlayState.ENDED) onStatus(status)
    }

    private fun prefs() =
        appContext.getSharedPreferences("airplay", Context.MODE_PRIVATE)

    private fun credsKey(): String = "c:${device.id}"
}
