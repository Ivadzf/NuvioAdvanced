package com.nuvio.app.features.player

import com.nuvio.app.core.logging.InAppLogger
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * DLNA / UPnP "Play to" for smart TVs without Chromecast (Samsung, LG, Sony,
 * Philips, Hisense and others).
 *
 * Discovery is SSDP: a multicast M-SEARCH for AVTransport, then each TV's
 * description XML. Playback is plain SOAP over HTTP — SetAVTransportURI with
 * the stream link, Play, then GetTransportInfo / GetPositionInfo once a
 * second. The TV fetches the link itself, exactly like the Cast receiver:
 * nothing goes through the phone or a proxy, so a source that needs a
 * request header (Referer/User-Agent/Cookie) cannot play there either and
 * is blocked up front by [playerCastBlockReason].
 *
 * Adapted from the DLNA support in MKCinema by Dee Lavish
 * (https://github.com/itbelikethatbruh/MKCinema), GPL-3.0, rewritten in
 * Kotlin for this player in December 2026. See NOTICE.md.
 */

internal const val DLNA_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
internal const val DLNA_RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

/** A DLNA TV found on the local network. Control URLs never reach the log. */
internal data class PlayerDlnaDevice(
    val udn: String,
    val name: String,
    val model: String?,
    val avTransportControlUrl: String,
    val renderingControlUrl: String?,
)

internal enum class PlayerDlnaState {
    CONNECTING,
    PLAYING,
    PAUSED,
    BUFFERING,
    STOPPED,
    ENDED,
    FAILED,
}

internal data class PlayerDlnaStatus(
    val state: PlayerDlnaState,
    val positionMs: Long,
    val durationMs: Long,
)

// ---------------------------------------------------------------- discovery

/**
 * Sends M-SEARCH a few times and reports every renderer that answers within
 * [durationMs]. Blocks; run it on a background thread. The caller holds the
 * Wi-Fi multicast lock while this runs.
 */
internal fun discoverDlnaDevices(
    durationMs: Long,
    onFound: (PlayerDlnaDevice) -> Unit,
) {
    val seenLocations = HashSet<String>()
    var socket: DatagramSocket? = null
    try {
        socket = DatagramSocket()
        socket.soTimeout = 400
        val group = InetSocketAddress("239.255.255.250", 1900)
        val targets = listOf(
            DLNA_AV_TRANSPORT,
            "urn:schemas-upnp-org:device:MediaRenderer:1",
        )
        val endAt = System.currentTimeMillis() + durationMs
        var nextSendAt = 0L
        var sends = 0
        val buffer = ByteArray(4096)
        while (System.currentTimeMillis() < endAt) {
            if (sends < 3 && System.currentTimeMillis() >= nextSendAt) {
                for (target in targets) {
                    val query = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $target\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    runCatching { socket.send(DatagramPacket(query, query.size, group)) }
                }
                sends++
                nextSendAt = System.currentTimeMillis() + 1_500L
            }
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (timeout: SocketTimeoutException) {
                continue
            }
            val message = String(packet.data, 0, packet.length, Charsets.UTF_8)
            val location = dlnaHeader(message, "location") ?: continue
            if (!seenLocations.add(location)) continue
            runCatching { describeDlnaDevice(location) }
                .getOrNull()
                ?.let(onFound)
        }
    } catch (io: IOException) {
        // No Wi-Fi / multicast blocked: no DLNA devices, Cast still works.
        InAppLogger.warn("Player/DLNA", "discovery failed: ${io.javaClass.simpleName}")
    } finally {
        socket?.close()
    }
}

internal fun dlnaHeader(message: String, name: String): String? {
    for (line in message.split(Regex("\r?\n"))) {
        val colon = line.indexOf(':')
        if (colon > 0 && line.substring(0, colon).trim().equals(name, ignoreCase = true)) {
            return line.substring(colon + 1).trim()
        }
    }
    return null
}

/** Reads a device description and returns it if it has an AVTransport service. */
internal fun describeDlnaDevice(location: String): PlayerDlnaDevice? {
    val response = dlnaHttpSend("GET", location, soapAction = null, body = null, timeoutMs = 4_000)
    if (response.status != 200) return null
    return parseDlnaDescription(location, response.body)
}

internal fun parseDlnaDescription(location: String, xml: String): PlayerDlnaDevice? {
    var avTransportControl: String? = null
    var renderingControl: String? = null
    val servicePattern = Regex("<(?:\\w+:)?service>(.*?)</(?:\\w+:)?service>", RegexOption.DOT_MATCHES_ALL)
    for (match in servicePattern.findAll(xml)) {
        val service = match.groupValues[1]
        val controlUrl = dlnaTag(service, "controlURL")?.takeIf { it.isNotBlank() } ?: continue
        when {
            service.contains("urn:schemas-upnp-org:service:AVTransport:") ->
                avTransportControl = controlUrl
            service.contains("urn:schemas-upnp-org:service:RenderingControl:") ->
                renderingControl = controlUrl
        }
    }
    val control = avTransportControl ?: return null
    val urlBase = dlnaTag(xml, "URLBase")?.takeIf { it.isNotBlank() }
    val base = runCatching { URI(urlBase ?: location) }.getOrNull() ?: return null
    fun resolve(raw: String?): String? =
        raw?.let { runCatching { base.resolve(it.trim()).toString() }.getOrNull() }
    val name = dlnaUnxml(dlnaTag(xml, "friendlyName"))?.takeIf { it.isNotBlank() }
    val model = dlnaUnxml(dlnaTag(xml, "modelName"))?.takeIf { it.isNotBlank() }
    return PlayerDlnaDevice(
        udn = dlnaTag(xml, "UDN")?.takeIf { it.isNotBlank() } ?: location,
        name = name ?: model ?: "TV",
        model = model,
        avTransportControlUrl = resolve(control) ?: return null,
        renderingControlUrl = resolve(renderingControl),
    )
}

internal fun dlnaTag(xml: String, name: String): String? =
    Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL)
        .find(xml)?.groupValues?.get(1)?.trim()

