package com.nuvio.app.features.livetv

import com.nuvio.app.features.player.PlaybackDrm

data class LiveTvChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String? = null,
    val group: String? = null,
    val playlistId: String? = null,
    val playlistName: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val streamType: String? = null,
    val stalkerCommand: String? = null,
    val epgId: String? = null,
    val drm: PlaybackDrm? = null,
    // Canal vindo de addon: a stream resolve pelo addon ao tocar.
    val addonManifestUrl: String? = null,
    val addonType: String? = null,
    val addonMetaId: String? = null,
    // Cópias do mesmo canal (duplicados agrupados): fila do failover.
    val alternates: List<LiveTvChannel> = emptyList(),
    // Arquivo/catch-up declarado pela própria fonte; null = sem reprise.
    val catchup: LiveTvCatchup? = null,
    // tvg-name do M3U quando difere do nome exibido (a detecção de
    // episódio SxxExx do VOD olha os dois).
    val tvgName: String? = null,
) {
    val isAddonChannel: Boolean get() = addonManifestUrl != null && addonMetaId != null
}

/**
 * Arquivo (catch-up) declarado pela fonte do canal. [type] é o formato
 * declarado: "xc"/"xtream", "default"/"append" (template em [source]),
 * "shift"/"timeshift", "flussonic" ou "stalker". [days] é a janela de
 * arquivo em dias; [correctionHours] é o catchup-correction da playlist;
 * [serverTimezone] é o fuso do servidor Xtream quando o painel informa.
 */
data class LiveTvCatchup(
    val type: String,
    val source: String? = null,
    val days: Int = 1,
    val correctionHours: Double = 0.0,
    val serverTimezone: String? = null,
) {
    companion object {
        const val TYPE_STALKER = "stalker"
        const val TYPE_XTREAM = "xc"
    }
}

