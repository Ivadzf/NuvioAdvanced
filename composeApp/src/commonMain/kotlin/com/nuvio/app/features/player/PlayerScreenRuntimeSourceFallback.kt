package com.nuvio.app.features.player

import com.nuvio.app.features.streams.ConnectionSpeedStore
import com.nuvio.app.features.streams.SmartStreamRanking
import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import com.nuvio.app.features.streams.autoPlayRulesActive
import com.nuvio.app.features.streams.currentSmartDeviceProfile
import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.playback.unsupportedStreamProtocol
import com.nuvio.app.features.streams.SmartAudioKind
import com.nuvio.app.features.streams.SmartStreamQuality
import com.nuvio.app.features.streams.StreamCompatibility
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamVisibility
import com.nuvio.app.features.streams.compatibility
import com.nuvio.app.features.streams.smartRuntimeSeconds
import com.nuvio.app.features.usenet.UsenetPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_failover_switched
import nuvio.composeapp.generated.resources.player_source_fallback_audio_dropped
import nuvio.composeapp.generated.resources.player_source_fallback_exhausted
import nuvio.composeapp.generated.resources.player_source_fallback_switched
import nuvio.composeapp.generated.resources.player_next_source_none
import nuvio.composeapp.generated.resources.player_next_source_switched
import nuvio.composeapp.generated.resources.player_source_fallback_switched_codec
import nuvio.composeapp.generated.resources.smart_streams_only_hidden_playing
import org.jetbrains.compose.resources.getString

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

private val log = Logger.withTag("PlayerSourceFallback")

/**
 * Plays [stream] at [url] in place of the current source. Before playback has started the
 * pending resume position is kept, otherwise playback continues from the current position.
 */
internal fun PlayerScreenRuntime.playReplacementSource(
    stream: StreamItem,
    url: String,
    videoId: String,
    keepExternalAudio: Boolean = false,
) {
    saveDirectStreamForReuse(stream, url, videoId, activeSeasonNumber, activeEpisodeNumber)
    if (activeSourceUrl == autoSelectedSourceUrl) autoSelectedSourceUrl = url
    // Mantem a posicao: a do snapshot quando ja tocou, senao a retomada pendente.
    // SportsHub 10134: ao vivo/highlights recomeca do zero, replay mantem.
    val sportsPositionMs = sourceSwitchPositionMs(stream)
    val positionMs = if (sportsSession != null) {
        sportsPositionMs ?: 0L
    } else {
        maxOf(playbackSnapshot.positionMs, if (initialLoadCompleted) 0L else activeInitialPositionMs)
    }
    activeSportsChannelId = null
    if (positionMs > 0L) {
        activeInitialPositionMs = positionMs
        activeInitialProgressFraction = null
    }
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    // A fonte nova e direta: estado de torrent da anterior nao pode ficar
    // mandando na superficie (senao o player segue no URL local do P2P).
    activeTorrentInfoHash = null
    activeTorrentFileIdx = null
    activeTorrentFilename = null
    activeTorrentTrackers = emptyList()
    p2pResolvedSourceUrl = null
    // KE #9: a substituta com áudio separado próprio usa o dela; sem ele,
    // mantém o áudio externo anterior quando quem chamou pediu pra manter.
    if (stream.externalAudioUrl != null) {
        applyStreamExternalAudio(stream)
    } else if (!keepExternalAudio) {
        activeSourceAudioUrl = null
        activeAudioStreamLabel = null
        sourceFallbackKeptExternalAudioForUrl = null
    }
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = stream.playerSourceIdentityKey() ?: activeSourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    showSourcesPanel = false
    controlsVisible = true
}

/** Shows [message] as the playback error unless the next matching source is tried instead. */
internal fun PlayerScreenRuntime.showErrorUnlessSourceFallback(message: String?) {
    if (tryLiveChannelFailoverAfterError(message)) return
    if (tryNextUsenetReleaseAfterError(message)) return
    // SportsHub 10134: fonte do jogo troca pra outra casada (canal/addon).
    if (trySportsFallbackAfterError(message)) return
    if (tryFallbackToNextSourceAfterError(message)) return
    errorMessage = message
    controlsVisible = !playerControlsLocked
}

