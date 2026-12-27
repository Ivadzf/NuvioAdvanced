package com.nuvio.app.features.party.voice

import androidx.compose.runtime.Composable
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

/**
 * Fronteiras reutilizáveis da voz (desenho 2026-12-27): a mesh da sessão
 * não conhece Supabase (só [SignalingTransport]), a narração não conhece
 * a sala (só [SpeechSynthesizer] + [VoiceAudioSession]) e trocar o motor
 * de narração depois é trocar a implementação atrás da mesma interface,
 * com o TTS do Android sempre de reserva.
 */

enum class VoicePeerConnection {
    Connecting,
    Connected,
    Failed,
}

/** Estado de um par na voz, do ponto de vista deste aparelho. */
data class VoicePeerState(
    val memberId: String,
    /** O par está com o microfone mudo (avisado por mute-state/hello). */
    val muted: Boolean = true,
    /** O par entrou só para ouvir (sem microfone). */
    val listenOnly: Boolean = false,
    /** Nível de áudio remoto acima do limiar agora (quem está falando). */
    val speaking: Boolean = false,
    val connection: VoicePeerConnection = VoicePeerConnection.Connecting,
    /** Mute local: eu não ouço este par (não sai do aparelho). */
    val locallyMuted: Boolean = false,
    /** Volume local deste par, 0..1 (não sai do aparelho). */
    val volume: Float = 1f,
)

/**
 * Servidor ICE (STUN/TURN) entregue pelo Worker de credenciais.
 * [toString] nunca mostra usuário/senha: credencial curta também não
 * vai para log.
 */
data class VoiceIceServer(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
) {
    override fun toString(): String =
        "VoiceIceServer(urls=$urls, username=${username?.let { "<redacted>" }}, " +
            "credential=${credential?.let { "<redacted>" }})"
}

interface VoiceRoomEngine {
    val peers: StateFlow<List<VoicePeerState>>
    val selfSpeaking: StateFlow<Boolean>

    /**
     * Entra na voz sempre mutado. [listenOnly] entra sem microfone
     * (recvonly, sem RECORD_AUDIO). [iceServers] são os servidores
     * extras do Worker de TURN (credencial curta); vazio = só o STUN
     * público padrão, como na fase 1. Lança em falha de
     * inicialização; quem chama mostra o motivo e a sessão/chat
     * seguem intactos.
     */
    suspend fun join(listenOnly: Boolean, iceServers: List<VoiceIceServer>)

    /** Sai da voz (bye + fecha pares). Idempotente. */
    fun leave()

    /** Mute mestre local; avisa os pares com mute-state. */
    fun setMuted(muted: Boolean)

    /**
     * Push-to-talk: enquanto [active] (segurando), o microfone abre;
     * soltou, fecha. Quem chama só usa isto no modo PTT e não mistura
     * com [setMuted] ao mesmo tempo.
     */
    fun setPushToTalk(active: Boolean)

    fun setPeerVolume(memberId: String, volume: Float)
    fun setPeerMuted(memberId: String, muted: Boolean)

    /**
     * Tenta de novo um par que falhou (sem conexão direta), sem sair
     * da voz. [iceServers] não-vazio substitui os servidores atuais
     * (credencial renovada ou TURN configurado já dentro da voz);
     * vazio mantém os da entrada.
     */
    fun retryPeer(memberId: String, iceServers: List<VoiceIceServer>)

    /** Membro saiu da sala/presença: derruba o par dele. */
    fun onMemberLeft(memberId: String)

    /** Canal reconectou ou entrou membro novo: reanuncia hello. */
    fun reannounce()
}

/** Transporte de sinalização: hoje o canal Supabase da party, amanhã outro. */
interface SignalingTransport {
    suspend fun send(payload: JsonObject)
    val incoming: Flow<JsonObject>
}

/**
 * Motor de narração de legenda. O TTS do Android é a implementação de
 * reserva/padrão; um motor próprio futuro entra atrás desta interface,
 * com escolha do usuário e fallback pro Android se falhar ou não tiver
 * o idioma.
 */
interface SpeechSynthesizer {
    val speaking: StateFlow<Boolean>

