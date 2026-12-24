package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogger
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

// Catch-up (reprise): só onde a própria fonte declara arquivo — Xtream com
// tv_archive, M3U com catchup/timeshift declarado, Stalker com tv_archive e
// programa marcado no arquivo do portal. Sem declaração, nenhuma opção na
// tela e nenhuma URL montada por chute.
//
// A montagem da URL segue os formatos que os provedores usam (default/append
// com template catchup-source, shift, flussonic e o /timeshift/ do Xtream),
// lógica adaptada das forks IPTV analisadas (NuvioPlusIPTV/One-M, GPL-3.0),
// reimplementada sobre o modelo do Advanced. A URL montada nunca vai pro
// log: no Xtream ela carrega a credencial da conta.

private const val CATCHUP_LOG_TAG = "LiveTvCatchup"

/**
 * A cópia que tem arquivo: o próprio canal ou uma cópia agrupada
 * (duplicados). A reprise sai dessa cópia inteira — URL, headers e
 * declaração casam — nunca misturando a declaração de uma com a URL de
 * outra.
 */
internal fun LiveTvChannel.catchupCopy(): LiveTvChannel? =
    takeIf { it.catchup != null } ?: alternates.firstOrNull { it.catchup != null }

/** O canal tem reprise declarada (em alguma cópia)? */
internal fun LiveTvChannel.hasCatchup(): Boolean = catchupCopy() != null

/**
 * O programa pode ser reprisado agora? Só programa que já começou, dentro
 * da janela de arquivo declarada; no Stalker, só o programa que o portal
 * marcou como arquivado (archiveProgramId presente).
 */
internal fun LiveTvChannel.isCatchupAvailable(program: LiveTvEpgProgram, nowMillis: Long): Boolean {
    val copy = catchupCopy() ?: return false
    val catchup = copy.catchup ?: return false
    if (program.startMillis >= nowMillis) return false
    if (catchup.type == LiveTvCatchup.TYPE_STALKER && program.archiveProgramId.isNullOrBlank()) return false
    val maxAgeMillis = catchup.days.coerceAtLeast(1) * 24L * 60L * 60L * 1000L
    return nowMillis - program.startMillis <= maxAgeMillis
}

/**
 * Monta a URL de reprise do programa a partir dos dados da própria fonte.
 * Null quando o formato declarado não monta (ex.: xc numa URL que não é
 * Xtream) ou no Stalker, cuja URL só sai do create_link do portal.
 */
internal fun buildLiveTvCatchupUrl(
    channel: LiveTvChannel,
    program: LiveTvEpgProgram,
    nowMillis: Long,
): String? {
    val catchup = channel.catchup ?: return null
    if (catchup.type == LiveTvCatchup.TYPE_STALKER) return null
    val correctionMillis = (catchup.correctionHours * 3_600_000.0).toLong()
    val startMillis = program.startMillis + correctionMillis
    // Programa no ar (assistir do início): pede só o trecho já exibido —
    // painel costuma recusar janela que entra no futuro.
    val endMillis = minOf(program.endMillis, nowMillis) + correctionMillis
    val startSeconds = startMillis / 1000L
    val endSeconds = endMillis / 1000L
    val nowSeconds = nowMillis / 1000L
    val durationSeconds = (endSeconds - startSeconds).coerceAtLeast(60L)
    val liveUrl = channel.streamUrl
    val zone = catchup.serverTimezone
        ?.takeIf(String::isNotBlank)
        ?.let { runCatching { TimeZone.of(it) }.getOrNull() }
    fun fill(template: String): String =
        fillCatchupTemplate(template, startSeconds, endSeconds, nowSeconds, durationSeconds, zone)
    return when (catchup.type) {
        "append" -> catchup.source?.takeIf(String::isNotBlank)?.let { liveUrl + fill(it) }
        "default" -> {
            val source = catchup.source?.takeIf(String::isNotBlank)
            when {
                source == null -> xtreamCatchupUrl(liveUrl, startMillis, durationSeconds, zone)
                    ?: shiftCatchupUrl(liveUrl, startSeconds, nowSeconds)
                source.startsWith("http://", ignoreCase = true) ||
                    source.startsWith("https://", ignoreCase = true) -> fill(source)
                else -> liveUrl + fill(source)
            }
        }
        "shift", "timeshift" -> xtreamCatchupUrl(liveUrl, startMillis, durationSeconds, zone)
            ?: shiftCatchupUrl(liveUrl, startSeconds, nowSeconds)
        "flussonic", "flussonic-hls", "flussonic-ts", "fs" ->
            flussonicCatchupUrl(liveUrl, startSeconds, durationSeconds)
        "xc", "xtream" -> xtreamCatchupUrl(liveUrl, startMillis, durationSeconds, zone)
        else -> catchup.source?.takeIf(String::isNotBlank)?.let { fill(it) }
    }
}