/**
 * Failover de canal ao vivo (duplicados agrupados, ideia das forks
 * IPTV GPL-3.0): erro de reproducao troca pra proxima copia reserva
 * do mesmo canal, sem sair do player. Buffering comum nao chega aqui
 * (nao e erro). Cada copia tenta uma vez por sessao de play;
 * esgotadas, o erro normal aparece.
 */
internal fun PlayerScreenRuntime.tryLiveChannelFailoverAfterError(message: String?): Boolean {
    if (!isLiveTvPlayback) return false
    if (liveFailoverJob?.isActive == true) return true
    val next = liveAlternateChannels.firstOrNull { it.id !in liveFailoverTriedIds }
        ?: return false
    liveFailoverTriedIds += next.id
    liveAlternateChannels = liveAlternateChannels.filterNot { it.id == next.id }
    errorMessage = null
    liveFailoverJob = scope.launch {
        NuvioToastController.show(getString(Res.string.live_tv_failover_switched))
    }
    log.i { "Live channel failed, failing over to backup copy id=${next.id}" }
    switchToLiveChannel(next, resetFailover = false)
    return true
}

/**
 * When the engine gave up on the Usenet release playing now, plays the next release of its
 * automatic Usenet fallback, from the current position. It applies to releases the user picked
 * too, and only while Automatic Usenet fallback is on.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryNextUsenetReleaseAfterError(message: String?): Boolean {
    if (usenetFallbackJob?.isActive == true) return true
    val failedUrl = activeSourceUrl
    if (!UsenetPlayback.failedForGood(failedUrl)) return false
    val session = usenetFallbackSession?.takeIf { it.ownsPlayback(failedUrl) }
        ?: UsenetPlayback.takeFallback(failedUrl)?.also { usenetFallbackSession = it }
        ?: return false
    if (!session.canFallbackFrom(failedUrl)) return false
    val videoId = activeVideoId ?: return false
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    session.playbackFailed()
    errorMessage = null

    usenetFallbackJob = scope.launch {
        val next = session.resolveNext { candidate, attempt ->
            NuvioToastController.show(UsenetPlayback.nextReleaseMessage(attempt, session.lastFailureReason))
            UsenetPlayback.prepare(candidate, season, episode)
        }
        // The user switched source or left meanwhile; that choice wins.
        if (activeSourceUrl != failedUrl || usenetFallbackSession !== session) return@launch
        val url = next?.playableDirectUrl
        if (next == null || url.isNullOrBlank()) {
            errorMessage = UsenetPlayback.exhaustedMessage(session, otherwise = message)
            controlsVisible = !playerControlsLocked
            return@launch
        }
        log.i { "Usenet release failed, falling back to the next release from ${next.addonName}" }
        playReplacementSource(next, url, videoId)
    }
    return true
}

/** Por que a fonte VOD falhou: morta (rede/protocolo/conteudo) ou formato que o aparelho nao roda. */
internal enum class SourceFallbackErrorKind { DEAD_SOURCE, DEVICE_CODEC }

/**
 * Classifica o erro duro de reproducao. Codec do aparelho so com prova:
 * selo "Nao roda aqui" da fonte ou marcador de decoder/formato na mensagem
 * do motor (codigo do ExoPlayer ou texto localizado do mpv). O resto —
 * HTTP, rede, protocolo, conteudo invalido, timeout de abertura — e fonte
 * morta. Buffering nunca chega aqui: nao e erro e segue so com aceite.
 */