internal fun dlnaXmlEscape(value: String?): String =
    value.orEmpty()
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

internal fun dlnaUnxml(value: String?): String? =
    value
        ?.replace("&lt;", "<")
        ?.replace("&gt;", ">")
        ?.replace("&quot;", "\"")
        ?.replace("&apos;", "'")
        ?.replace("&amp;", "&")

// ---------------------------------------------------------------- tiny HTTP

internal data class DlnaHttpResponse(val status: Int, val body: String)

/**
 * Minimal HTTP/1.1 client over a raw socket (Connection: close), so DLNA
 * control works without any cleartext-traffic setting: TVs speak plain
 * http on the LAN.
 */
internal fun dlnaHttpSend(
    method: String,
    url: String,
    soapAction: String?,
    body: String?,
    timeoutMs: Int,
): DlnaHttpResponse {
    val uri = URI(url)
    if (!"http".equals(uri.scheme, ignoreCase = true)) throw IOException("only http")
    val port = if (uri.port > 0) uri.port else 80
    var path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
    if (uri.rawQuery != null) path += "?" + uri.rawQuery
    val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
    val head = StringBuilder()
        .append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
        .append("Host: ").append(uri.host).append(':').append(port).append("\r\n")
        .append("Connection: close\r\n")
        .append("User-Agent: NuvioAdvanced/1.1 UPnP/1.0 DLNADOC/1.50\r\n")
    if (soapAction != null) {
        head.append("Content-Type: text/xml; charset=\"utf-8\"\r\n")
        head.append("SOAPACTION: \"").append(soapAction).append("\"\r\n")
    }
    if (body != null) head.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
    head.append("\r\n")
    Socket().use { socket ->
        socket.connect(InetSocketAddress(uri.host, port), timeoutMs)
        socket.soTimeout = timeoutMs
        val output: OutputStream = socket.getOutputStream()
        output.write(head.toString().toByteArray(Charsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
        val input: InputStream = socket.getInputStream()
        val all = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            all.write(buffer, 0, read)
            if (all.size() > 2 shl 20) break
        }
        return parseDlnaHttpResponse(all.toByteArray())
    }
}

internal fun parseDlnaHttpResponse(raw: ByteArray): DlnaHttpResponse {
    val all = String(raw, Charsets.ISO_8859_1)
    val split = all.indexOf("\r\n\r\n")
    if (split < 0) throw IOException("bad reply")
    val head = all.substring(0, split)
    val status = head.split("\r\n", limit = 2)[0].split(" ")
        .getOrNull(1)?.trim()?.toIntOrNull() ?: 0
    var rest = raw.copyOfRange(split + 4, raw.size)
    val transferEncoding = dlnaHeader(head, "transfer-encoding")
    if (transferEncoding?.lowercase(Locale.US)?.contains("chunked") == true) {
        rest = dlnaUnchunk(rest)
    }
    return DlnaHttpResponse(status = status, body = String(rest, Charsets.UTF_8))
}

internal fun dlnaUnchunk(bytes: ByteArray): ByteArray {
    val output = ByteArrayOutputStream()
    var index = 0
    while (index < bytes.size) {
        var lineEnd = index
        while (lineEnd + 1 < bytes.size && !(bytes[lineEnd] == '\r'.code.toByte() && bytes[lineEnd + 1] == '\n'.code.toByte())) {
            lineEnd++
        }
        val sizeText = String(bytes, index, lineEnd - index, Charsets.US_ASCII)
            .substringBefore(';').trim()
        val size = sizeText.toIntOrNull(16) ?: break
        if (size == 0) break
        index = lineEnd + 2
        val available = minOf(size, bytes.size - index)
        if (available <= 0) break
        output.write(bytes, index, available)
        index += size + 2
    }
    return output.toByteArray()
}

// ---------------------------------------------------------------- SOAP

internal fun dlnaSoap(controlUrl: String, serviceType: String, action: String, args: String): String {
    val envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
        "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
        "<u:$action xmlns:u=\"$serviceType\"><InstanceID>0</InstanceID>$args</u:$action>" +
        "</s:Body></s:Envelope>"
    val response = dlnaHttpSend("POST", controlUrl, "$serviceType#$action", envelope, timeoutMs = 8_000)
    if (response.status != 200) {
        val code = dlnaTag(response.body, "errorCode")
        throw IOException("$action refused" + if (code != null) " ($code)" else " (HTTP ${response.status})")
    }
    return response.body
}

internal fun dlnaMimeType(url: String, declaredMimeType: String?): String {
    if (!declaredMimeType.isNullOrBlank()) return declaredMimeType
    val lower = url.lowercase(Locale.US)
    return when {
        lower.contains(".m3u8") -> "application/vnd.apple.mpegurl"
        lower.contains(".mkv") -> "video/x-matroska"
        lower.contains(".webm") -> "video/webm"
        lower.contains(".ts") -> "video/mp2t"
        else -> "video/mp4"
    }
}

internal fun dlnaDidl(url: String, title: String?, mimeType: String): String =
    "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
        "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
        "<item id=\"1\" parentID=\"0\" restricted=\"1\">" +
        "<dc:title>${dlnaXmlEscape(title?.takeIf { it.isNotBlank() } ?: "Nuvio Advanced")}</dc:title>" +
        "<upnp:class>object.item.videoItem.movie</upnp:class>" +
        "<res protocolInfo=\"http-get:*:$mimeType:*\">${dlnaXmlEscape(url)}</res>" +
        "</item></DIDL-Lite>"

internal fun dlnaHms(positionMs: Long): String {
    val seconds = (positionMs / 1_000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
}

internal fun dlnaParseTimeMs(value: String?): Long {
    if (value == null || value.contains("NOT_IMPLEMENTED")) return 0L
    var totalSeconds = 0.0
    return try {
        for (part in value.trim().split(":")) {
            totalSeconds = totalSeconds * 60 + part.toDouble()
        }
        (totalSeconds * 1_000).toLong()
    } catch (bad: NumberFormatException) {
        0L
    }
}

// ---------------------------------------------------------------- session

/**
 * One stream on one DLNA TV. Runs its own thread: commands queue in, status
 * polls once a second, every state change goes to [onStatus] (called on the
 * session thread — the bridge posts to the main thread).
 */
internal class PlayerDlnaSession(
    private val device: PlayerDlnaDevice,
    private val url: String,
    private val title: String?,
    private val mimeType: String,
    private val startPositionMs: Long,
    private val liveStream: Boolean,
    private val onStatus: (PlayerDlnaStatus) -> Unit,
) {
    private sealed interface Command {
        data object Play : Command
        data object Pause : Command
        data object Stop : Command
        data class Seek(val positionMs: Long) : Command
        data class SetSpeed(val speed: Float) : Command
        data class SetVolume(val fraction: Float) : Command
    }

    private val commands = LinkedBlockingQueue<Command>()

    @Volatile
    private var stopped = false

    @Volatile
    var lastStatus: PlayerDlnaStatus = PlayerDlnaStatus(
        state = PlayerDlnaState.CONNECTING,
        positionMs = startPositionMs,
        durationMs = 0L,
    )
        private set

    @Volatile
    var volumeFraction: Float? = null
        private set

    private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        thread = Thread({ run() }, "nuvio-dlna-session").apply {
            isDaemon = true
            start()
        }
    }

    fun play() = commands.offer(Command.Play)
    fun pause() = commands.offer(Command.Pause)
    fun seekTo(positionMs: Long) = commands.offer(Command.Seek(positionMs))
    fun setSpeed(speed: Float) = commands.offer(Command.SetSpeed(speed))
    fun setVolume(fraction: Float) = commands.offer(Command.SetVolume(fraction))

    fun stop() {
        stopped = true
        commands.offer(Command.Stop)
    }

    private fun emit(state: PlayerDlnaState, positionMs: Long, durationMs: Long) {
        val status = PlayerDlnaStatus(state = state, positionMs = positionMs, durationMs = durationMs)
        lastStatus = status
        runCatching { onStatus(status) }
    }

    private fun run() {
        var positionMs = startPositionMs
        var durationMs = 0L
        try {
            emit(PlayerDlnaState.CONNECTING, positionMs, durationMs)
            runCatching { dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "Stop", "") }
            dlnaSoap(
                device.avTransportControlUrl,
                DLNA_AV_TRANSPORT,
                "SetAVTransportURI",
                "<CurrentURI>${dlnaXmlEscape(url)}</CurrentURI>" +
                    "<CurrentURIMetaData>${dlnaXmlEscape(dlnaDidl(url, title, mimeType))}</CurrentURIMetaData>",
            )
            dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "Play", "<Speed>1</Speed>")
            refreshVolume()
            val begunAt = System.currentTimeMillis()
            var started = false
            var seekedToStart = liveStream || startPositionMs < 5_000L
            var idlePolls = 0
            var failedPolls = 0
            while (!stopped) {
                val command = commands.poll(1_000L, TimeUnit.MILLISECONDS)
                if (command != null) {
                    // One refused command (some TVs error while buffering)
                    // keeps the session; the poll below notices a gone TV.
                    val stopNow = runCatching {
                        when (command) {
                            Command.Stop -> {
                                runCatching {
                                    dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "Stop", "")
                                }
                                true
                            }
                            Command.Play ->
                                dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "Play", "<Speed>1</Speed>")
                                    .let { false }
                            Command.Pause ->
                                dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "Pause", "")
                                    .let { false }
                            is Command.Seek -> {
                                positionMs = command.positionMs.coerceAtLeast(0L)
                                dlnaSoap(
                                    device.avTransportControlUrl,
                                    DLNA_AV_TRANSPORT,
                                    "Seek",
                                    "<Unit>REL_TIME</Unit><Target>${dlnaHms(positionMs)}</Target>",
                                )
                                false
                            }
                            is Command.SetSpeed -> {
                                // Many TVs only accept speed 1; a refusal is
                                // swallowed and playback continues at 1x.
                                runCatching {
                                    dlnaSoap(
                                        device.avTransportControlUrl,
                                        DLNA_AV_TRANSPORT,
                                        "Play",
                                        "<Speed>${command.speed}</Speed>",
                                    )
                                }
                                false
                            }
                            is Command.SetVolume -> {
                                applyVolume(command.fraction)
                                false
                            }
                        }
                    }.getOrDefault(false)
                    if (stopNow) {
                        emit(PlayerDlnaState.STOPPED, positionMs, durationMs)
                        return
                    }
                }
                val transportState: String?
                try {
                    transportState = dlnaTag(
                        dlnaSoap(device.avTransportControlUrl, DLNA_AV_TRANSPORT, "GetTransportInfo", ""),
                        "CurrentTransportState",
                    )
                    val positionInfo = dlnaSoap(
                        device.avTransportControlUrl,
                        DLNA_AV_TRANSPORT,
                        "GetPositionInfo",
                        "",
                    )
                    val reportedDuration = dlnaParseTimeMs(dlnaTag(positionInfo, "TrackDuration"))
                    val reportedPosition = dlnaParseTimeMs(dlnaTag(positionInfo, "RelTime"))
                    if (reportedDuration > 0L) durationMs = reportedDuration
                    if (reportedPosition > 0L) positionMs = reportedPosition
                    failedPolls = 0
                } catch (io: IOException) {
                    if (++failedPolls >= 5) throw io
                    continue
                }
                when (transportState) {
                    "PLAYING", "PAUSED_PLAYBACK", "TRANSITIONING" -> {
                        started = true
                        idlePolls = 0
                        if (!seekedToStart && transportState == "PLAYING") {
                            seekedToStart = true
                            runCatching {
                                dlnaSoap(
                                    device.avTransportControlUrl,
                                    DLNA_AV_TRANSPORT,
                                    "Seek",
                                    "<Unit>REL_TIME</Unit><Target>${dlnaHms(startPositionMs)}</Target>",
                                )
                                positionMs = startPositionMs
                            }
                        }
                        emit(
                            when (transportState) {
                                "PLAYING" -> PlayerDlnaState.PLAYING
                                "PAUSED_PLAYBACK" -> PlayerDlnaState.PAUSED
                                else -> PlayerDlnaState.BUFFERING
                            },
                            positionMs,
                            durationMs,
                        )
                    }
                    "STOPPED", "NO_MEDIA_PRESENT" -> {
                        if (started && ++idlePolls >= 2) {
                            emit(PlayerDlnaState.ENDED, positionMs, durationMs)
                            return
                        }
                    }
                    else -> Unit
                }
                if (!started && System.currentTimeMillis() - begunAt > 45_000L) {
                    throw IOException("the TV did not start the video")
                }
            }
            emit(PlayerDlnaState.STOPPED, positionMs, durationMs)
        } catch (failure: Exception) {
            InAppLogger.warn(
                "Player/DLNA",
                "session ended stopped=$stopped live=$liveStream error=${failure.javaClass.simpleName}",
            )
            emit(
                if (stopped) PlayerDlnaState.STOPPED else PlayerDlnaState.FAILED,
                positionMs,
                durationMs,
            )
        }
    }

    private fun refreshVolume() {
        val controlUrl = device.renderingControlUrl ?: return
        runCatching {
            val body = dlnaSoap(
                controlUrl,
                DLNA_RENDERING_CONTROL,
                "GetVolume",
                "<Channel>Master</Channel>",
            )
            dlnaTag(body, "CurrentVolume")?.toIntOrNull()?.let { volume ->
                volumeFraction = (volume / 100f).coerceIn(0f, 1f)
            }
        }
    }

    private fun applyVolume(fraction: Float) {
        val controlUrl = device.renderingControlUrl ?: return
        val target = fraction.coerceIn(0f, 1f)
        runCatching {
            dlnaSoap(
                controlUrl,
                DLNA_RENDERING_CONTROL,
                "SetVolume",
                "<Channel>Master</Channel><DesiredVolume>${(target * 100).toInt()}</DesiredVolume>",
            )
            volumeFraction = target
        }
    }
}