/** http://host:port/(live/)?user/pass/id(.ext) -> /timeshift/user/pass/minutos/inicio/id.m3u8 */
private val xtreamLiveLink = Regex(
    """^(https?://[^?#\s]+?)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?(\?.*)?$""",
    RegexOption.IGNORE_CASE,
)

private fun xtreamCatchupUrl(
    liveUrl: String,
    startMillis: Long,
    durationSeconds: Long,
    serverZone: TimeZone?,
): String? {
    val match = xtreamLiveLink.find(liveUrl) ?: return null
    val (host, user, password, id) = match.destructured
    val query = match.groupValues[6]
    val minutes = (durationSeconds / 60L).coerceAtLeast(1L)
    // HLS: a reprise vem com duração, então posição/seek de VOD funcionam.
    // O horário vai no relógio do servidor quando o painel informa o fuso;
    // senão, no do aparelho.
    val stamp = catchupStamp(startMillis, serverZone ?: TimeZone.currentSystemDefault())
    return "$host/timeshift/$user/$password/$minutes/$stamp/$id.m3u8$query"
}

private fun shiftCatchupUrl(liveUrl: String, startSeconds: Long, nowSeconds: Long): String {
    val separator = if ('?' in liveUrl) '&' else '?'
    return "$liveUrl${separator}utc=$startSeconds&lutc=$nowSeconds"
}

private val flussonicLink = Regex("""^(https?://[^/]+)/(.*)/([^/?]*)(\?.*)?$""")

private fun flussonicCatchupUrl(liveUrl: String, startSeconds: Long, durationSeconds: Long): String? {
    val match = flussonicLink.find(liveUrl) ?: return null
    val host = match.groupValues[1]
    val stream = match.groupValues[2]
    val file = match.groupValues[3]
    val query = match.groupValues[4]
    return if (file.endsWith(".m3u8", ignoreCase = true) || file.isEmpty()) {
        val base = file.removeSuffix(".m3u8").ifEmpty { "index" }
        "$host/$stream/$base-$startSeconds-$durationSeconds.m3u8$query"
    } else {
        "$host/$stream/timeshift_abs-$startSeconds.ts$query"
    }
}

private val formattedCatchupToken = Regex("""\$?\{(utc|start|utcend|end|lutc|now|timestamp):([^}]+)\}""")
private val durationCatchupToken = Regex("""\$?\{duration:(\d+)\}""")
private val offsetCatchupToken = Regex("""\$?\{offset:(\d+)\}""")

/**
 * Preenche o template catchup-source: {utc}/{start}/{end}/{lutc}/{now} em
 * epoch, {duration}/{offset} em segundos (com divisor opcional
 * {duration:60}), datas formatadas {utc:Y-m-d:H-M} e os soltos
 * {Y}{m}{d}{H}{M}{S} do início do programa. Data formatada de link Xtream
 * vai no fuso do servidor quando conhecido; o resto, em UTC — é o que os
 * provedores esperam de cada forma.
 */
