package com.nuvio.app.features.party.voice

import co.touchlab.kermit.Logger
import com.nuvio.app.features.party.PartyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal enum class PartyVoiceNotice {
    /** Permissão negada: entrou só para ouvir. */
    PermissionDeniedListenOnly,

    /** Motor indisponível nesta plataforma/aparelho. */
    EngineUnavailable,

    /** Falha ao ligar a voz; sessão, chat e controle seguem intactos. */
    JoinFailed,
}

internal data class PartyVoiceUiState(
    val available: Boolean = false,
    val joined: Boolean = false,
    val joining: Boolean = false,
    val listenOnly: Boolean = false,
    /** Mute mestre (modo alternar). Entra sempre true. */
    val muted: Boolean = true,
    val pushToTalkMode: Boolean = false,
    val pushToTalkHeld: Boolean = false,
    val selfSpeaking: Boolean = false,
    val peers: List<VoicePeerState> = emptyList(),
    val notice: PartyVoiceNotice? = null,
    /** Estado do relay TURN opcional (Worker do usuário). */
    val turnStatus: TurnFetchStatus = TurnFetchStatus.NotConfigured,
    val turnHttpCode: Int? = null,
    val turnExpiresInSeconds: Long? = null,
    val turnTesting: Boolean = false,
)

/**
 * Estado da voz da sessão para a UI. A voz é camada opcional por pessoa:
 * quem não liga (ou está em fork/versão sem voz, ou no iOS) continua na
 * sessão, no chat e no controle, sem ouvir nem ser ouvido. Erro de par
 * é nomeado na lista e nunca derruba sessão/chat/controle.
 */
internal object PartyVoiceController {
    private val log = Logger.withTag("PartyVoice")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(PartyVoiceUiState(available = partyVoiceAvailable))
    val state: StateFlow<PartyVoiceUiState> = _state.asStateFlow()

    private var engine: VoiceRoomEngine? = null
    private var enginePartyId: String? = null
    private var engineMemberId: String? = null
    private var peersJob: Job? = null
    private var selfSpeakingJob: Job? = null

    private val transport = object : SignalingTransport {
        override suspend fun send(payload: JsonObject) {
            PartyRepository.sendVoiceSignal(payload)
        }

        override val incoming = PartyRepository.voiceSignals
    }

    /** Liga a voz entrando mutado; [listenOnly] sem microfone/permissão. */
    fun join(listenOnly: Boolean) {
        val party = PartyRepository.state.value.party ?: return
        if (_state.value.joined || _state.value.joining) return
        if (!partyVoiceAvailable) {
            _state.update { it.copy(notice = PartyVoiceNotice.EngineUnavailable) }
            return
        }
        _state.update {
            it.copy(
                joining = true,
                notice = null,
                muted = true,
                pushToTalkHeld = false,
            )
        }
        scope.launch {
            // Warn = flush imediato: crash nativo nao deixa stack,
            // a ultima etapa logada e o diagnostico.
            log.w { "voice join requested listenOnly=$listenOnly" }
            try {
                val current = ensureEngine(party.id, party.memberId)
                    ?: error("voice engine unavailable")
                log.w { "voice engine ready, fetching TURN credential" }
                // Relay opcional: pede a credencial curta ao Worker
                // configurado (timeout curto dentro do cliente).
                // Qualquer falha entra só com STUN, como na fase 1;
                // o motivo fica no estado p/ UI mostrar.
                val turn = TurnCredentialsClient.fetch(party.id, party.memberId)
                applyTurnResult(turn)
                log.w { "voice TURN fetch done status=${turn.status}, engine join start" }
                current.join(listenOnly, turn.iceServers)
                log.w { "voice engine joined, starting foreground service" }
                partyVoiceForegroundStart(listenOnly)
                log.w { "voice join complete" }
                _state.update {
                    it.copy(
                        joined = true,
                        joining = false,
                        listenOnly = listenOnly,
                        muted = true,
                    )
                }
            } catch (error: Throwable) {
                // Throwable, nao Exception: falha de lib nativa/WebRTC
                // (UnsatisfiedLinkError, NoClassDefFoundError) e Error e
                // escapava do catch, crashando o app ao ligar a voz.
                // Stack vai pro log do app ja redigido pelo InAppLogger;
                // na tela fica o aviso JoinFailed, sessao intacta.
                log.w(error) { "Party voice join failed" }
                runCatching { engine?.leave() }
                partyVoiceForegroundStop()
                VoiceAudioSession.setVoiceSpeaking(false)
                _state.update {
                    it.copy(
                        joined = false,
                        joining = false,
                        peers = emptyList(),
                        selfSpeaking = false,
                        notice = PartyVoiceNotice.JoinFailed,
                    )
                }
            }
        }
    }

