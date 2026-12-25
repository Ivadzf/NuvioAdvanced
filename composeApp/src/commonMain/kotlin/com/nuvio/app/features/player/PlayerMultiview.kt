package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.playback.streamRequiresLibmpv
import com.nuvio.app.core.playback.streamScheme
import com.nuvio.app.core.playback.unsupportedStreamProtocol
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.diagnostics.CodecSupportState
import com.nuvio.app.features.diagnostics.DeviceDiagnostics
import com.nuvio.app.features.diagnostics.DiagVideoCodec
import com.nuvio.app.features.diagnostics.NetworkKind
import com.nuvio.app.features.diagnostics.ThermalState
import com.nuvio.app.features.diagnostics.readDeviceDiagnostics
import com.nuvio.app.features.livetv.LiveTvChannel
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.normalizeEpgChannelName
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_multiview_add_channel
import nuvio.composeapp.generated.resources.live_tv_multiview_already_in_grid
import nuvio.composeapp.generated.resources.live_tv_multiview_audio_here
import nuvio.composeapp.generated.resources.live_tv_multiview_close_window
import nuvio.composeapp.generated.resources.live_tv_multiview_exit
import nuvio.composeapp.generated.resources.live_tv_multiview_limit_reached
import nuvio.composeapp.generated.resources.live_tv_multiview_swap_channel
import nuvio.composeapp.generated.resources.live_tv_multiview_tap_for_audio
import nuvio.composeapp.generated.resources.live_tv_multiview_window_failed
import nuvio.composeapp.generated.resources.player_error_unsupported_protocol
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// Multiview (2 a 4 canais ao mesmo tempo, som segue a janela tocada):
// ideia adaptada das forks IPTV analisadas (NuvioPlusIPTV/One-M/Lucid,
// GPL-3.0), reimplementada sobre o player do Advanced.
//
// Desenho p/ nao reiniciar o canal principal: a superficie principal fica
// no mesmo lugar da arvore de composicao (mesma key) e so encolhe
// (videoModifier vira fracao da tela); as janelas secundarias sao
// superficies proprias por cima. Sair da grade devolve o principal a tela
// cheia sem recriar o player dele.
//
// Janela secundaria e cidada de segunda classe de proposito: ExoPlayer
// forcado, sem Cast, sem foco de audio (pedir foco pausaria o principal),
// sem Now Playing, nasce muda e com teto de altura de video — janela
// pequena nao puxa 4K nem estoura decoder/Wi-Fi. O teto de janelas vem da
// capacidade medida pelo diagnostico do aparelho (RAM, decoder de
// hardware, termica e link de rede), nunca de promessa fixa.

/** Uma janela secundaria da grade. [channel] e o canal escolhido (com
 *  copias reserva); [playable] e a copia resolvida que esta tocando. */
internal data class MultiviewWindowState(
    val channel: LiveTvChannel,
    val playable: LiveTvChannel,
    val triedIds: Set<String> = setOf(channel.id),
    val failed: Boolean = false,
) {
    val id: String get() = channel.id
}

/** Teto medido do aparelho p/ a grade. */
internal data class MultiviewCapacity(
    val maxWindows: Int,
    val weakNetwork: Boolean,
    val lowFreeRam: Boolean,
)

/** True se ainda cabe uma janela NOVA: [totalWindows] conta o principal. */
internal fun multiviewCanAddWindow(totalWindows: Int, maxWindows: Int): Boolean =
    totalWindows < maxWindows

/**
 * Grade 4 so com prova medida: RAM total >= 6 GB, RAM livre >= 1,5 GB
 * (quando medida), decoder de hardware H.264/HEVC ate pelo menos 1080p,
 * sem superaquecimento e rede que aguente (sem Wi-Fi fraco abaixo de
 * 100 Mb/s de link, sem dados moveis medidos). Qualquer duvida = 2,
 * que e o caso seguro p/ dois jogos. Sem medida de decoder/RAM (iOS,
 * diagnostico incompleto) tambem fica em 2.
 */