    /** Falso quando o motor não inicializou: a UI mostra o motivo. */
    val available: StateFlow<Boolean>

    fun speak(text: String, languageTag: String?, rate: Float)
    fun stop()
    fun release()
}

/**
 * Dono único do ducking do filme. Prioridade: voz da sala > narração >
 * filme. Enquanto um par fala, o filme cai para [VOICE_DUCK_FRACTION]
 * (cerca de -12 dB, reduz eco e melhora a inteligibilidade); enquanto
 * só a narração fala, vale a fração configurada da narração. Os motores
 * do player (Exo/mpv) registram um listener e aplicam a fração no
 * volume deles, reusando o mecanismo que a narração já usava.
 */
object VoiceAudioSession {
    private val log = Logger.withTag("PartyVoice/Duck")
    const val VOICE_DUCK_FRACTION: Float = 0.25f

    private val _narrationSpeaking = MutableStateFlow(false)
    val narrationSpeaking: StateFlow<Boolean> = _narrationSpeaking.asStateFlow()

    private val _voiceSpeaking = MutableStateFlow(false)
    val voiceSpeaking: StateFlow<Boolean> = _voiceSpeaking.asStateFlow()

    private val _filmDuckFraction = MutableStateFlow(1f)
    val filmDuckFraction: StateFlow<Float> = _filmDuckFraction.asStateFlow()

    private var narrationDuckFraction: Float = 0.3f
    private val listeners = MutableStateFlow<List<(Float) -> Unit>>(emptyList())

    fun setNarrationSpeaking(speaking: Boolean, duckFraction: Float) {
        narrationDuckFraction = duckFraction.coerceIn(0f, 1f)
        _narrationSpeaking.value = speaking
        recompute()
    }

    fun setVoiceSpeaking(speaking: Boolean) {
        if (_voiceSpeaking.value == speaking) return
        _voiceSpeaking.value = speaking
        // Breadcrumb: quem-fala ligando/desligando e o gatilho do
        // ducking; se algo morrer aqui, o log diz a etapa.
        log.w { "voice speaking=$speaking duck recompute" }
        recompute()
    }

    /** Registra quem aplica a fração no player; devolve o cancelamento. */
    fun addFilmDuckListener(listener: (Float) -> Unit): () -> Unit {
        listeners.update { current -> current + listener }
        runCatching { listener(_filmDuckFraction.value) }
            .onFailure { error -> log.w(error) { "film duck listener failed on register" } }
        return {
            listeners.update { current -> current - listener }
        }
    }

    private fun recompute() {
        val fraction = when {
            _voiceSpeaking.value -> VOICE_DUCK_FRACTION
            _narrationSpeaking.value -> narrationDuckFraction
            else -> 1f
        }
        if (_filmDuckFraction.value == fraction) return
        _filmDuckFraction.value = fraction
        val snapshot = listeners.value
        // Listener que explode (ex.: player acessado na thread
        // errada) nunca derruba voz/sessao/app: isola cada um.
        snapshot.forEach { listener ->
            runCatching { listener(fraction) }
                .onFailure { error -> log.w(error) { "film duck listener failed fraction=$fraction" } }
        }
    }
}

/** Voz da sessão disponível nesta plataforma (Android sim, iOS ainda não). */
internal expect val partyVoiceAvailable: Boolean

/**
 * Cria o motor de voz da plataforma, ou null onde não há (iOS fase 1:
 * não anuncia hello, compatibilidade automática com a sala).
 * [isMember] valida o remetente contra os membros atuais da sala.
 */
internal expect fun createVoiceRoomEngine(
    transport: SignalingTransport,
    selfMemberId: String,
    isMember: (String) -> Boolean,
): VoiceRoomEngine?

/**
 * Pede RECORD_AUDIO só quando o usuário toca para ligar a voz com
 * microfone. [onResult] recebe concedido ou não; negado vira só-ouvir.
 */
@Composable
internal expect fun rememberPartyVoicePermissionRequester(
    onResult: (Boolean) -> Unit,
): () -> Unit

/** FGS mediaPlayback|microphone enquanto a voz está ligada (Android). */
internal expect fun partyVoiceForegroundStart(listenOnly: Boolean)

internal expect fun partyVoiceForegroundStop()