internal fun fillCatchupTemplate(
    template: String,
    startSeconds: Long,
    endSeconds: Long,
    nowSeconds: Long,
    durationSeconds: Long,
    serverZone: TimeZone?,
): String {
    val xtreamLink = template.contains("/timeshift/", ignoreCase = true) ||
        template.contains("timeshift.php", ignoreCase = true)
    val formatZone = if (serverZone != null && xtreamLink) serverZone else TimeZone.UTC
    var out = formattedCatchupToken.replace(template) { match ->
        val epoch = when (match.groupValues[1]) {
            "utcend", "end" -> endSeconds
            "lutc", "now", "timestamp" -> nowSeconds
            else -> startSeconds
        }
        formatCatchupPattern(match.groupValues[2], epoch, formatZone)
    }
    out = durationCatchupToken.replace(out) { match ->
        val divisor = match.groupValues[1].toLongOrNull()?.coerceAtLeast(1L) ?: 1L
        (durationSeconds / divisor).toString()
    }
    out = offsetCatchupToken.replace(out) { match ->
        val divisor = match.groupValues[1].toLongOrNull()?.coerceAtLeast(1L) ?: 1L
        ((nowSeconds - startSeconds) / divisor).toString()
    }
    val simple = mapOf(
        "utc" to startSeconds, "start" to startSeconds, "timestamp" to nowSeconds,
        "utcend" to endSeconds, "end" to endSeconds,
        "lutc" to nowSeconds, "now" to nowSeconds,
        "duration" to durationSeconds, "offset" to (nowSeconds - startSeconds),
    )
    simple.forEach { (key, value) ->
        out = out.replace("\${$key}", value.toString()).replace("{$key}", value.toString())
    }
    val start = Instant.fromEpochMilliseconds(startSeconds * 1000L)
        .toLocalDateTime(serverZone ?: TimeZone.currentSystemDefault())
    return out
        .replace("{Y}", start.year.toString().padStart(4, '0'))
        .replace("{m}", start.monthNumber.toString().padStart(2, '0'))
        .replace("{d}", start.dayOfMonth.toString().padStart(2, '0'))
        .replace("{H}", start.hour.toString().padStart(2, '0'))
        .replace("{M}", start.minute.toString().padStart(2, '0'))
        .replace("{S}", start.second.toString().padStart(2, '0'))
}

/** Padrão estilo strftime (Y m d H M S; o resto copia como está). */
private fun formatCatchupPattern(pattern: String, epochSeconds: Long, zone: TimeZone): String {
    val dateTime = Instant.fromEpochMilliseconds(epochSeconds * 1000L).toLocalDateTime(zone)
    return buildString {
        pattern.forEach { char ->
            append(
                when (char) {
                    'Y' -> dateTime.year.toString().padStart(4, '0')
                    'm' -> dateTime.monthNumber.toString().padStart(2, '0')
                    'd' -> dateTime.dayOfMonth.toString().padStart(2, '0')
                    'H' -> dateTime.hour.toString().padStart(2, '0')
                    'M' -> dateTime.minute.toString().padStart(2, '0')
                    'S' -> dateTime.second.toString().padStart(2, '0')
                    else -> char.toString()
                },
            )
        }
    }
}

/** "yyyy-MM-dd:HH-mm" do Xtream, no fuso dado. */
private fun catchupStamp(epochMillis: Long, zone: TimeZone): String {
    val dateTime = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(zone)
    val year = dateTime.year.toString().padStart(4, '0')
    val month = dateTime.monthNumber.toString().padStart(2, '0')
    val day = dateTime.dayOfMonth.toString().padStart(2, '0')
    val hour = dateTime.hour.toString().padStart(2, '0')
    val minute = dateTime.minute.toString().padStart(2, '0')
    return "$year-$month-$day:$hour-$minute"
}

/** Log da frente: tipo, idade e duração — nunca URL, credencial ou IP. */
internal fun logCatchupRequest(channel: LiveTvChannel, program: LiveTvEpgProgram, nowMillis: Long) {
    val type = channel.catchupCopy()?.catchup?.type ?: "none"
    val ageMinutes = ((nowMillis - program.startMillis) / 60_000L).coerceAtLeast(0L)
    val durationMinutes = ((program.endMillis - program.startMillis) / 60_000L).coerceAtLeast(0L)
    InAppLogger.info(
        CATCHUP_LOG_TAG,
        "replay requested type=$type ageMin=$ageMinutes durationMin=$durationMinutes " +
            "airing=${program.isAiringAt(nowMillis)}",
    )
}

internal fun logCatchupFailure(type: String?, error: Throwable?) {
    InAppLogger.warn(
        CATCHUP_LOG_TAG,
        "replay unavailable type=${type ?: "none"} error=${error?.let { it::class.simpleName } ?: "no-url"}",
    )
}