internal fun multiviewCapacity(d: DeviceDiagnostics): MultiviewCapacity {
    val weakNetwork = (d.networkKind == NetworkKind.WIFI &&
        (d.networkLinkMbps ?: Int.MAX_VALUE) in 1 until 50) ||
        (d.networkKind == NetworkKind.CELLULAR && d.networkMetered == true)
    val lowFreeRam = (d.ramFreeMb ?: Long.MAX_VALUE) < 768L
    val decoder1080 = listOf(DiagVideoCodec.H264, DiagVideoCodec.HEVC).any { codec ->
        val support = d.videoCodec(codec)
        support?.state == CodecSupportState.HARDWARE && (support.maxLines ?: 0) >= 1080
    }
    val wifiLinkOk = d.networkKind != NetworkKind.WIFI ||
        (d.networkLinkMbps ?: Int.MAX_VALUE) >= 100
    val canFour = (d.ramTotalMb ?: 0L) >= 6_144L &&
        (d.ramFreeMb ?: Long.MAX_VALUE) >= 1_536L &&
        decoder1080 &&
        d.thermal != ThermalState.HOT &&
        !weakNetwork &&
        wifiLinkOk &&
        d.networkKind != NetworkKind.CELLULAR &&
        d.networkKind != NetworkKind.OFFLINE
    return MultiviewCapacity(
        maxWindows = if (canFour) 4 else 2,
        weakNetwork = weakNetwork,
        lowFreeRam = lowFreeRam,
    )
}

/**
 * Teto de altura das janelas secundarias: 720p na grade de 2, 480p com
 * 3-4 janelas, rede fraca ou pouca RAM livre. E teto de janela, nao
 * rotulo de qualidade — nada disso aparece em cartao.
 */
internal fun multiviewSecondaryMaxHeightPx(
    totalWindows: Int,
    capacity: MultiviewCapacity,
): Int = when {
    totalWindows >= 3 -> 480
    capacity.weakNetwork || capacity.lowFreeRam -> 480
    else -> 720
}

/** Retangulo de janela em fracoes da tela (0..1). Indice 0 = principal. */
internal data class MultiviewRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/**
 * Grade: 2 = metades; 3 = principal metade + duas empilhadas na outra
 * metade; 4 = quadrantes. Paisagem divide na vertical, retrato na
 * horizontal. O principal e sempre o primeiro retangulo, encostado no
 * canto inicial (so encolhe, nao muda de lugar na arvore).
 */
internal fun multiviewRects(totalWindows: Int, landscape: Boolean): List<MultiviewRect> {
    val total = totalWindows.coerceIn(1, 4)
    if (total == 1) return listOf(MultiviewRect(0f, 0f, 1f, 1f))
    return if (landscape) {
        when (total) {
            2 -> listOf(
                MultiviewRect(0f, 0f, 0.5f, 1f),
                MultiviewRect(0.5f, 0f, 0.5f, 1f),
            )
            3 -> listOf(
                MultiviewRect(0f, 0f, 0.5f, 1f),
                MultiviewRect(0.5f, 0f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0.5f, 0.5f, 0.5f),
            )
            else -> listOf(
                MultiviewRect(0f, 0f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0f, 0.5f, 0.5f),
                MultiviewRect(0f, 0.5f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0.5f, 0.5f, 0.5f),
            )
        }
    } else {
        when (total) {
            2 -> listOf(
                MultiviewRect(0f, 0f, 1f, 0.5f),
                MultiviewRect(0f, 0.5f, 1f, 0.5f),
            )
            3 -> listOf(
                MultiviewRect(0f, 0f, 1f, 0.5f),
                MultiviewRect(0f, 0.5f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0.5f, 0.5f, 0.5f),
            )
            else -> listOf(
                MultiviewRect(0f, 0f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0f, 0.5f, 0.5f),
                MultiviewRect(0f, 0.5f, 0.5f, 0.5f),
                MultiviewRect(0.5f, 0.5f, 0.5f, 0.5f),
            )
        }
    }
}