internal fun classifySourceFallbackError(
    message: String?,
    failedStream: StreamItem?,
): SourceFallbackErrorKind {
    if (failedStream?.compatibility() == StreamCompatibility.WONT_PLAY) {
        return SourceFallbackErrorKind.DEVICE_CODEC
    }
    val text = message.orEmpty().lowercase()
    val deviceMarkers = listOf(
        "error_code_decoder",
        "decoding_format_unsupported",
        "decoding_format_exceeds_capabilities",
        "decoderinitialization",
        "decoder init",
        "no decoder",
        "format your device may not support",
        "formato que seu dispositivo pode não suportar",
        "formato que o teu dispositivo pode não suportar",
    )
    return if (deviceMarkers.any { it in text }) {
        SourceFallbackErrorKind.DEVICE_CODEC
    } else {
        SourceFallbackErrorKind.DEAD_SOURCE
    }
}

/** Erro pro log sem URL/token: so o texto do motor, cortado. */
private fun redactFallbackError(message: String?): String =
    message.orEmpty()
        .replace(Regex("""https?://\S+"""), "[url]")
        .replace(Regex("""\b(token|apikey|api_key|key)=\S+""", RegexOption.IGNORE_CASE), "$1=[redacted]")
        .take(160)

private fun StreamItem.fallbackLabel(): String =
    listOf(addonName, streamLabel).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        .ifBlank { "Stream" }

/**
 * Miudezas do Origin (lote 5): botao "Proxima fonte" — pula pra proxima
 * fonte da lista sem abrir a lista, na mesma ordenacao/filtros do
 * fallback (Smart Source, grupo de audio da atual na frente, escondidas
 * so sem visivel). Nao depende do fallback automatico estar ligado nem
 * queima o teto dele; a fonte pulada entra nas tentadas da sessao, entao
 * apertar de novo anda pra seguinte e o fallback nao volta pra pulada.
 * Acabando as candidatas, o ciclo recomeca (menos a atual). Aviso em
 * toast nomeia a fonte que entrou; sem nenhuma outra, avisa e fica.
 */
internal fun PlayerScreenRuntime.switchToNextSourceManually() {
    if (sourceFallbackJob?.isActive == true) return
    if (isLiveTvPlayback || parentMetaType.equals("live", ignoreCase = true)) return
    if (isPartyControlLocked) return
    val currentUrl = activeSourceUrl
    if (currentUrl.isBlank()) return
    val videoId = activeVideoId ?: return
    val currentStream = activeStream
    val currentKey = currentStream?.playerSourceIdentityKey()
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    val smartRuntime = smartRuntimeSeconds(contentType ?: parentMetaType, parentMetaId, videoId, season, episode)

    sourceFallbackJob = scope.launch {
        var swapped = false
        var cycleReset = false
        try {
            var polls = 0
            var loadingStarted = false
            while (true) {
                if (activeSourceUrl != currentUrl || activeVideoId != videoId) return@launch
                val known = sourceStreamsState.groups.flatMap { it.streams }
                var next = nextDeadSourceFallbackCandidate(
                    streams = known,
                    triedKeys = sourceFallbackTriedKeys + listOfNotNull(currentKey),
                    failedUrls = setOf(currentUrl),
                    failedAddonId = activeProviderAddonId,
                    failedInfoHash = currentStream?.p2pInfoHash ?: currentStreamInfoHash,
                    failedStream = currentStream,
                    runtimeSeconds = smartRuntime,
                )
                if (next == null) {
                    if (!loadingStarted) {
                        loadingStarted = true
                        PlayerStreamsRepository.loadSources(
                            type = contentType ?: parentMetaType,
                            parentMetaId = parentMetaId,
                            videoId = videoId,
                            season = season,
                            episode = episode,
                        )
                    }
                    val state = PlayerStreamsRepository.sourceState.value
                    next = nextDeadSourceFallbackCandidate(
                        streams = state.groups.flatMap { it.streams },
                        triedKeys = sourceFallbackTriedKeys + listOfNotNull(currentKey),
                        failedUrls = setOf(currentUrl),
                        failedAddonId = activeProviderAddonId,
                        failedInfoHash = currentStream?.p2pInfoHash ?: currentStreamInfoHash,
                        failedStream = currentStream,
                        runtimeSeconds = smartRuntime,
                    )
                    if (next == null) {
                        val searchDone = state.emptyStateReason != null ||
                            (!state.isAnyLoading && state.groups.isNotEmpty())
                        if (!searchDone && polls < SOURCE_FALLBACK_POLL_COUNT) {
                            delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                            polls++
                            continue
                        }
                        // Ciclo completo: recomeca das ja puladas, menos a atual.
                        if (!cycleReset && sourceFallbackTriedKeys.isNotEmpty()) {
                            cycleReset = true
                            sourceFallbackTriedKeys.clear()
                            polls = 0
                            continue
                        }
                        break
                    }
                }
                next.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
                val playable = if (next.needsUsenetPreparation) {
                    try {
                        UsenetPlayback.prepare(next, season, episode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)) {
                        is DirectDebridPlayableResult.Success -> resolved.stream
                        else -> null
                    }
                }
                val url = playable?.playableDirectUrl
                if (playable == null || url.isNullOrBlank() || url == currentUrl) {
                    InAppLogger.warn(
                        "Player/NextSource",
                        "candidate has no playable link addon=${next.addonName}",
                    )
                    continue
                }
                if (activeSourceUrl != currentUrl || activeVideoId != videoId) return@launch
                currentKey?.let(sourceFallbackTriedKeys::add)
                val keepAudio = activeSourceAudioUrl != null
                InAppLogger.info(
                    "Player/NextSource",
                    "manual next source to=${playable.fallbackLabel()} keepExternalAudio=$keepAudio",
                )
                playReplacementSource(playable, url, videoId, keepExternalAudio = keepAudio)
                if (activeSourceAudioUrl != null) sourceFallbackKeptExternalAudioForUrl = url
                swapped = true
                val switchedMessage = getString(
                    Res.string.player_next_source_switched,
                    playable.fallbackLabel(),
                )
                val toastMessage = if (
                    StreamVisibility.isHidden(next, SmartStreamSettingsRepository.state.value)
                ) {
                    switchedMessage + " " + getString(Res.string.smart_streams_only_hidden_playing)
                } else {
                    switchedMessage
                }
                NuvioToastController.show(toastMessage)
                return@launch
            }
        } finally {
            PlayerStreamsRepository.stopSourcesLoading()
        }
        if (!swapped && activeSourceUrl == currentUrl && activeVideoId == videoId) {
            NuvioToastController.show(getString(Res.string.player_next_source_none))
        }
    }
}

