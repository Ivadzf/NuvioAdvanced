package com.nuvio.app.features.livetv

import androidx.compose.runtime.Composable

internal class LiveTvPlaylistFilePicker internal constructor(
    val canPickFiles: Boolean,
    private val launchPicker: () -> Unit,
) {
    fun launch() = launchPicker()
}

/**
 * Arquivo local escolhido pela pessoa (M3U/M3U8 de TV ao vivo ou de
 * VOD). [onPlaylistLoaded] recebe nome, conteudo lido na hora e a
 * referencia persistente do arquivo (URI SAF no Android com permissao
 * persistente; caminho da copia importada no iOS) p/ atualizar
 * relendo o mesmo arquivo depois, por perfil como as demais fontes.
 * Referencia null = so o conteudo vale (sem releitura possivel).
 */
@Composable
internal expect fun rememberLiveTvPlaylistFilePicker(
    onPlaylistLoaded: (fileName: String?, content: String, reference: String?) -> Unit,
    onError: (String) -> Unit,
): LiveTvPlaylistFilePicker

/** Arquivo local sumiu/moveu ou a permissao caiu: erro claro p/ tela. */
internal class LiveTvLocalPlaylistFileMissingException :
    Exception("local playlist file missing or unreadable")

/**
 * Rele o arquivo local pela referencia guardada. Lanca
 * [LiveTvLocalPlaylistFileMissingException] quando o arquivo nao
 * existe mais, a permissao foi revogada ou passa do teto de tamanho.
 */
internal expect fun readLiveTvLocalPlaylistFile(reference: String): String

internal const val LIVE_TV_LOCAL_PLAYLIST_MAX_BYTES = 64 * 1024 * 1024