/** Volume de uma janela: so a focada soa, no nivel salvo dela. */
internal fun multiviewVolumeFor(
    windowIndex: Int,
    focusedIndex: Int,
    audibleLevel: Float,
): Float = if (windowIndex == focusedIndex) audibleLevel.coerceIn(0.05f, 2f) else 0f

/** Proxima copia reserva ainda nao tentada da janela (failover). */
internal fun multiviewNextAlternate(window: MultiviewWindowState): LiveTvChannel? =
    window.channel.alternates.firstOrNull { it.id !in window.triedIds }

/**
 * Identidade de um canal p/ a grade: id, nome normalizado (o mesmo
 * criterio do agrupamento de duplicados) e URL, do canal e das copias
 * reserva. So o id nao basta: o principal pode ter aberto por uma copia
 * (addon) e o painel entrega o representante agrupado de outra fonte
 * (playlist) com id diferente — era assim que o mesmo canal (ex.: Band)
 * entrava na janela secundaria e as duas tocavam a mesma programacao,
 * com rotulo certo e video igual ao principal.
 */
internal fun multiviewChannelIdentityKeys(channel: LiveTvChannel): Set<String> {
    val keys = mutableSetOf<String>()
    fun add(copy: LiveTvChannel) {
        keys += "id:${copy.id}"
        normalizeEpgChannelName(copy.name).takeIf(String::isNotBlank)?.let { keys += "name:$it" }
        copy.streamUrl.takeIf(String::isNotBlank)?.let { keys += "url:$it" }
    }
    add(channel)
    channel.alternates.forEach(::add)
    return keys
}

/** Identidade do canal principal, que nao e um [LiveTvChannel] no runtime. */
internal fun multiviewMainIdentityKeys(
    mainId: String?,
    mainName: String?,
    mainUrl: String?,
): Set<String> {
    val keys = mutableSetOf<String>()
    mainId?.takeIf(String::isNotBlank)?.let { keys += "id:$it" }
    mainName?.let(::normalizeEpgChannelName)?.takeIf(String::isNotBlank)?.let { keys += "name:$it" }
    mainUrl?.takeIf(String::isNotBlank)?.let { keys += "url:$it" }
    return keys
}

/** True se [candidate] e o mesmo canal de alguma identidade em [others]. */
internal fun multiviewIsSameChannel(
    candidate: LiveTvChannel,
    others: Collection<Set<String>>,
): Boolean {
    val keys = multiviewChannelIdentityKeys(candidate)
    return others.any { it.intersect(keys).isNotEmpty() }
}

// ---------------------------------------------------------------------
// Acoes do runtime
// ---------------------------------------------------------------------

internal fun PlayerScreenRuntime.multiviewCapacityMeasured(
    refresh: Boolean = false,
): MultiviewCapacity {
    // Sem refresh, devolve a ultima medida (a barra/overlay nao re-mede a
    // cada recomposicao). Com refresh (abrir o painel, adicionar janela),
    // mede de novo: o link do Wi-Fi pode ter mudado durante a sessao e o
    // teto novo vale p/ janela NOVA — janela ja aberta nunca e derrubada.
    if (!refresh) multiviewCapacityCache?.let { return it }
    val diagnostics = runCatching { readDeviceDiagnostics() }.getOrNull()
    val capacity = if (diagnostics != null) {
        multiviewCapacity(diagnostics)
    } else {
        MultiviewCapacity(maxWindows = 2, weakNetwork = false, lowFreeRam = false)
    }
    val changed = capacity != multiviewCapacityCache
    multiviewCapacityCache = capacity
    if (!changed) return capacity
    // So medidas agregadas do aparelho; nenhum identificador, URL ou conta.
    InAppLogger.info(
        "Player/Multiview",
        "capacity maxWindows=${capacity.maxWindows} weakNetwork=${capacity.weakNetwork} " +
            "lowFreeRam=${capacity.lowFreeRam} ramTotalMb=${diagnostics?.ramTotalMb} " +
            "ramFreeMb=${diagnostics?.ramFreeMb} thermal=${diagnostics?.thermal} " +
            "network=${diagnostics?.networkKind} linkMbps=${diagnostics?.networkLinkMbps} " +
            "hevc=${diagnostics?.videoCodec(DiagVideoCodec.HEVC)?.state}/" +
            "${diagnostics?.videoCodec(DiagVideoCodec.HEVC)?.maxLines} " +
            "h264=${diagnostics?.videoCodec(DiagVideoCodec.H264)?.state}/" +
            "${diagnostics?.videoCodec(DiagVideoCodec.H264)?.maxLines}",
    )
    return capacity
}