/**
 * Frente 1 (2026-12-24, go do Davi): fonte VOD que falha com erro duro —
 * ao abrir ou no meio — troca sozinha pra proxima melhor fonte ja
 * conhecida, na ordenacao do Smart Source (audio primeiro, qualidade
 * dentro), mantendo a posicao e avisando em toast o que trocou e por que.
 * Vale pra fonte escolhida na mao e pra automatica. Cada fonte tenta uma
 * vez por sessao de reproducao do titulo/episodio, ate o teto configurado
 * de fontes seguintes; esgotou, cai na tela de erro atual.
 *
 * Erro de codec do aparelho nao finge fonte morta: quem chama tenta antes
 * o outro motor (mpv decodifica por software o que o Exo nao tem decoder);
 * se chegar aqui, pula direto pra fonte compativel (selo "Nao roda aqui"
 * fora dos candidatos) e o toast diz que o aparelho nao roda o formato.
 *
 * Nao entra: TV ao vivo (failover proprio), membro de party sem controle,
 * fonte externa. O aviso de buffering nao muda: travamento sem erro
 * continua so oferecendo troca, nunca trocando sem aceite.
 *
 * [startupTimeout] e o relogio de abertura (Origin PR#652): fonte pendurada
 * carregando, sem erro duro e sem primeiro frame, troca depois do tempo
 * configurado (0 = desligado), com contagem e cancelar na tela. Vale pra
 * fonte manual e automatica; a falhada entra nas tentadas da sessao e nao
 * volta como candidata. Quem chama garante que nao esta tocando.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryFallbackToNextSourceAfterError(
    message: String?,
    startupTimeout: Boolean = false,
): Boolean {
    if (sourceFallbackJob?.isActive == true) return true
    val settings = playerSettingsUiState
    if (!settings.streamAutoPlayFallbackActive) return false
    if (isLiveTvPlayback || parentMetaType.equals("live", ignoreCase = true)) return false
    if (isPartyControlLocked) return false
    val failedUrl = activeSourceUrl
    if (failedUrl.isBlank()) return false
    if (sourceFallbackAttempts >= settings.streamAutoPlayFallbackMaxSources) return false
    val videoId = activeVideoId ?: return false

    val failedStream = activeStream
    val kind = classifySourceFallbackError(message, failedStream)
    val failedLabel = failedStream?.fallbackLabel() ?: activeProviderName ?: activeStreamTitle ?: "Stream"
    val positionMs = maxOf(playbackSnapshot.positionMs, activeInitialPositionMs).coerceAtLeast(0L)

    // Audio de outra fonte mantido na troca anterior e a fonte falhou de
    // novo: o suspeito passa a ser o audio. Tira ele e tenta a mesma fonte
    // uma vez, em vez de queimar as fontes de video restantes.
    if (activeSourceAudioUrl != null && sourceFallbackKeptExternalAudioForUrl == failedUrl) {
        sourceFallbackKeptExternalAudioForUrl = null
        activeInitialPositionMs = positionMs
        activeInitialProgressFraction = null
        activeSourceAudioUrl = null
        activeAudioStreamLabel = null
        errorMessage = null
        InAppLogger.warn(
            "Player/SourceFallback",
            "kept external audio failed again, dropping it and retrying same source " +
                "addon=${activeProviderName.orEmpty()} positionMs=$positionMs",
        )
        scope.launch {
            NuvioToastController.show(getString(Res.string.player_source_fallback_audio_dropped))
        }
        return true
    }

    failedStream?.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
    // Sem chave de identidade (fonte sem stream), a URL morta nao volta como candidata.
    val failedUrls = mutableSetOf(failedUrl)
    val failedInfoHash = failedStream?.p2pInfoHash ?: currentStreamInfoHash
    val failedAddonId = activeProviderAddonId
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    val smartRuntime = smartRuntimeSeconds(contentType ?: parentMetaType, parentMetaId, videoId, season, episode)
    errorMessage = null

    sourceFallbackJob = scope.launch {
        var swapped = false
        try {
            // Ja conhecida primeiro: se a busca da tela de fontes ja trouxe
            // candidato, troca sem esperar busca nova. Sem candidato
            // conhecido, entra na busca compartilhada e espera ela andar.
            var polls = 0
            var loadingStarted = false
            while (sourceFallbackAttempts < playerSettingsUiState.streamAutoPlayFallbackMaxSources) {
                // O usuario trocou de fonte/episodio ou saiu: a escolha dele vence.
                if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
                val known = sourceStreamsState.groups.flatMap { it.streams }
                var next = nextDeadSourceFallbackCandidate(
                    streams = known,
                    triedKeys = sourceFallbackTriedKeys,
                    failedUrls = failedUrls,
                    failedAddonId = failedAddonId,
                    failedInfoHash = failedInfoHash,
                    failedStream = failedStream,
                    runtimeSeconds = smartRuntime,
                )
                if (next == null) {
                    if (!loadingStarted) {
                        loadingStarted = true
                        PlayerStreamsRepository.loadSources(
                            type = contentType ?: parentMetaType,
                            parentMetaId = parentMetaId,
                            videoId = videoId,
                            season = season,
                            episode = episode,
                        )
                    }
                    val state = PlayerStreamsRepository.sourceState.value
                    next = nextDeadSourceFallbackCandidate(
                        streams = state.groups.flatMap { it.streams },
                        triedKeys = sourceFallbackTriedKeys,
                        failedUrls = failedUrls,
                        failedAddonId = failedAddonId,
                        failedInfoHash = failedInfoHash,
                        failedStream = failedStream,
                        runtimeSeconds = smartRuntime,
                    )
                    if (next == null) {
                        val searchDone = state.emptyStateReason != null ||
                            (!state.isAnyLoading && state.groups.isNotEmpty())
                        if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                        delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                        polls++
                        continue
                    }
                }
                next.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
                next.playableDirectUrl?.let(failedUrls::add)
                sourceFallbackAttempts++

                val playable = if (next.needsUsenetPreparation) {
                    try {
                        UsenetPlayback.prepare(next, season, episode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)) {
                        is DirectDebridPlayableResult.Success -> resolved.stream
                        else -> null
                    }
                }
                val url = playable?.playableDirectUrl
                if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                    InAppLogger.warn(
                        "Player/SourceFallback",
                        "candidate has no playable link addon=${next.addonName} attempt=$sourceFallbackAttempts",
                    )
                    continue
                }
                if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
                val keepAudio = activeSourceAudioUrl != null
                InAppLogger.warn(
                    "Player/SourceFallback",
                    "source failed kind=$kind from=$failedLabel to=${playable.fallbackLabel()} " +
                        "attempt=$sourceFallbackAttempts positionMs=$positionMs keepExternalAudio=$keepAudio " +
                        "error=${redactFallbackError(message)}",
                )
                playReplacementSource(playable, url, videoId, keepExternalAudio = keepAudio)
                if (activeSourceAudioUrl != null) sourceFallbackKeptExternalAudioForUrl = url
                swapped = true
                val toastRes = if (kind == SourceFallbackErrorKind.DEVICE_CODEC) {
                    Res.string.player_source_fallback_switched_codec
                } else {
                    Res.string.player_source_fallback_switched
                }
                val switchedMessage = getString(toastRes, failedLabel, playable.fallbackLabel())
                // Substituta escondida pelos filtros so entra sem visivel: avisa junto.
                val toastMessage = if (
                    StreamVisibility.isHidden(next, SmartStreamSettingsRepository.state.value)
                ) {
                    switchedMessage + " " + getString(Res.string.smart_streams_only_hidden_playing)
                } else {
                    switchedMessage
                }
                NuvioToastController.show(toastMessage)
                return@launch
            }
        } finally {
            PlayerStreamsRepository.stopSourcesLoading()
        }
        if (swapped) return@launch
        if (activeSourceUrl != failedUrl || activeVideoId != videoId) return@launch
        // Esgotou: tela de erro atual, com o erro original e o copiar log.
        removeFailedStreamFromCache()
        InAppLogger.warn(
            "Player/SourceFallback",
            "no fallback source left kind=$kind from=$failedLabel attempts=$sourceFallbackAttempts",
        )
        if (sourceFallbackAttempts > 0) {
            NuvioToastController.show(getString(Res.string.player_source_fallback_exhausted))
        }
        errorMessage = message
        controlsVisible = !playerControlsLocked
    }
    return true
}

/**
 * Proxima melhor fonte conhecida pra substituir uma que morreu: ordenacao
 * do Smart Source (grupo de audio, compatibilidade, qualidade provada,
 * score), com o grupo de audio da fonte que falhou na frente quando ele e
 * conhecido (Dublado/Dual junto, depois Legendado, depois Original) —
 * quem escolheu legendado nao cai em dublado se houver outro legendado.
 * Fora dos candidatos: ja tentadas, copias do mesmo torrent, selo
 * "Nao roda aqui", protocolo que nenhum motor abre, fonte que so abre
 * fora do app e fonte sem caminho de resolucao direta/debrid/usenet.
 */
