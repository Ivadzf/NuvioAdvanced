package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogRedaction

/**
 * Fontes VOD da própria pessoa (M3U de filmes/séries ou Xtream só de
 * VOD), além do Xtream de TV ao vivo que já servia o Sob demanda.
 * Genérico: nenhuma lista, conta ou credencial embutida — a fonte é
 * sempre a que a pessoa cadastrou, guardada por perfil como as demais
 * fontes de TV, e credencial nunca vai pro log nem pra tela de erro
 * (ver [sanitizeVodErrorMessage] e a redação central de log, que já
 * mascara /movie/<usuario>/<senha>/ e /series/...).
 */

/** Erro de fonte VOD com motivo claro p/ tela, sem URL nem credencial. */
internal enum class LiveTvVodError {
    InvalidList,
    LoginRefused,
    EmptyCatalog,
    NoStream,
    SourceUnavailable,
    LocalFileMissing,
}

internal class LiveTvVodException(
    val error: LiveTvVodError,
    val sourceName: String,
) : Exception("vod:${error.name}")

/** Fonte pronta p/ buscar catálogo: a VOD cadastrada ou o Xtream da TV. */
internal data class LiveTvResolvedVodSource(
    val id: String,
    val name: String,
    val type: LiveTvVodSourceType,
    val url: String,
    val username: String = "",
    val password: String = "",
) {
    fun xtreamSettings(): LiveTvXtreamSettings = LiveTvXtreamSettings(
        serverUrl = url,
        username = username,
        password = password,
    )

    // Assinatura p/ cache: muda quando a fonte muda, sem guardar a
    // credencial em claro no arquivo de cache.
    fun signature(): String =
        "$id|${type.name}|${url.length}:${url.hashCode()}|" +
            "${username.hashCode()}|${password.hashCode()}"
}

internal const val LIVE_TV_VOD_LEGACY_XTREAM_SOURCE_ID = "xtream-live"

/** Fontes ativas do Sob demanda, na ordem: Xtream da TV, depois as VOD. */
internal fun liveTvResolvedVodSources(state: LiveTvUiState): List<LiveTvResolvedVodSource> =
    buildList {
        val xtream = state.xtreamSettings
        if (xtream.isEnabled && xtream.isConfigured) {
            add(
                LiveTvResolvedVodSource(
                    id = LIVE_TV_VOD_LEGACY_XTREAM_SOURCE_ID,
                    name = "Xtream",
                    type = LiveTvVodSourceType.Xtream,
                    url = xtream.serverUrl,
                    username = xtream.username,
                    password = xtream.password,
                ),
            )
        }
        state.vodSources
            .filter { it.isEnabled && it.isConfigured }
            .forEach { source ->
                add(
                    LiveTvResolvedVodSource(
                        id = source.id,
                        name = source.name,
                        type = source.type,
                        url = source.url,
                        username = source.username,
                        password = source.password,
                    ),
                )
            }
    }

/** Host p/ mostrar na lista de fontes — nunca a URL com credencial. */
internal fun liveTvVodSourceHostLabel(url: String): String {
    val trimmed = url.trim()
    val host = trimmed
        .substringAfter("://", missingDelimiterValue = trimmed)
        .substringAfter('@')
        .substringBefore('/')
        .substringBefore('?')
        .trim()
    return host.ifBlank { trimmed.substringBefore('?') }
}

/**
 * Mensagem de erro segura p/ tela: exceção de rede pode trazer a URL
 * inteira (com usuário/senha da lista) — passa pela mesma redação do
 * log antes de aparecer.
 */
internal fun sanitizeVodErrorMessage(message: String?): String =
    InAppLogRedaction.redact(message?.trim().orEmpty()).take(240)

// Codec do blob guardado por perfil (mesmo formato das playlists:
// registros \u001E, campos \u001F escapados com %).
private const val vodRecordSeparator = "\u001E"
private const val vodFieldSeparator = "\u001F"

internal fun encodeLiveTvVodSources(sources: List<LiveTvVodSource>): String =
    sources.joinToString(vodRecordSeparator) { source ->
        listOf(
            source.id,
            source.name,
            source.type.name,
            source.url,
            source.username,
            source.password,
            source.isEnabled.toString(),
        ).joinToString(vodFieldSeparator) { escapeVodField(it) }
    }

internal fun decodeLiveTvVodSources(blob: String): List<LiveTvVodSource> =
    blob
        .split(vodRecordSeparator)
        .mapNotNull { record ->
            if (record.isBlank()) return@mapNotNull null
            val fields = record.split(vodFieldSeparator).map(::unescapeVodField)
            val type = fields.getOrNull(2)?.let { raw ->
                LiveTvVodSourceType.entries.firstOrNull { it.name == raw }
            } ?: return@mapNotNull null
            LiveTvVodSource(
                id = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                name = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: "VOD",
                type = type,
                url = fields.getOrNull(3)?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                username = fields.getOrNull(4).orEmpty(),
                password = fields.getOrNull(5).orEmpty(),
                isEnabled = fields.getOrNull(6)?.equals("false", ignoreCase = true) != true,
            )
        }

internal fun stableLiveTvVodSourceId(type: LiveTvVodSourceType, url: String, username: String): String =
    "vod:${type.name.lowercase()}:${(url.trim().lowercase() + "|" + username.trim()).hashCode().toUInt().toString(16)}"

private fun escapeVodField(value: String): String =
    value
        .replace("%", "%25")
        .replace(vodRecordSeparator, "%1E")
        .replace(vodFieldSeparator, "%1F")

private fun unescapeVodField(value: String): String =
    value
        .replace("%1F", vodFieldSeparator)
        .replace("%1E", vodRecordSeparator)
        .replace("%25", "%")