/**
 * Entrada pelo player ao vivo: abre o painel de canais em modo grade.
 * Com [replaceWindowId], a selecao troca o canal daquela janela em vez
 * de adicionar outra (vale mesmo na grade cheia).
 */
internal fun PlayerScreenRuntime.openMultiviewPicker(replaceWindowId: String? = null) {
    if (!isLiveTvPlayback) return
    val capacity = multiviewCapacityMeasured(refresh = true)
    if (replaceWindowId == null &&
        !multiviewCanAddWindow(multiviewWindows.size + 1, capacity.maxWindows)
    ) {
        scope.launch {
            NuvioToastController.show(getString(Res.string.live_tv_multiview_limit_reached))
        }
        InAppLogger.info(
            "Player/Multiview",
            "picker blocked at limit windows=${multiviewWindows.size + 1} max=${capacity.maxWindows}",
        )
        return
    }
    multiviewPickingChannel = true
    multiviewReplacingWindowId = replaceWindowId
    showLiveChannelsPanel = true
    controlsVisible = true
    InAppLogger.info(
        "Player/Multiview",
        "picker opened windows=${multiviewWindows.size + 1} max=${capacity.maxWindows} " +
            "replace=$replaceWindowId",
    )
}

/**
 * Selecao no painel de canais: em modo grade adiciona janela; fora dele
 * troca o canal principal como sempre (e tira da grade a janela do canal
 * que virou principal, p/ nao tocar o mesmo canal duas vezes).
 */
internal fun PlayerScreenRuntime.onLiveChannelSelectedFromPanel(channel: LiveTvChannel) {
    if (multiviewPickingChannel) {
        multiviewPickingChannel = false
        showLiveChannelsPanel = false
        val replaceWindowId = multiviewReplacingWindowId
        multiviewReplacingWindowId = null
        addMultiviewChannel(channel, replaceWindowId)
        return
    }
    multiviewWindows
        .firstOrNull { multiviewIsSameChannel(channel, listOf(multiviewChannelIdentityKeys(it.channel))) }
        ?.let { closeMultiviewWindow(it.id) }
    switchToLiveChannel(channel)
}

