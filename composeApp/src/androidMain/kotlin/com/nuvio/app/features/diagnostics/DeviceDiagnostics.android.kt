package com.nuvio.app.features.diagnostics

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.view.Display
import com.nuvio.app.features.streams.SmartStreamDeviceContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Leitura Android do diagnostico. Tudo via runCatching por bloco: um item
// que falha some da tela/relatorio em vez de derrubar a aba inteira.

internal actual fun readDeviceDiagnostics(): DeviceDiagnostics {
    val context = SmartStreamDeviceContext.context
    val display = context?.let {
        (it.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
    }
    val mode = display?.mode
    return DeviceDiagnostics(
        deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "Android" },
        osLabel = "Android ${Build.VERSION.RELEASE}",
        thermal = readThermal(context),
        ramAppMb = readAppRamMb(context),
        ramFreeMb = readMemoryInfo(context)?.availMem?.let { it / (1024L * 1024L) },
        ramTotalMb = readMemoryInfo(context)?.totalMem?.let { it / (1024L * 1024L) },
        storageAppMb = readAppStorageMb(context),
        storageCacheMb = readCacheStorageMb(context),
        storageFreeMb = readStorageStat(context)?.availableBytes?.let { it / (1024L * 1024L) },
        storageTotalMb = readStorageStat(context)?.totalBytes?.let { it / (1024L * 1024L) },
        networkKind = readNetworkKind(context),
        networkLinkMbps = readWifiLinkMbps(context),
        networkSignalDbm = readWifiSignalDbm(context),
        networkMetered = readNetworkMetered(context),
        screenWidthPx = mode?.physicalWidth,
        screenHeightPx = mode?.physicalHeight,
        refreshRatesHz = display?.supportedModes
            ?.map { it.refreshRate.roundToInt() }
            ?.filter { it > 0 }
            ?.distinct()
            ?.sorted()
            .orEmpty(),
        hdrFormats = readHdrFormats(display),
        videoCodecs = readVideoCodecSupport(),
        audioCodecs = readAudioCodecSupport(),
        audioPassthrough = readAudioPassthrough(context),
        audioOutputChannels = readAudioOutputChannels(context),
    )
}

private fun readThermal(context: Context?): ThermalState {
    if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return ThermalState.UNKNOWN
    }
    val status = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.currentThermalStatus
    }.getOrNull() ?: return ThermalState.UNKNOWN
    return when (status) {
        PowerManager.THERMAL_STATUS_NONE,
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.NORMAL
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.WARM
        else -> ThermalState.HOT
    }
}

private fun readMemoryInfo(context: Context?): ActivityManager.MemoryInfo? = runCatching {
    val manager = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        ?: return@runCatching null
    ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
}.getOrNull()

private fun readAppRamMb(context: Context?): Long? = runCatching {
    val manager = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        ?: return@runCatching null
    val info = manager.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()
        ?: return@runCatching null
    (info.totalPss / 1024L).takeIf { it > 0 }
}.getOrNull()

private fun readStorageStat(context: Context?): StatFs? = runCatching {
    context?.filesDir?.let { StatFs(it.path) }
}.getOrNull()

private fun readAppStorageMb(context: Context?): Long? {
    if (context == null) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val stats = runCatching {
            val manager = context.getSystemService(Context.STORAGE_STATS_SERVICE)
                as? StorageStatsManager ?: return@runCatching null
            manager.queryStatsForUid(StorageManager.UUID_DEFAULT, Process.myUid())
        }.getOrNull()
        if (stats != null) {
            return (stats.appBytes + stats.dataBytes) / (1024L * 1024L)
        }
    }
    return runCatching {
        (dirSizeBytes(context.filesDir) + dirSizeBytes(context.cacheDir)) / (1024L * 1024L)
    }.getOrNull()
}

private fun readCacheStorageMb(context: Context?): Long? {
    if (context == null) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val stats = runCatching {
            val manager = context.getSystemService(Context.STORAGE_STATS_SERVICE)
                as? StorageStatsManager ?: return@runCatching null
            manager.queryStatsForUid(StorageManager.UUID_DEFAULT, Process.myUid())
        }.getOrNull()
        if (stats != null) return stats.cacheBytes / (1024L * 1024L)
    }
    return runCatching { dirSizeBytes(context.cacheDir) / (1024L * 1024L) }.getOrNull()
}

private fun dirSizeBytes(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    var total = 0L
    var seen = 0
    dir.walkTopDown().forEach { file ->
        if (file.isFile) {
            total += file.length()
            seen += 1
            if (seen > 20_000) return total
        }
    }
    return total
}

private fun networkCapabilities(context: Context?): NetworkCapabilities? = runCatching {
    val manager = context?.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager ?: return@runCatching null
    manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }
}.getOrNull()