internal fun nextDeadSourceFallbackCandidate(
    streams: List<StreamItem>,
    triedKeys: Set<String>,
    failedUrls: Set<String>,
    failedAddonId: String?,
    failedInfoHash: String?,
    failedStream: StreamItem?,
    runtimeSeconds: Int,
    debridEnabled: Boolean = DebridSettingsRepository.snapshot().canResolvePlayableLinks,
): StreamItem? {
    val untried = streams.filter { stream ->
        val key = stream.playerSourceIdentityKey()
        (key == null || key !in triedKeys) &&
            stream.playableDirectUrl !in failedUrls &&
            !(failedInfoHash != null && stream.addonId == failedAddonId &&
                stream.p2pInfoHash.equals(failedInfoHash, ignoreCase = true)) &&
            !stream.shouldOpenExternally &&
            stream.youTubeIdToResolve == null &&
            stream.serverTarget == null &&
            (stream.playableDirectUrl != null || stream.needsUsenetPreparation ||
                stream.isAddonDebridCandidate) &&
            unsupportedStreamProtocol(stream.playableDirectUrl) == null &&
            stream.compatibility() != StreamCompatibility.WONT_PLAY
    }
    if (untried.isEmpty()) return null
    val smartSettings = SmartStreamSettingsRepository.state.value
    val device = currentSmartDeviceProfile()
    val ranked = SmartStreamRanking.rankForAutoPlay(
        streams = untried,
        settings = smartSettings,
        device = device,
        debridEnabled = debridEnabled,
        runtimeSeconds = runtimeSeconds,
    ).ranked
    if (ranked.isEmpty()) return null
    val failedKind = failedStream?.let { SmartStreamQuality.cached(it).audioKind }
    val knownGroup = failedKind == SmartAudioKind.DUBBED ||
        failedKind == SmartAudioKind.DUAL ||
        failedKind == SmartAudioKind.SUBTITLED
    if (!knownGroup) return ranked.first().stream
    val languages = SmartStreamRanking.target(device, smartSettings).languages
    val failedTier = SmartStreamRanking.audioTier(
        SmartStreamQuality.cached(requireNotNull(failedStream)),
        languages,
    )
    // Ordenacao estavel: mesmo grupo de audio primeiro, Smart manda dentro.
    return ranked
        .sortedByDescending { SmartStreamRanking.audioTier(it.info, languages) == failedTier }
        .first().stream
}

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<StreamItem>,
    settings: PlayerSettingsUiState,
    triedKeys: Set<String>,
    failedAddonId: String?,
    failedInfoHash: String?,
    installedAddonNames: Set<String> = AddonRepository.uiState.value.addons.enabledAddons().map { it.displayTitle }.toSet() +
        UsenetPlayback.autoPlayAddonNames(),
    debridEnabled: Boolean = DebridSettingsRepository.snapshot().canResolvePlayableLinks,
    activeResolverProviderId: String? = DebridSettingsRepository.snapshot().activeResolverProviderId,
    runtimeSeconds: Int = SmartStreamRanking.runtimeSeconds(isEpisode = false),
): StreamItem? {
    val untried = streams.filterNot { stream ->
        val key = stream.playerSourceIdentityKey()
        (key != null && key in triedKeys) ||
            (failedInfoHash != null && stream.addonId == failedAddonId &&
                stream.p2pInfoHash.equals(failedInfoHash, ignoreCase = true))
    }
    val smartSettings = SmartStreamSettingsRepository.state.value
    // Frente 4: com teto/regras ligados, a próxima fonte do fallback em
    // falha dura também é a que a conexão sustenta (regex explícito fora).
    val connectionRulesActive = settings.streamAutoPlayMode != StreamAutoPlayMode.REGEX_MATCH &&
        smartSettings.autoPlayRulesActive(ConnectionSpeedStore.measuredMbps())
    if (smartSettings.autoPlay || connectionRulesActive) {
        return SmartStreamRanking.rankForAutoPlay(
            streams = untried,
            settings = smartSettings,
            device = currentSmartDeviceProfile(),
            debridEnabled = debridEnabled,
            runtimeSeconds = runtimeSeconds,
        ).ranked.firstOrNull()?.stream
    }
    return StreamAutoPlaySelector.evaluateAutoPlayStream(
        streams = untried,
        mode = settings.streamAutoPlayMode,
        regexPattern = settings.streamAutoPlayRegex,
        source = settings.streamAutoPlaySource,
        installedAddonNames = installedAddonNames,
        selectedAddons = settings.streamAutoPlaySelectedAddons,
        selectedPlugins = settings.streamAutoPlaySelectedPlugins,
        debridEnabled = debridEnabled,
        activeResolverProviderId = activeResolverProviderId,
    ).readyStreams.firstOrNull()
}