internal fun PlayerScreenRuntime.addMultiviewChannel(
    channel: LiveTvChannel,
    replaceWindowId: String? = null,
) {
    val capacity = multiviewCapacityMeasured(refresh = true)
    // Mesmo canal do principal ou de outra janela nao entra de novo, nem
    // por copia de outra fonte (id diferente, mesmo nome/URL/copia).
    val mainKeys = multiviewMainIdentityKeys(activeVideoId, activeStreamTitle, activeSourceUrl)
    val otherWindowKeys = multiviewWindows
        .filter { it.id != replaceWindowId }
        .map { multiviewChannelIdentityKeys(it.channel) }
    if (multiviewIsSameChannel(channel, listOf(mainKeys) + otherWindowKeys)) {
        scope.launch {
            NuvioToastController.show(getString(Res.string.live_tv_multiview_already_in_grid))
        }
        InAppLogger.info(
            "Player/Multiview",
            "add skipped duplicate channel=${channel.id} name=${channel.name} " +
                "mainId=$activeVideoId mainName=$activeStreamTitle replace=$replaceWindowId",
        )
        return
    }
    if (replaceWindowId == null &&
        !multiviewCanAddWindow(multiviewWindows.size + 1, capacity.maxWindows)
    ) {
        scope.launch {
            NuvioToastController.show(getString(Res.string.live_tv_multiview_limit_reached))
        }
        InAppLogger.info(
            "Player/Multiview",
            "add blocked at limit windows=${multiviewWindows.size + 1} max=${capacity.maxWindows}",
        )
        return
    }
    scope.launch {
        // Mesmo caminho de resolucao do canal principal: addon, playlist
        // e Stalker resolvem pelo repositorio, com DRM registrado.
        var playable = runCatching { LiveTvRepository.prepareForPlayback(channel) }
            .getOrDefault(channel)
        // Resolucao que devolve a mesma URL do principal (copia do mesmo
        // canal por outra fonte) nao vira janela: tenta as copias reserva
        // do canal escolhido e, sem copia diferente, avisa em vez de
        // mostrar o principal duas vezes.
        if (playable.streamUrl.isNotBlank() && playable.streamUrl == activeSourceUrl) {
            val alternate = channel.alternates.firstOrNull { it.streamUrl != activeSourceUrl }
            val alternatePlayable = alternate?.let { copy ->
                runCatching { LiveTvRepository.prepareForPlayback(copy) }.getOrDefault(copy)
            }
            if (alternatePlayable == null || alternatePlayable.streamUrl == activeSourceUrl) {
                InAppLogger.error(
                    "Player/Multiview",
                    "window blocked same stream as main channel=${channel.id} name=${channel.name} " +
                        "mainId=$activeVideoId url=${InAppLogger.redactUrl(playable.streamUrl)}",
                )
                NuvioToastController.show(getString(Res.string.live_tv_multiview_already_in_grid))
                return@launch
            }
            playable = alternatePlayable
        }
        // Janela secundaria e ExoPlayer forcado: protocolo que so o
        // libmpv abre (rtmp/udp/mms) ou placeholder nao resolvido nao
        // entra na grade — erro honesto nomeando o protocolo.
        val blockedProtocol = unsupportedStreamProtocol(playable.streamUrl)
            ?: streamScheme(playable.streamUrl)?.takeIf { streamRequiresLibmpv(playable.streamUrl) }
        if (blockedProtocol != null) {
            InAppLogger.error(
                "Player/Multiview",
                "window blocked protocol=$blockedProtocol channel=${channel.id} host=redacted",
            )
            NuvioToastController.show(
                getString(Res.string.player_error_unsupported_protocol, blockedProtocol),
            )
            return@launch
        }
        val window = MultiviewWindowState(channel = channel, playable = playable)
        // A resolucao acima e assincrona: enquanto ela rodava, outra
        // selecao pode ter enchido a grade, a janela alvo da troca pode
        // ter fechado e o teto medido pode ter mudado (Wi-Fi). A trava
        // que vale e esta, na hora de inserir — a de antes do launch so
        // evita abrir o painel/resolver a toa. Era aqui que vazava: a
        // guarda antiga era `size + 1 > max` (size nao conta o
        // principal), entao com teto 2 a 3a janela entrava.
        val freshCapacity = multiviewCapacityMeasured(refresh = true)
        if (replaceWindowId != null) {
            if (multiviewWindows.none { it.id == replaceWindowId }) {
                // Alvo da troca fechou durante a resolucao: trocar nao
                // vira adicionar.
                InAppLogger.info(
                    "Player/Multiview",
                    "swap dropped target gone channel=${channel.id} replace=$replaceWindowId",
                )
                return@launch
            }
            // Troca so a janela alvo, na mesma posicao: principal e foco
            // nao mexem, o video da janela passa a ser o do canal novo.
            // Substituir nunca soma, entao o teto nao barra a troca —
            // nem se ele caiu abaixo do total ja aberto.
            multiviewWindows = multiviewWindows.map {
                if (it.id == replaceWindowId) window else it
            }
            multiviewControllers.remove(replaceWindowId)
        } else {
            val currentKeys = multiviewWindows.map { multiviewChannelIdentityKeys(it.channel) }
            if (multiviewIsSameChannel(channel, currentKeys)) {
                NuvioToastController.show(getString(Res.string.live_tv_multiview_already_in_grid))
                InAppLogger.info(
                    "Player/Multiview",
                    "add skipped duplicate at insert channel=${channel.id} name=${channel.name}",
                )
                return@launch
            }
            if (!multiviewCanAddWindow(multiviewWindows.size + 1, freshCapacity.maxWindows)) {
                NuvioToastController.show(getString(Res.string.live_tv_multiview_limit_reached))
                InAppLogger.info(
                    "Player/Multiview",
                    "add blocked at limit on insert windows=${multiviewWindows.size + 1} " +
                        "max=${freshCapacity.maxWindows}",
                )
                return@launch
            }
            multiviewWindows = multiviewWindows + window
        }
        controlsVisible = true
        InAppLogger.info(
            "Player/Multiview",
            "window added channel=${channel.id} name=${channel.name} " +
                "addon=${channel.isAddonChannel} alternates=${channel.alternates.size} " +
                "windows=${multiviewWindows.size + 1} max=${freshCapacity.maxWindows} " +
                "replace=$replaceWindowId mainId=$activeVideoId " +
                "url=${InAppLogger.redactUrl(playable.streamUrl)} " +
                "headers=${InAppLogger.headerKeys(playable.headers)}",
        )
    }
}

