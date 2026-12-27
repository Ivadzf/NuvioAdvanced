package com.nuvio.app.features.party.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaRecorder
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.IceCandidateErrorEvent
import org.webrtc.audio.JavaAudioDeviceModule
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/**
 * Mesh WebRTC de áudio só, opt-in. STUN público sempre
 * (`stun:stun.cloudflare.com:3478`); TURN só quando o Worker
 * configurado pelo usuário entrega credencial curta na entrada
 * (nada embutido). Sem TURN, par atrás de NAT simétrico/CGNAT pode
 * não conectar e aparece como erro nomeado daquele par, sem
 * derrubar sessão/chat/controle.
 * Sem trickle ICE: espera a coleta e manda o SDP completo, já sem
 * candidatos host de LAN. Mídia é DTLS-SRTP ponto a ponto; o Supabase
 * só vê a sinalização transitando.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class WebRtcMeshVoiceEngine(
    context: Context,
    private val transport: SignalingTransport,
    private val selfMemberId: String,
    private val isMember: (String) -> Boolean,
) : VoiceRoomEngine {

    private val appContext = context.applicationContext
    private val log = Logger.withTag("PartyVoice/WebRtc")
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _peers = MutableStateFlow<List<VoicePeerState>>(emptyList())
    override val peers: StateFlow<List<VoicePeerState>> = _peers.asStateFlow()

    private val _selfSpeaking = MutableStateFlow(false)
    override val selfSpeaking: StateFlow<Boolean> = _selfSpeaking.asStateFlow()

    private var joined = false
    private var listenOnly = false

    /** Servidores do Worker de TURN da entrada atual; vazio = STUN-only. */
    private var iceServers: List<VoiceIceServer> = emptyList()
    private var baseMuted = true
    private var pushToTalkHeld = false
    private var sessionNonce: String = newVoiceSessionNonce()
    private val rateLimiter = VoiceSignalRateLimiter()
    private val peerHolders = linkedMapOf<String, PeerHolder>()
    private var signalingJob: Job? = null
    private var statsJob: Job? = null

    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var localTrack: AudioTrack? = null

    private val effectiveMuted: Boolean
        get() = listenOnly || (baseMuted && !pushToTalkHeld)

    private inner class PeerHolder(
        val memberId: String,
        var session: String,
        var remoteMuted: Boolean,
        var remoteListenOnly: Boolean,
    ) {
        var peerConnection: PeerConnection? = null
        var remoteTrack: AudioTrack? = null
        var connection: VoicePeerConnection = VoicePeerConnection.Connecting
        var speaking: Boolean = false
        var locallyMuted: Boolean = false
        var volume: Float = 1f
        var repliedHelloSession: String? = null
        var pendingSdpKind: VoiceSignalKind? = null
        var sdpSent: Boolean = false
        var remoteDescriptionSet: Boolean = false
        var createdAtMs: Long = System.currentTimeMillis()
        var lastLoudAtMs: Long = 0L
        var gatheringTimeoutJob: Job? = null
        var disconnectGraceJob: Job? = null
        /** Tentativa local (retry manual/watchdog) anunciada no hello. */
        var localAttempt: Int = 0
        /** Maior tentativa remota ja vista; hello maior reseta o par. */
        var remoteAttempt: Int = 0
        var autoRetries: Int = 0

        fun toState(): VoicePeerState = VoicePeerState(
            memberId = memberId,
            muted = remoteMuted,
            listenOnly = remoteListenOnly,
            speaking = speaking,
            connection = connection,
            locallyMuted = locallyMuted,
            volume = volume,
        )
    }

    override suspend fun join(listenOnly: Boolean, iceServers: List<VoiceIceServer>) {
        withContext(dispatcher) {
            if (joined) return@withContext
            this@WebRtcMeshVoiceEngine.listenOnly = listenOnly
            this@WebRtcMeshVoiceEngine.iceServers = iceServers
            baseMuted = true
            pushToTalkHeld = false
            sessionNonce = newVoiceSessionNonce()
            // Breadcrumbs em Warn: flush imediato no arquivo do log,
            // p/ crash nativo (SIGTRAP/SIGSEGV, sem stack Java) deixar
            // rastro da etapa exata em que morreu.
            log.w { "voice join start listenOnly=$listenOnly iceServers=${iceServers.size}" }
            try {
                ensureFactory()
                log.w { "voice factory ready" }
                if (!listenOnly) {
                    ensureLocalTrack()
                    log.w { "voice local track ready" }
                }
            } catch (error: Throwable) {
                // Error de JNI/lib nativa tambem libera e sobe p/ o
                // controller virar aviso visivel, nunca crash.
                releaseMedia()
                throw error
            }
            joined = true
            signalingJob = scope.launch {
                transport.incoming.collect { payload ->
                    decodeVoiceSignal(payload)?.let { signal -> handleSignal(signal) }
                }
            }
            statsJob = scope.launch { statsLoop() }
            sendSignal(
                VoiceSignal(
                    kind = VoiceSignalKind.Hello,
                    from = selfMemberId,
                    to = null,
                    session = sessionNonce,
                    muted = effectiveMuted,
                    listenOnly = listenOnly,
                ),
            )
        }
    }

    override fun leave() {
        scope.launch { leaveInternal() }
    }

    override fun setMuted(muted: Boolean) {
        scope.launch {
            if (!joined || listenOnly) return@launch
            baseMuted = muted
            pushToTalkHeld = false
            applyLocalTrackEnabled()
            broadcastMuteState()
        }
    }

    override fun setPushToTalk(active: Boolean) {
        scope.launch {
            if (!joined || listenOnly) return@launch
            pushToTalkHeld = active
            applyLocalTrackEnabled()
            broadcastMuteState()
        }
    }

    override fun setPeerVolume(memberId: String, volume: Float) {
        scope.launch {
            val holder = peerHolders[memberId] ?: return@launch
            holder.volume = volume.coerceIn(0f, 1f)
            applyRemoteTrack(holder)
            publishPeers()
        }
    }

    override fun setPeerMuted(memberId: String, muted: Boolean) {
        scope.launch {
            val holder = peerHolders[memberId] ?: return@launch
            holder.locallyMuted = muted
            if (muted) holder.speaking = false
            applyRemoteTrack(holder)
            publishPeers()
        }
    }

    override fun retryPeer(memberId: String, iceServers: List<VoiceIceServer>) {
        scope.launch {
            if (!joined) return@launch
            // Credencial renovada (ou TURN configurado já dentro da
            // voz) vale p/ a nova tentativa; vazio mantém a da entrada.
            if (iceServers.isNotEmpty()) {
                this@WebRtcMeshVoiceEngine.iceServers = iceServers
            }
            val holder = peerHolders[memberId] ?: return@launch
            holder.localAttempt += 1
            holder.autoRetries = 0
            resetPeerConnection(holder)
            holder.repliedHelloSession = null
            sendSignal(helloSignal(to = memberId, attempt = holder.localAttempt))
            if (selfMemberId < memberId) {
                startOffer(holder)
            }
            publishPeers()
        }
    }

    override fun onMemberLeft(memberId: String) {
        scope.launch {
            rateLimiter.forget(memberId)
            closePeer(memberId)
            publishPeers()
        }
    }

    override fun reannounce() {
        scope.launch {
            if (!joined) return@launch
            sendSignal(helloSignal(to = null))
        }
    }

    private fun helloSignal(to: String?, attempt: Int = 0): VoiceSignal = VoiceSignal(
        kind = VoiceSignalKind.Hello,
        from = selfMemberId,
        to = to,
        session = sessionNonce,
        muted = effectiveMuted,
        listenOnly = listenOnly,
        attempt = attempt,
    )

    private suspend fun broadcastMuteState() {
        sendSignal(
            VoiceSignal(
                kind = VoiceSignalKind.MuteState,
                from = selfMemberId,
                to = null,
                session = sessionNonce,
                muted = effectiveMuted,
                listenOnly = listenOnly,
            ),
        )
    }

    private suspend fun sendSignal(signal: VoiceSignal) {
        runCatching { transport.send(signal.encode()) }
            .onFailure { error -> log.w(error) { "Voice signal send failed kind=${signal.kind}" } }
    }

    private suspend fun handleSignal(signal: VoiceSignal) {
        if (!isVoiceSignalAcceptable(signal, selfMemberId, joined, isMember)) return
        if (!rateLimiter.allow(signal.from, System.currentTimeMillis())) return
        when (signal.kind) {
            VoiceSignalKind.Hello -> onHello(signal)
            VoiceSignalKind.Bye -> {
                closePeer(signal.from)
                publishPeers()
            }
            VoiceSignalKind.Offer -> onOffer(signal)
            VoiceSignalKind.Answer -> onAnswer(signal)
            VoiceSignalKind.MuteState -> {
                val holder = peerHolders[signal.from] ?: return
                if (holder.session != signal.session) return
                holder.remoteMuted = signal.muted
                holder.remoteListenOnly = signal.listenOnly
                if (signal.muted) holder.speaking = false
                publishPeers()
            }
        }
    }

    private suspend fun onHello(signal: VoiceSignal) {
        val existing = peerHolders[signal.from]
        if (existing != null && existing.session == signal.session &&
            existing.connection == VoicePeerConnection.Connected
        ) {
            existing.remoteMuted = signal.muted
            existing.remoteListenOnly = signal.listenOnly
            publishPeers()
            return
        }
        if (existing != null && existing.session != signal.session) {
            // Par saiu e voltou na voz: sessão nova aposenta a antiga.
            closePeer(signal.from)
        }
        val holder = ensurePeer(signal)
        if (signal.attempt > holder.remoteAttempt) {
            // Retry do outro lado: sem resetar aqui, quem esta
            // Connecting nunca re-oferece e o par trava (deadlock
            // assimetrico provado no teste de 2026-12-27).
            holder.remoteAttempt = signal.attempt
            if (holder.connection != VoicePeerConnection.Connected) {
                resetPeerConnection(holder)
                holder.repliedHelloSession = null
            }
        }
        if (holder.connection == VoicePeerConnection.Failed) {
            resetPeerConnection(holder)
            holder.repliedHelloSession = null
        }
        holder.remoteMuted = signal.muted
        holder.remoteListenOnly = signal.listenOnly
        if (holder.repliedHelloSession != signal.session) {
            holder.repliedHelloSession = signal.session
            sendSignal(helloSignal(to = signal.from))
        }
        // Glare: o menor member_id oferece, o maior espera a oferta.
        if (selfMemberId < signal.from && holder.peerConnection == null) {
            startOffer(holder)
        }
        publishPeers()
    }

    private fun onOffer(signal: VoiceSignal) {
        val sdp = signal.sdp ?: return
        val existing = peerHolders[signal.from]
        if (existing != null && existing.session != signal.session) {
            closePeer(signal.from)
        }
        val holder = ensurePeer(signal)
        if (holder.remoteDescriptionSet &&
            holder.connection == VoicePeerConnection.Connected
        ) return
        if (holder.remoteDescriptionSet ||
            holder.connection == VoicePeerConnection.Failed
        ) {
            // Re-oferta (retry do par) com remote ja setado mas sem
            // conexao: resetar e processar, nao descartar.
            resetPeerConnection(holder)
        }
        holder.remoteMuted = signal.muted
        holder.remoteListenOnly = signal.listenOnly
        val peerConnection = holder.peerConnection ?: createPeerConnection(holder) ?: run {
            markFailed(holder)
            return
        }
        peerConnection.setRemoteDescription(
            object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription?) = Unit
                override fun onSetSuccess() {
                    scope.launch {
                        holder.remoteDescriptionSet = true
                        createAnswer(holder)
                    }
                }
                override fun onCreateFailure(error: String?) = Unit
                override fun onSetFailure(error: String?) {
                    scope.launch { markFailed(holder) }
                }
            },
            SessionDescription(SessionDescription.Type.OFFER, sdp),
        )
        publishPeers()
    }

    private fun onAnswer(signal: VoiceSignal) {
        val sdp = signal.sdp ?: return
        val holder = peerHolders[signal.from] ?: return
        if (holder.session != signal.session || holder.remoteDescriptionSet) return
        val peerConnection = holder.peerConnection ?: return
        holder.remoteMuted = signal.muted
        holder.remoteListenOnly = signal.listenOnly
        peerConnection.setRemoteDescription(
            object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription?) = Unit
                override fun onSetSuccess() {
                    scope.launch { holder.remoteDescriptionSet = true }
                }
                override fun onCreateFailure(error: String?) = Unit
                override fun onSetFailure(error: String?) {
                    scope.launch { markFailed(holder) }
                }
            },
            SessionDescription(SessionDescription.Type.ANSWER, sdp),
        )
    }

    private fun ensurePeer(signal: VoiceSignal): PeerHolder {
        val existing = peerHolders[signal.from]
        if (existing != null) return existing
        val holder = PeerHolder(
            memberId = signal.from,
            session = signal.session,
            remoteMuted = signal.muted,
            remoteListenOnly = signal.listenOnly,
        )
        peerHolders[signal.from] = holder
        return holder
    }

    private fun startOffer(holder: PeerHolder) {
        val peerConnection = createPeerConnection(holder) ?: run {
            markFailed(holder)
            return
        }
        holder.pendingSdpKind = VoiceSignalKind.Offer
        holder.sdpSent = false
        peerConnection.createOffer(
            object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription?) {
                    if (description == null) {
                        scope.launch { markFailed(holder) }
                        return
                    }
                    scope.launch { setLocalAndSend(holder, description) }
                }
                override fun onSetSuccess() = Unit
                override fun onCreateFailure(error: String?) {
                    scope.launch { markFailed(holder) }
                }
                override fun onSetFailure(error: String?) = Unit
            },
            audioConstraints(),
        )
    }

    private fun createAnswer(holder: PeerHolder) {
        val peerConnection = holder.peerConnection ?: return
        holder.pendingSdpKind = VoiceSignalKind.Answer
        holder.sdpSent = false
        peerConnection.createAnswer(
            object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription?) {
                    if (description == null) {
                        scope.launch { markFailed(holder) }
                        return
                    }
                    scope.launch { setLocalAndSend(holder, description) }
                }
                override fun onSetSuccess() = Unit
                override fun onCreateFailure(error: String?) {
                    scope.launch { markFailed(holder) }
                }
                override fun onSetFailure(error: String?) = Unit
            },
            audioConstraints(),
        )
    }

    private fun setLocalAndSend(holder: PeerHolder, description: SessionDescription) {
        val peerConnection = holder.peerConnection ?: return
        peerConnection.setLocalDescription(
            object : SdpObserver {
                override fun onCreateSuccess(created: SessionDescription?) = Unit
                override fun onSetSuccess() {
                    scope.launch {
                        // Sem trickle: espera a coleta; se o STUN não
                        // responder, manda o que houver após o teto.
                        holder.gatheringTimeoutJob?.cancel()
                        holder.gatheringTimeoutJob = scope.launch {
                            delay(GATHERING_TIMEOUT_MS)
                            // Relay configurado mas nenhum candidato
                            // relay ainda: espera mais um teto em vez
                            // de mandar SDP sem relay (sem trickle,
                            // candidato tardio nunca e sinalizado).
                            val sdpNow = peerConnection.localDescription?.description.orEmpty()
                            if (iceServers.isNotEmpty() && " typ relay" !in sdpNow &&
                                peerConnection.iceGatheringState() !=
                                PeerConnection.IceGatheringState.COMPLETE
                            ) {
                                delay(GATHERING_TIMEOUT_MS)
                            }
                            sendLocalDescription(holder)
                        }
                        if (peerConnection.iceGatheringState() ==
                            PeerConnection.IceGatheringState.COMPLETE
                        ) {
                            sendLocalDescription(holder)
                        }
                    }
                }
                override fun onCreateFailure(error: String?) = Unit
                override fun onSetFailure(error: String?) {
                    scope.launch { markFailed(holder) }
                }
            },
            description,
        )
    }

    private suspend fun sendLocalDescription(holder: PeerHolder) {
        if (!joined || holder.sdpSent) return
        val kind = holder.pendingSdpKind ?: return
        val sdp = holder.peerConnection?.localDescription?.description ?: return
        holder.sdpSent = true
        log.w {
            "voice send ${kind.wire} candidates=" + candidateTypeSummary(sdp) +
                " gathering=${holder.peerConnection?.iceGatheringState()}"
        }
        holder.gatheringTimeoutJob?.cancel()
        holder.gatheringTimeoutJob = null
        sendSignal(
            VoiceSignal(
                kind = kind,
                from = selfMemberId,
                to = holder.memberId,
                session = sessionNonce,
                sdp = prepareOutgoingSdp(sdp),
                muted = effectiveMuted,
                listenOnly = listenOnly,
            ),
        )
    }

    private fun createPeerConnection(holder: PeerHolder): PeerConnection? {
        val currentFactory = factory ?: return null
        val config = PeerConnection.RTCConfiguration(buildIceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val peerConnection = currentFactory.createPeerConnection(
            config,
            PeerObserver(holder),
        ) ?: return null
        holder.peerConnection = peerConnection
        val track = localTrack
        if (!listenOnly && track != null) {
            val sender = peerConnection.addTrack(track, listOf(LOCAL_STREAM_ID))
            // Teto de bitrate do Opus também no sender, além do fmtp.
            runCatching {
                val parameters = sender?.parameters
                if (parameters != null) {
                    parameters.encodings.firstOrNull()?.maxBitrateBps = OPUS_MAX_BITRATE_BPS
                    sender.setParameters(parameters)
                }
            }
        } else {
            peerConnection.addTransceiver(
                MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                RtpTransceiver.RtpTransceiverInit(
                    RtpTransceiver.RtpTransceiverDirection.RECV_ONLY,
                ),
            )
        }
        return peerConnection
    }

    /**
     * STUN público sempre primeiro; servidores do Worker (TURN com
     * credencial curta, e STUN extra se vier) entram depois. A
     * credencial só vive aqui e na configuração do par: nunca em log.
     */
    private fun buildIceServers(): List<PeerConnection.IceServer> {
        val servers = mutableListOf(
            PeerConnection.IceServer.builder(STUN_URL).createIceServer(),
        )
        iceServers.forEach { server ->
            if (server.urls.isEmpty()) return@forEach
            // TURN so UDP quando houver: cada URL aloca um relay no
            // coturn e a quota e por conta — UDP+TCP nos dois
            // aparelhos da mesma conta estourava user-quota=4 e o
            // relay sumia (486), sobrando srflx sem hairpin na LAN.
            val udpTurn = server.urls.filter { url ->
                url.startsWith("turn:") && url.contains("transport=udp")
            }
            val urls = if (udpTurn.isEmpty()) server.urls else
                server.urls.filter { url -> !url.contains("transport=tcp") }
            val builder = PeerConnection.IceServer.builder(urls)
            server.username?.let { username -> builder.setUsername(username) }
            server.credential?.let { credential -> builder.setPassword(credential) }
            servers += builder.createIceServer()
        }
        return servers
    }

    private inner class PeerObserver(
        private val holder: PeerHolder,
    ) : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            log.w { "voice ice state=$state" }
            scope.launch {
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED,
                    -> {
                        holder.disconnectGraceJob?.cancel()
                        holder.connection = VoicePeerConnection.Connected
                        publishPeers()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        holder.disconnectGraceJob?.cancel()
                        holder.disconnectGraceJob = scope.launch {
                            delay(DISCONNECT_GRACE_MS)
                            if (holder.connection == VoicePeerConnection.Connected) {
                                markFailed(holder)
                            }
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED,
                    -> markFailed(holder)
                    PeerConnection.IceConnectionState.NEW,
                    PeerConnection.IceConnectionState.CHECKING,
                    -> Unit
                }
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) {
                scope.launch { sendLocalDescription(holder) }
            }
        }

        override fun onIceCandidate(candidate: IceCandidate) = Unit

        override fun onIceCandidateError(event: IceCandidateErrorEvent) {
            // 486 = quota do coturn; 701 = STUN/TURN nao respondeu.
            // So codigo, nunca URL/IP/credencial.
            log.w { "voice ice candidate error code=${event.errorCode}" }
        }

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit

        override fun onAddStream(stream: MediaStream) = Unit

        override fun onRemoveStream(stream: MediaStream) = Unit

        override fun onDataChannel(channel: DataChannel) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver, streams: Array<MediaStream>) = Unit

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? AudioTrack ?: return
            scope.launch {
                holder.remoteTrack = track
                applyRemoteTrack(holder)
            }
        }
    }

    private fun applyRemoteTrack(holder: PeerHolder) {
        val track = holder.remoteTrack ?: return
        runCatching {
            track.setEnabled(!holder.locallyMuted)
            track.setVolume(if (holder.locallyMuted) 0.0 else holder.volume.toDouble())
        }
    }

    private fun applyLocalTrackEnabled() {
        runCatching { localTrack?.setEnabled(!effectiveMuted) }
        if (effectiveMuted) _selfSpeaking.value = false
    }

    /**
     * Watchdog: timeout de conexao dispara ate 2 re-tentativas com
     * backoff. O menor member_id re-oferece; o maior anuncia hello
     * com attempt novo p/ o menor resetar e re-oferecer.
     */
    private fun scheduleAutoRetry(holder: PeerHolder) {
        if (!joined || holder.autoRetries >= MAX_AUTO_RETRIES) return
        holder.autoRetries += 1
        val attempt = holder.autoRetries
        scope.launch {
            delay(AUTO_RETRY_BACKOFF_MS * attempt)
            if (!joined || peerHolders[holder.memberId] !== holder) return@launch
            if (holder.connection == VoicePeerConnection.Connected) return@launch
            holder.localAttempt += 1
            resetPeerConnection(holder)
            holder.repliedHelloSession = null
            sendSignal(helloSignal(to = holder.memberId, attempt = holder.localAttempt))
            if (selfMemberId < holder.memberId) {
                startOffer(holder)
            }
            publishPeers()
        }
    }

    /** Contagem por tipo de candidato, sem IP nenhum no log. */
    private fun candidateTypeSummary(sdp: String): String {
        val counts = linkedMapOf<String, Int>()
        sdp.lineSequence()
            .filter { line -> line.startsWith("a=candidate:") }
            .forEach { line ->
                val type = line.substringAfter(" typ ", "unknown").substringBefore(' ')
                val transport = line.split(' ').getOrNull(2)?.lowercase() ?: "?"
                val key = "$type/$transport"
                counts[key] = (counts[key] ?: 0) + 1
            }
        return if (counts.isEmpty()) "none" else
            counts.entries.joinToString(",") { (key, count) -> "$key=$count" }
    }

    private fun markFailed(holder: PeerHolder) {
        if (!joined) return
        holder.connection = VoicePeerConnection.Failed
        holder.speaking = false
        publishPeers()
    }

    private fun resetPeerConnection(holder: PeerHolder) {
        holder.gatheringTimeoutJob?.cancel()
        holder.gatheringTimeoutJob = null
        holder.disconnectGraceJob?.cancel()
        holder.disconnectGraceJob = null
        runCatching { holder.peerConnection?.close() }
        holder.peerConnection = null
        holder.remoteTrack = null
        holder.pendingSdpKind = null
        holder.sdpSent = false
        holder.remoteDescriptionSet = false
        holder.speaking = false
        holder.connection = VoicePeerConnection.Connecting
        holder.createdAtMs = System.currentTimeMillis()
    }

    private fun closePeer(memberId: String) {
        val holder = peerHolders.remove(memberId) ?: return
        holder.gatheringTimeoutJob?.cancel()
        holder.disconnectGraceJob?.cancel()
        runCatching { holder.peerConnection?.close() }
        holder.peerConnection = null
        holder.remoteTrack = null
    }

    private fun publishPeers() {
        _peers.value = peerHolders.values.map { holder -> holder.toState() }
    }

    private suspend fun statsLoop() {
        while (scope.isActive && joined) {
            delay(STATS_INTERVAL_MS)
            if (!joined) break
            val now = System.currentTimeMillis()
            var changed = false
            peerHolders.values.toList().forEach { holder ->
                if (holder.connection == VoicePeerConnection.Connecting &&
                    now - holder.createdAtMs > CONNECT_TIMEOUT_MS
                ) {
                    holder.connection = VoicePeerConnection.Failed
                    holder.speaking = false
                    changed = true
                    scheduleAutoRetry(holder)
                }
                val peerConnection = holder.peerConnection ?: return@forEach
                runCatching {
                    peerConnection.getStats { report ->
                        scope.launch {
                            runCatching {
                                applyStats(holder, report.statsMap.values.map { stat -> stat.type to stat.members })
                            }.onFailure { error -> log.w(error) { "voice applyStats failed" } }
                        }
                    }
                }.onFailure { error -> log.w(error) { "voice getStats failed" } }
            }
            if (changed) publishPeers()
        }
    }

    private fun applyStats(
        holder: PeerHolder,
        stats: List<Pair<String, Map<String, *>>>,
    ) {
        if (!joined || peerHolders[holder.memberId] !== holder) return
        val now = System.currentTimeMillis()
        var loud = false
        stats.forEach { (type, members) ->
            val kind = members["kind"] as? String ?: members["mediaType"] as? String
            if (type == "inbound-rtp" && kind == "audio") {
                val level = (members["audioLevel"] as? Number)?.toDouble() ?: 0.0
                if (level > SPEAKING_LEVEL_THRESHOLD) loud = true
            }
            if (type == "media-source" && kind == "audio" && !effectiveMuted) {
                val level = (members["audioLevel"] as? Number)?.toDouble() ?: 0.0
                _selfSpeaking.value = level > SPEAKING_LEVEL_THRESHOLD
            }
        }
        if (loud && !holder.locallyMuted && !holder.remoteMuted) {
            holder.lastLoudAtMs = now
        }
        // Hangover: quem fala não pisca entre sílabas.
        val speaking = now - holder.lastLoudAtMs in 0..SPEAKING_HANGOVER_MS &&
            holder.lastLoudAtMs > 0L && !holder.locallyMuted && !holder.remoteMuted
        if (holder.speaking != speaking) {
            holder.speaking = speaking
            log.w { "voice peer speaking=$speaking" }
            publishPeers()
        }
    }

    private suspend fun leaveInternal() {
        if (!joined && peerHolders.isEmpty()) {
            iceServers = emptyList()
            releaseMedia()
            return
        }
        val wasJoined = joined
        joined = false
        signalingJob?.cancel()
        signalingJob = null
        statsJob?.cancel()
        statsJob = null
        if (wasJoined) {
            sendSignal(
                VoiceSignal(
                    kind = VoiceSignalKind.Bye,
                    from = selfMemberId,
                    to = null,
                    session = sessionNonce,
                    muted = true,
                    listenOnly = listenOnly,
                ),
            )
        }
        peerHolders.keys.toList().forEach { memberId -> closePeer(memberId) }
        publishPeers()
        _selfSpeaking.value = false
        iceServers = emptyList()
        baseMuted = true
        pushToTalkHeld = false
        releaseMedia()
    }

    private fun ensureFactory() {
        if (factory != null) return
        synchronized(Companion) {
            if (!initialized) {
                log.w { "voice PeerConnectionFactory.initialize start" }
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .createInitializationOptions(),
                )
                initialized = true
                log.w { "voice PeerConnectionFactory.initialize done" }
            }
        }
        log.w { "voice JavaAudioDeviceModule create start" }
        val module = JavaAudioDeviceModule.builder(appContext)
            // VOICE_COMMUNICATION + AEC/NS de hardware: cancela a voz dos
            // pares; o filme (outro fluxo) é mitigado com ducking, PTT e
            // aviso de fone. Playout em USAGE_MEDIA para a voz seguir o
            // volume de mídia junto do filme, sem puxar modo ligação.
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .createAudioDeviceModule()
        audioDeviceModule = module
        log.w { "voice JavaAudioDeviceModule created, factory create start" }
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(module)
            .createPeerConnectionFactory()
        log.w { "voice factory created" }
    }

    private fun ensureLocalTrack() {
        if (localTrack != null) return
        val currentFactory = factory ?: error("voice factory unavailable")
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }
        val source = currentFactory.createAudioSource(constraints)
        audioSource = source
        val track = currentFactory.createAudioTrack(LOCAL_TRACK_ID, source)
        // Entra sempre mutado: desmutar é ato explícito.
        track.setEnabled(false)
        localTrack = track
    }

    private fun releaseMedia() {
        runCatching { localTrack?.dispose() }
        localTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { factory?.dispose() }
        factory = null
        runCatching { audioDeviceModule?.release() }
        audioDeviceModule = null
    }

    private fun audioConstraints(): MediaConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
    }

    private companion object {
        const val STUN_URL = "stun:stun.cloudflare.com:3478"
        const val LOCAL_STREAM_ID = "party-voice"
        const val LOCAL_TRACK_ID = "party-voice-audio"
        const val OPUS_MAX_BITRATE_BPS = 24_000
        const val GATHERING_TIMEOUT_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val MAX_AUTO_RETRIES = 2
        const val AUTO_RETRY_BACKOFF_MS = 3_000L
        const val DISCONNECT_GRACE_MS = 5_000L
        const val STATS_INTERVAL_MS = 500L
        const val SPEAKING_LEVEL_THRESHOLD = 0.02
        const val SPEAKING_HANGOVER_MS = 300L

        @Volatile
        var initialized: Boolean = false
    }
}