    /** Permissão negada no toque: entra só para ouvir, com aviso. */
    fun joinListenOnlyAfterPermissionDenied() {
        _state.update { it.copy(notice = PartyVoiceNotice.PermissionDeniedListenOnly) }
        join(listenOnly = true)
    }

    /** Sai da voz sem sair da sala. */
    fun leave() {
        if (!_state.value.joined && !_state.value.joining) return
        runCatching { engine?.leave() }
        partyVoiceForegroundStop()
        VoiceAudioSession.setVoiceSpeaking(false)
        _state.update {
            it.copy(
                joined = false,
                joining = false,
                listenOnly = false,
                muted = true,
                pushToTalkHeld = false,
                selfSpeaking = false,
                peers = emptyList(),
            )
        }
    }

    fun setMuted(muted: Boolean) {
        if (!_state.value.joined || _state.value.listenOnly) return
        _state.update { it.copy(muted = muted) }
        if (!_state.value.pushToTalkMode) {
            engine?.setMuted(muted)
        }
    }

    fun setPushToTalkMode(enabled: Boolean) {
        if (!_state.value.joined || _state.value.listenOnly) return
        _state.update { it.copy(pushToTalkMode = enabled, pushToTalkHeld = false) }
        // Trocar de modo sempre fecha o microfone primeiro: nunca abre
        // sem ato explícito (desmutar ou segurar).
        engine?.setMuted(true)
        if (!enabled) {
            _state.update { it.copy(muted = true) }
        }
    }

    fun setPushToTalkHeld(held: Boolean) {
        if (!_state.value.joined || _state.value.listenOnly || !_state.value.pushToTalkMode) return
        _state.update { it.copy(pushToTalkHeld = held) }
        engine?.setPushToTalk(held)
    }

    fun setPeerVolume(memberId: String, volume: Float) {
        engine?.setPeerVolume(memberId, volume.coerceIn(0f, 1f))
    }

    fun setPeerMuted(memberId: String, muted: Boolean) {
        engine?.setPeerMuted(memberId, muted)
    }

    fun retryPeer(memberId: String) {
        val party = PartyRepository.state.value.party ?: return
        if (!_state.value.joined) return
        scope.launch {
            // Renova a credencial antes de tentar de novo: cobre
            // vencimento e TURN configurado já dentro da voz. Falha
            // mantém os servidores da entrada (lista vazia).
            val turn = TurnCredentialsClient.fetch(party.id, party.memberId)
            applyTurnResult(turn)
            engine?.retryPeer(memberId, turn.iceServers)
        }
    }

    /** Salva a URL própria do relay neste perfil; false se inválida. */
    fun saveTurnUrl(rawUrl: String): Boolean {
        val saved = TurnSettingsRepository.update(rawUrl)
        if (saved) {
            _state.update {
                it.copy(
                    turnStatus = configuredTurnStatus(),
                    turnHttpCode = null,
                    turnExpiresInSeconds = null,
                )
            }
        }
        return saved
    }