internal fun PlayerScreenRuntime.closeMultiviewWindow(channelId: String) {
    val index = multiviewWindows.indexOfFirst { it.id == channelId }
    if (index < 0) return
    multiviewWindows = multiviewWindows.filterNot { it.id == channelId }
    multiviewControllers.remove(channelId)
    if (multiviewReplacingWindowId == channelId) multiviewReplacingWindowId = null
    // Foco apontava p/ janela removida ou depois dela: recua p/ principal
    // ou mantem o indice (que agora e a proxima janela).
    if (multiviewFocusedIndex == index + 1) {
        multiviewFocusedIndex = 0
    } else if (multiviewFocusedIndex > index + 1) {
        multiviewFocusedIndex -= 1
    }
    InAppLogger.info(
        "Player/Multiview",
        "window closed channel=$channelId windows=${multiviewWindows.size + 1} " +
            "focused=$multiviewFocusedIndex",
    )
    if (multiviewWindows.isEmpty()) {
        exitMultiview()
    } else {
        applyMultiviewVolumes()
    }
}

/** Sai da grade: principal volta a tela cheia sem reiniciar. */
internal fun PlayerScreenRuntime.exitMultiview() {
    if (multiviewWindows.isEmpty() && multiviewFocusedIndex == 0 && !multiviewPickingChannel) {
        return
    }
    multiviewWindows = emptyList()
    multiviewControllers.clear()
    multiviewFocusedIndex = 0
    multiviewPickingChannel = false
    multiviewReplacingWindowId = null
    restoreMultiviewMainVolume()
    controlsVisible = true
    InAppLogger.info("Player/Multiview", "exited, main back to fullscreen")
}

/** Tocar numa janela troca o audio (e o foco visual) p/ ela. */
internal fun PlayerScreenRuntime.focusMultiviewWindow(index: Int) {
    if (index == multiviewFocusedIndex) return
    if (index < 0 || index > multiviewWindows.size) return
    if (multiviewFocusedIndex == 0 && multiviewMainSavedVolume == null) {
        multiviewMainSavedVolume = playerController?.currentPlayerVolume()?.fraction
            ?.takeIf { it > 0.001f } ?: 1f
    }
    multiviewFocusedIndex = index
    controlsActivityTick += 1
    applyMultiviewVolumes()
    InAppLogger.info("Player/Multiview", "audio focus window=$index")
}