data class LiveTvEpgProgram(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
    val category: String? = null,
    // Stalker: id do programa no arquivo do portal, só quando o portal
    // marcou o programa como arquivado (mark_archive). Sem isso, sem reprise.
    val archiveProgramId: String? = null,
) {
    fun isAiringAt(timeMillis: Long): Boolean = timeMillis in startMillis until endMillis

    fun progressAt(timeMillis: Long): Float {
        val duration = endMillis - startMillis
        if (duration <= 0L) return 0f
        return ((timeMillis - startMillis).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }
}

data class LiveTvEpgChannelOption(
    val epgKey: String,
    val name: String,
)

data class LiveTvEpgSource(
    val id: String,
    val name: String,
    val url: String,
    val isEnabled: Boolean = true,
)

data class LiveTvStalkerSettings(
    val portalUrl: String = "",
    val macAddress: String = "",
    val username: String = "",
    val password: String = "",
    val isEnabled: Boolean = true,
) {
    val isConfigured: Boolean get() = portalUrl.isNotBlank() && macAddress.isNotBlank()
}

data class LiveTvXtreamSettings(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val isEnabled: Boolean = true,
) {
    val isConfigured: Boolean get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
}

enum class LiveTvPlaylistType {
    Url,
    LocalFile,
}

data class LiveTvPlaylist(
    val id: String,
    val name: String,
    val type: LiveTvPlaylistType,
    // Url: a URL. LocalFile: ultimo conteudo lido do arquivo (cache
    // p/ o guia nao esvaziar se o arquivo sumir).
    val source: String,
    val isEnabled: Boolean = true,
    // LocalFile: referencia persistente do arquivo escolhido (URI
    // SAF/caminho) p/ atualizar relendo o mesmo arquivo. Null em
    // listas locais antigas, so com o conteudo guardado.
    val localFileReference: String? = null,
)

/**
 * Fonte VOD (filmes/séries) da própria pessoa: URL M3U ou servidor
 * Xtream com usuário/senha dela. Nada embutido, nenhuma lista padrão —
 * sem fonte configurada, o Sob demanda segue como antes (só o Xtream
 * de TV ao vivo, quando houver). Guardada por perfil, como as demais
 * fontes de TV.
 */
enum class LiveTvVodSourceType {
    M3uUrl,
    Xtream,
    // Arquivo M3U/M3U8 local escolhido pela pessoa; url guarda a
    // referencia persistente do arquivo (URI SAF/caminho).
    M3uLocalFile,
}

data class LiveTvVodSource(
    val id: String,
    val name: String,
    val type: LiveTvVodSourceType,
    // M3uUrl: URL da lista. Xtream: URL do servidor. M3uLocalFile:
    // referencia persistente do arquivo local.
    val url: String,
    val username: String = "",
    val password: String = "",
    val isEnabled: Boolean = true,
) {
    val isConfigured: Boolean
        get() = when (type) {
            LiveTvVodSourceType.M3uUrl,
            LiveTvVodSourceType.M3uLocalFile,
            -> url.isNotBlank()
            LiveTvVodSourceType.Xtream ->
                url.isNotBlank() && username.isNotBlank() && password.isNotBlank()
        }

    /** Xtream desta fonte no formato que o cliente de portal já usa. */
    fun xtreamSettings(): LiveTvXtreamSettings = LiveTvXtreamSettings(
        serverUrl = url,
        username = username,
        password = password,
        isEnabled = isEnabled,
    )
}

data class LiveTvUiState(
    val playlistUrl: String = "",
    val playlists: List<LiveTvPlaylist> = emptyList(),
    val stalkerSettings: LiveTvStalkerSettings = LiveTvStalkerSettings(),
    val xtreamSettings: LiveTvXtreamSettings = LiveTvXtreamSettings(),
    val channels: List<LiveTvChannel> = emptyList(),
    val favoriteChannelIds: Set<String> = emptySet(),
    val lastWatchedChannelId: String? = null,
    val recentChannelIds: List<String> = emptyList(),
    val isChannelGridEnabled: Boolean = false,
    val isNavigationEnabled: Boolean = true,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val epgSources: List<LiveTvEpgSource> = emptyList(),
    val isEpgAutoDetectEnabled: Boolean = true,
    val isEpgBrFallbackEnabled: Boolean = true,
    val epgOverrides: Map<String, String> = emptyMap(),
    val epgChannelOptions: List<LiveTvEpgChannelOption> = emptyList(),
    val epgPrograms: Map<String, List<LiveTvEpgProgram>> = emptyMap(),
    val isEpgLoading: Boolean = false,
    val epgErrorMessage: String? = null,
    val isAddonChannelsEnabled: Boolean = true,
    val isAddonChannelsLoading: Boolean = false,
    val isGroupDuplicatesEnabled: Boolean = true,
    val vodSources: List<LiveTvVodSource> = emptyList(),
    // Organizador de canais e som por canal, do perfil. Vazios =
    // guia e som atuais, sem nenhuma mudanca.
    val channelOrganizer: LiveTvChannelOrganizerState = LiveTvChannelOrganizerState(),
    val channelSound: LiveTvChannelSoundState = LiveTvChannelSoundState(),
    // Fonte de canais escolhida no seletor (hamburguer), do perfil.
    // Null = todas as fontes, guia como sempre. Chave estavel sem
    // URL (ver LiveTvSourceSelector.kt).
    val selectedChannelSourceKey: String? = null,
) {
    val hasPlaylist: Boolean
        get() = playlists.isNotEmpty() || playlistUrl.isNotBlank() ||
            stalkerSettings.isConfigured || xtreamSettings.isConfigured

    // Sob demanda disponível: o Xtream de TV ao vivo (como antes) ou
    // alguma fonte VOD própria ligada.
    val hasVodSource: Boolean
        get() = (xtreamSettings.isEnabled && xtreamSettings.isConfigured) ||
            vodSources.any { it.isEnabled && it.isConfigured }

    val hasAddonChannels: Boolean
        get() = isAddonChannelsEnabled && channels.any { it.isAddonChannel }

    // A aba aparece sempre (inclusive sem nenhuma fonte configurada, com
    // estado vazio util); so some se a pessoa desligar nas configuracoes.
    val showInNavigation: Boolean
        get() = isNavigationEnabled
}