    /** Desliga/liga o relay neste perfil (desligado = só direta). */
    fun setTurnRelayDisabled(disabled: Boolean) {
        TurnSettingsRepository.setRelayDisabled(disabled)
        _state.update {
            it.copy(
                turnStatus = configuredTurnStatus(),
                turnHttpCode = null,
                turnExpiresInSeconds = null,
            )
        }
    }

    /** Testa o relay efetivo pedindo uma credencial (sem entrar na voz). */
    fun testTurn() {
        if (_state.value.turnTesting) return
        val party = PartyRepository.state.value.party
        _state.update { it.copy(turnTesting = true) }
        scope.launch {
            val turn = TurnCredentialsClient.fetch(party?.id, party?.memberId)
            applyTurnResult(turn)
            _state.update { it.copy(turnTesting = false) }
        }
    }

    /** Sincroniza o estado inicial do TURN com o perfil ativo. */
    fun refreshTurnConfiguration() {
        if (_state.value.turnTesting) return
        val current = _state.value.turnStatus
        if (current != TurnFetchStatus.NotConfigured &&
            current != TurnFetchStatus.Configured
        ) {
            return
        }
        _state.update { it.copy(turnStatus = configuredTurnStatus()) }
    }

    private fun configuredTurnStatus(): TurnFetchStatus =
        if (TurnSettingsRepository.current().isBlank()) {
            TurnFetchStatus.NotConfigured
        } else {
            TurnFetchStatus.Configured
        }

    private fun applyTurnResult(turn: TurnFetchResult) {
        _state.update {
            it.copy(
                turnStatus = turn.status,
                turnHttpCode = turn.httpCode,
                turnExpiresInSeconds = turn.expiresInSeconds,
            )
        }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    /** Canal (re)conectou ou entrou membro novo: quem tem voz reanuncia. */
    fun onChannelReady() {
        if (_state.value.joined) engine?.reannounce()
    }

    fun onMemberLeft(memberId: String) {
        if (_state.value.joined) engine?.onMemberLeft(memberId)
    }

    /** Sessão acabou/saiu: derruba a voz junto, sem bye (canal fechando). */
    fun onSessionEnded() {
        runCatching { engine?.leave() }
        engine = null
        enginePartyId = null
        engineMemberId = null
        peersJob?.cancel()
        peersJob = null
        selfSpeakingJob?.cancel()
        selfSpeakingJob = null
        partyVoiceForegroundStop()
        VoiceAudioSession.setVoiceSpeaking(false)
        _state.value = PartyVoiceUiState(
            available = partyVoiceAvailable,
            turnStatus = configuredTurnStatus(),
        )
    }

    private fun ensureEngine(partyId: String, memberId: String): VoiceRoomEngine? {
        val existing = engine
        if (existing != null && enginePartyId == partyId && engineMemberId == memberId) {
            return existing
        }
        runCatching { existing?.leave() }
        val created = createVoiceRoomEngine(
            transport = transport,
            selfMemberId = memberId,
            isMember = { candidate ->
                PartyRepository.state.value.party?.members?.any { member -> member.id == candidate } == true
            },
        ) ?: return null
        engine = created
        enginePartyId = partyId
        engineMemberId = memberId
        peersJob?.cancel()
        peersJob = scope.launch {
            created.peers.collect { peers ->
                _state.update { it.copy(peers = peers) }
                // Ducking do filme: alguém da sala falando abaixa o filme
                // (prioridade voz > narração > filme no VoiceAudioSession).
                VoiceAudioSession.setVoiceSpeaking(
                    _state.value.joined && peers.any { peer -> peer.speaking && !peer.locallyMuted },
                )
            }
        }
        selfSpeakingJob?.cancel()
        selfSpeakingJob = scope.launch {
            created.selfSpeaking.collect { speaking ->
                _state.update { it.copy(selfSpeaking = speaking) }
            }
        }
        return created
    }
}