internal fun PlayerScreenRuntime.applyMultiviewVolumes() {
    val mainLevel = multiviewMainSavedVolume ?: 1f
    playerController?.setPlayerVolume(
        multiviewVolumeFor(0, multiviewFocusedIndex, mainLevel),
    )
    // setMuted do ExoPlayer e no-op no controller atual; volume 0 e o
    // caminho que funciona nos dois motores. setMuted fica como reforco
    // p/ libmpv.
    playerController?.setMuted(multiviewFocusedIndex != 0)
    multiviewWindows.forEachIndexed { index, window ->
        val controller = multiviewControllers[window.id] ?: return@forEachIndexed
        controller.setPlayerVolume(
            multiviewVolumeFor(index + 1, multiviewFocusedIndex, 1f),
        )
        controller.setMuted(multiviewFocusedIndex != index + 1)
    }
}

private fun PlayerScreenRuntime.restoreMultiviewMainVolume() {
    val level = multiviewMainSavedVolume ?: return
    multiviewMainSavedVolume = null
    playerController?.setPlayerVolume(level)
    playerController?.setMuted(false)
}

/** Erro numa janela: tenta a proxima copia reserva; sem copia, marca. */
internal fun PlayerScreenRuntime.onMultiviewWindowError(channelId: String, message: String?) {
    if (message == null) return
    val window = multiviewWindows.firstOrNull { it.id == channelId } ?: return
    if (window.failed) return
    val next = multiviewNextAlternate(window)
    InAppLogger.warn(
        "Player/Multiview",
        "window error channel=$channelId failover=${next?.id} " +
            "url=${InAppLogger.redactUrl(window.playable.streamUrl)} error=$message",
    )
    if (next == null) {
        multiviewWindows = multiviewWindows.map {
            if (it.id == channelId) it.copy(failed = true) else it
        }
        return
    }
    scope.launch {
        val playable = runCatching { LiveTvRepository.prepareForPlayback(next) }
            .getOrDefault(next)
        multiviewWindows = multiviewWindows.map {
            if (it.id == channelId) {
                it.copy(
                    playable = playable,
                    triedIds = it.triedIds + next.id,
                    failed = false,
                )
            } else {
                it
            }
        }
        InAppLogger.info(
            "Player/Multiview",
            "window failover channel=$channelId copy=${next.id} " +
                "url=${InAppLogger.redactUrl(playable.streamUrl)}",
        )
    }
}

// ---------------------------------------------------------------------
// UI da grade (janelas secundarias + barra)
// ---------------------------------------------------------------------

@Composable
internal fun PlayerScreenRuntime.MultiviewOverlay(modifier: Modifier = Modifier) {
    val windows = multiviewWindows
    if (windows.isEmpty()) return
    val capacity = remember { multiviewCapacityMeasured() }
    val total = windows.size + 1
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val landscape = maxWidth >= maxHeight
        val rects = multiviewRects(total, landscape)
        val maxHeightPx = multiviewSecondaryMaxHeightPx(total, capacity)

        // Toque no principal quando o audio esta noutra janela: devolve
        // o audio. Com o audio no principal, sem camada (gestos normais).
        if (multiviewFocusedIndex != 0) {
            val main = rects[0]
            Box(
                modifier = Modifier
                    .offset(x = maxWidth * main.x, y = maxHeight * main.y)
                    .size(width = maxWidth * main.width, height = maxHeight * main.height)
                    .clickable { focusMultiviewWindow(0) },
            )
        }

        windows.forEachIndexed { index, window ->
            val rect = rects[index + 1]
            key(window.id, window.playable.id, window.playable.streamUrl) {
                MultiviewSecondaryTile(
                    window = window,
                    focused = multiviewFocusedIndex == index + 1,
                    maxVideoHeightPx = maxHeightPx,
                    onTap = { focusMultiviewWindow(index + 1) },
                    onClose = { closeMultiviewWindow(window.id) },
                    onControllerReady = { controller ->
                        multiviewControllers[window.id] = controller
                        applyMultiviewVolumes()
                    },
                    onError = { message -> onMultiviewWindowError(window.id, message) },
                    modifier = Modifier
                        .offset(x = maxWidth * rect.x, y = maxHeight * rect.y)
                        .size(width = maxWidth * rect.width, height = maxHeight * rect.height),
                )
            }
        }

        MultiviewBar(
            totalWindows = total,
            maxWindows = capacity.maxWindows,
            onAddChannel = { openMultiviewPicker() },
            onSwapChannel = {
                val target = windows.getOrNull(multiviewFocusedIndex - 1) ?: windows.firstOrNull()
                target?.let { openMultiviewPicker(replaceWindowId = it.id) }
            },
            onExit = { exitMultiview() },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp),
        )
    }
}