private fun readNetworkKind(context: Context?): NetworkKind {
    val capabilities = networkCapabilities(context) ?: return NetworkKind.OFFLINE
    return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkKind.VPN
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.ETHERNET
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.CELLULAR
        else -> NetworkKind.UNKNOWN
    }
}

private fun readNetworkMetered(context: Context?): Boolean? =
    networkCapabilities(context)?.let {
        !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

@Suppress("DEPRECATION")
private fun wifiInfo(context: Context?) = runCatching {
    val manager = context?.applicationContext
        ?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    manager?.connectionInfo
}.getOrNull()

private fun readWifiLinkMbps(context: Context?): Int? {
    if (readNetworkKind(context) != NetworkKind.WIFI) return null
    return wifiInfo(context)?.linkSpeed?.takeIf { it > 0 }
}

private fun readWifiSignalDbm(context: Context?): Int? {
    if (readNetworkKind(context) != NetworkKind.WIFI) return null
    return wifiInfo(context)?.rssi?.takeIf { it in -120..0 }
}

@Suppress("DEPRECATION")
private fun readHdrFormats(display: Display?): Set<DiagHdr> {
    val types = runCatching { display?.hdrCapabilities?.supportedHdrTypes }
        .getOrNull() ?: return emptySet()
    return buildSet {
        types.forEach { type ->
            when (type) {
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> add(DiagHdr.HDR10)
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> add(DiagHdr.HDR10_PLUS)
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> add(DiagHdr.DOLBY_VISION)
                Display.HdrCapabilities.HDR_TYPE_HLG -> add(DiagHdr.HLG)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Codecs de video: estado (hardware/software/nao suportado) + teto provado
// pelo decoder (maior tamanho que ele declara aceitar, com fps).
// ---------------------------------------------------------------------------

private data class CodecProbe(
    val mime: String,
    val profile: Int? = null,
)

private fun probeFor(codec: DiagVideoCodec): CodecProbe = when (codec) {
    DiagVideoCodec.H264 -> CodecProbe("video/avc")
    DiagVideoCodec.HEVC -> CodecProbe("video/hevc")
    // Perfis como inteiros: HEVCProfileMain10=2, AV1ProfileMain10=2,
    // VP9Profile2=4 (10-bit). Constantes novas demais p/ minSdk 24.
    DiagVideoCodec.HEVC10 -> CodecProbe("video/hevc", profile = 2)
    DiagVideoCodec.AV1 -> CodecProbe("video/av01")
    DiagVideoCodec.AV1_10 -> CodecProbe("video/av01", profile = 2)
    DiagVideoCodec.VP9 -> CodecProbe("video/x-vnd.on2.vp9")
    DiagVideoCodec.VP9_10 -> CodecProbe("video/x-vnd.on2.vp9", profile = 4)
    DiagVideoCodec.MPEG2 -> CodecProbe("video/mpeg2")
    DiagVideoCodec.VC1 -> CodecProbe("video/x-ms-wmv")
    DiagVideoCodec.DOLBY_VISION -> CodecProbe("video/dolby-vision")
}

internal actual fun readVideoCodecSupport(): List<VideoCodecSupport> {
    val decoders = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
    }.getOrDefault(emptyList())
    return DiagVideoCodec.entries.map { codec ->
        val probe = probeFor(codec)
        val matching = decoders.filter { info -> info.matches(probe) }
        val hardware = matching.filter { it.isHardwareDecoder() }
        val best = hardware.firstOrNull() ?: matching.firstOrNull()
        val state = when {
            hardware.isNotEmpty() -> CodecSupportState.HARDWARE
            matching.isNotEmpty() -> CodecSupportState.SOFTWARE
            else -> CodecSupportState.UNSUPPORTED
        }
        val ceiling = if (best != null && codec != DiagVideoCodec.DOLBY_VISION) {
            decoderCeiling(best, probe.mime)
        } else {
            null
        }
        VideoCodecSupport(
            codec = codec,
            state = state,
            maxWidth = ceiling?.first,
            maxHeight = ceiling?.second,
            maxFps = ceiling?.third,
        )
    }
}

private fun MediaCodecInfo.matches(probe: CodecProbe): Boolean = runCatching {
    val type = supportedTypes.firstOrNull { it.equals(probe.mime, ignoreCase = true) }
        ?: return@runCatching false
    val profile = probe.profile ?: return@runCatching true
    getCapabilitiesForType(type).profileLevels.any { it.profile == profile }
}.getOrDefault(false)

private fun MediaCodecInfo.isHardwareDecoder(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isHardwareAccelerated
    } else {
        val lower = name.lowercase()
        !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") &&
            !lower.contains(".sw.")
    }

/** Maior degrau (largura, altura, fps) que o decoder declara aceitar. */
private fun decoderCeiling(info: MediaCodecInfo, mime: String): Triple<Int, Int, Int>? =
    runCatching {
        val type = info.supportedTypes.first { it.equals(mime, ignoreCase = true) }
        val video = info.getCapabilitiesForType(type).videoCapabilities
            ?: return@runCatching null
        val ladder = listOf(
            3840 to 2160,
            2560 to 1440,
            1920 to 1080,
            1280 to 720,
            854 to 480,
        )
        for ((width, height) in ladder) {
            if (video.areSizeAndRateSupported(width, height, 60.0)) {
                return@runCatching Triple(width, height, 60)
            }
            if (video.areSizeAndRateSupported(width, height, 30.0) ||
                video.isSizeSupported(width, height)
            ) {
                return@runCatching Triple(width, height, 30)
            }
        }
        null
    }.getOrNull()

// ---------------------------------------------------------------------------
// Audio: decoder do aparelho, do app (libmpv) ou nao suportado + passthrough.
// ---------------------------------------------------------------------------

private fun audioMime(codec: DiagAudioCodec): String = when (codec) {
    DiagAudioCodec.AAC -> "audio/mp4a-latm"
    DiagAudioCodec.AC3 -> "audio/ac3"
    DiagAudioCodec.EAC3 -> "audio/eac3"
    DiagAudioCodec.TRUEHD -> "audio/true-hd"
    DiagAudioCodec.DTS -> "audio/vnd.dts"
    DiagAudioCodec.DTS_HD -> "audio/vnd.dts.hd"
    DiagAudioCodec.FLAC -> "audio/flac"
    DiagAudioCodec.OPUS -> "audio/opus"
}

private fun readAudioCodecSupport(): List<AudioCodecSupport> {
    val decoders = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
    }.getOrDefault(emptyList())
    // O libmpv embutido decodifica TrueHD/DTS/DTS-HD mesmo sem decoder do
    // aparelho — e assim que esses arquivos tocam hoje no app.
    val appDecoded = setOf(DiagAudioCodec.TRUEHD, DiagAudioCodec.DTS, DiagAudioCodec.DTS_HD)
    return DiagAudioCodec.entries.map { codec ->
        val mime = audioMime(codec)
        val onDevice = decoders.any { info ->
            info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
        AudioCodecSupport(
            codec = codec,
            state = when {
                onDevice -> AudioSupportState.DEVICE
                codec in appDecoded -> AudioSupportState.APP
                else -> AudioSupportState.UNSUPPORTED
            },
        )
    }
}

@Suppress("DEPRECATION")
private fun readAudioPassthrough(context: Context?): Boolean? {
    if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return runCatching {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_E_AC3)
            .setSampleRate(48_000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
            .build()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        // isDirectPlaybackSupported e estatico do AudioTrack (API 29+),
        // nao do AudioManager.
        AudioTrack.isDirectPlaybackSupported(format, attributes)
    }.getOrNull()
}

private fun readAudioOutputChannels(context: Context?): Int? = runCatching {
    val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ?: return@runCatching null
    manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.type != AudioDeviceInfo.TYPE_TELEPHONY }
        .flatMap { it.channelCounts.asIterable() }
        .maxOrNull()
        ?.takeIf { it > 0 }
}.getOrNull()

// ---------------------------------------------------------------------------
// Teste de velocidade: download + ping contra o Cloudflare, com teto de
// dados (~25 MB) e de tempo. Upload fica fora de proposito.
// ---------------------------------------------------------------------------

internal actual suspend fun runDiagnosticsSpeedTest(): SpeedTestResult? =
    withContext(Dispatchers.IO) {
        runCatching {
            val pingMs = measurePingMs()
            val downloadMbps = measureDownloadMbps() ?: return@runCatching null
            SpeedTestResult(downloadMbps = downloadMbps, pingMs = pingMs)
        }.getOrNull()
    }

private fun openSpeedConnection(url: String): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", "NuvioAdvanced")
        setRequestProperty("Cache-Control", "no-store")
    }

private fun measurePingMs(): Int? {
    val samples = mutableListOf<Long>()
    repeat(3) {
        val started = System.nanoTime()
        runCatching {
            openSpeedConnection("https://speed.cloudflare.com/__down?bytes=0").use { conn ->
                conn.inputStream.readBytes()
            }
        }.onSuccess {
            samples += (System.nanoTime() - started) / 1_000_000L
        }
    }
    return samples.sorted().getOrNull(samples.size / 2)?.toInt()
}

private fun measureDownloadMbps(): Double? {
    val connection = openSpeedConnection("https://speed.cloudflare.com/__down?bytes=25000000")
    return try {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        val started = System.nanoTime()
        connection.inputStream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                if (elapsedMs > 15_000L) break
            }
        }
        val elapsedSeconds = (System.nanoTime() - started) / 1_000_000_000.0
        if (total <= 0L || elapsedSeconds <= 0.0) {
            null
        } else {
            total * 8.0 / elapsedSeconds / 1_000_000.0
        }
    } finally {
        connection.disconnect()
    }
}

private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T =
    try {
        block(this)
    } finally {
        disconnect()
    }