@Composable
private fun MultiviewSecondaryTile(
    window: MultiviewWindowState,
    focused: Boolean,
    maxVideoHeightPx: Int,
    onTap: () -> Unit,
    onClose: () -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onError: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isLoading by remember(window.playable.streamUrl) { mutableStateOf(true) }
    Box(
        modifier = modifier
            .background(Color.Black)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.White.copy(alpha = 0.25f)
                },
            )
            .clickable(onClick = onTap),
    ) {
        if (!window.failed) {
            key(window.playable.id, window.playable.streamUrl) {
                PlatformPlayerSurface(
                    sourceUrl = window.playable.streamUrl,
                    sourceHeaders = window.playable.headers,
                    streamType = window.playable.streamType,
                    modifier = Modifier.fillMaxSize(),
                    playWhenReady = true,
                    resizeMode = PlayerResizeMode.Fit,
                    liveStream = true,
                    maxVideoHeightPx = maxVideoHeightPx,
                    startMuted = true,
                    secondaryWindow = true,
                    onControllerReady = onControllerReady,
                    onSnapshot = { snapshot ->
                        isLoading = snapshot.isLoading && !snapshot.isPlaying
                    },
                    onError = onError,
                )
            }
        }
        if (window.failed) {
            Text(
                text = stringResource(Res.string.live_tv_multiview_window_failed),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
            )
        } else if (isLoading) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp),
            )
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (focused) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                contentDescription = if (focused) {
                    stringResource(Res.string.live_tv_multiview_audio_here)
                } else {
                    stringResource(Res.string.live_tv_multiview_tap_for_audio)
                },
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = window.channel.name,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(36.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(Res.string.live_tv_multiview_close_window),
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun MultiviewBar(
    totalWindows: Int,
    maxWindows: Int,
    onAddChannel: () -> Unit,
    onSwapChannel: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Sem aviso fixo de teto sobre o video: o limite so aparece em
        // toast curto ao tentar passar dele (o Adicionar continua
        // visivel na grade cheia justamente p/ essa tentativa avisar,
        // em vez de o botao sumir sem explicacao).
        MultiviewBarButton(
            icon = Icons.Rounded.Add,
            label = stringResource(Res.string.live_tv_multiview_add_channel),
            onClick = onAddChannel,
        )
        if (totalWindows >= maxWindows) {
            // Grade cheia: trocar o canal da janela em vez de fechar e
            // reabrir a grade inteira.
            MultiviewBarButton(
                icon = Icons.Rounded.SwapHoriz,
                label = stringResource(Res.string.live_tv_multiview_swap_channel),
                onClick = onSwapChannel,
            )
        }
        MultiviewBarButton(
            icon = Icons.Rounded.FullscreenExit,
            label = stringResource(Res.string.live_tv_multiview_exit),
            onClick = onExit,
        )
    }
}

@Composable
private fun MultiviewBarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
