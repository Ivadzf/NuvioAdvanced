package com.nuvio.app.features.kids

import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.generateProfilePinSalt
import com.nuvio.app.features.profiles.hashProfilePin
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Storage por perfil (a chave ja carrega o perfil ativo). */
internal expect object KidsModeStorage {
    fun load(): String?
    fun save(value: String)
    fun clear(profileIndex: Int)
}

/**
 * Estado do modo infantil do perfil ativo.
 *
 * [config] e o que persiste. [sessionUnlocked] e so desta sessao: o
 * adulto digitou o PIN pra mudar configuracao ou abrir as areas
 * sensiveis, mas o filtro continua valendo ate ele SAIR do modo
 * (desligar). Fechar o app volta pra travado.
 */
internal data class KidsModeState(
    val config: KidsModeConfig = KidsModeConfig(),
    val sessionUnlocked: Boolean = false,
) {
    /** Filtrando conteudo agora. */
    val isActive: Boolean get() = config.isActive

    /** Travado pra crianca: filtrando e sem PIN digitado nesta sessao. */
    val isLocked: Boolean get() = config.isActive && !sessionUnlocked
}

internal enum class KidsPinResult {
    UNLOCKED,
    WRONG_PIN,
    WAIT,
    NO_PIN,
}

internal object KidsModeRepository {
    // Sem ler storage/perfil/plataforma no inicializador: o estado
    // carrega no ensureLoaded (MainActivity) e a cada troca de perfil.
    private val _state = MutableStateFlow(KidsModeState())
    val state: StateFlow<KidsModeState> = _state.asStateFlow()

    private var loadedForProfileId: Int? = null

    fun ensureLoaded() {
        val profileId = ProfileRepository.activeProfileId
        if (loadedForProfileId == profileId) return
        reload()
    }

    /** A chave de storage ja e por perfil; sem reler, vazava entre perfis. */
    fun onProfileChanged() {
        reload()
    }

    private fun reload() {
        loadedForProfileId = ProfileRepository.activeProfileId
        val config = decodeKidsModeConfig(
            runCatching { KidsModeStorage.load() }.getOrNull(),
        )
        _state.value = KidsModeState(config = config, sessionUnlocked = false)
    }

    private fun persist(config: KidsModeConfig) {
        runCatching { KidsModeStorage.save(encodeKidsModeConfig(config)) }
    }

    private fun updateConfig(transform: (KidsModeConfig) -> KidsModeConfig) {
        ensureLoaded()
        val next = transform(_state.value.config)
        if (next == _state.value.config) return
        _state.value = _state.value.copy(config = next)
        persist(next)
    }

    /**
     * Muda a configuracao (teto, packs, palavras). Com o modo ligado e
     * travado, nao muda nada: primeiro o PIN (sessao destravada).
     * Desligado, o adulto configura livremente antes de ativar.
     */
    fun updateSettings(transform: (KidsModeConfig) -> KidsModeConfig): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        updateConfig { current ->
            // Ligar/desligar e PIN nao passam por aqui.
            transform(current).copy(
                enabled = current.enabled,
                pinSalt = current.pinSalt,
                pinHash = current.pinHash,
                failedPinAttempts = current.failedPinAttempts,
                pinLockedUntilEpochMs = current.pinLockedUntilEpochMs,
            )
        }
        return true
    }

    /**
     * Define/troca o PIN (guarda so salt + hash) e, se [activate],
     * liga o modo ja travado pra entregar o aparelho. Trocar o PIN com
     * o modo ligado exige a sessao destravada.
     */
    fun setPin(pin: String, activate: Boolean): Boolean {
        ensureLoaded()
        if (!kidsPinIsValid(pin)) return false
        if (_state.value.isLocked) return false
        val salt = generateProfilePinSalt()
        val hash = hashProfilePin(
            profileIndex = ProfileRepository.activeProfileId,
            salt = salt,
            pin = pin,
        )
        updateConfig { current ->
            current.copy(
                pinSalt = salt,
                pinHash = hash,
                enabled = if (activate) true else current.enabled,
                failedPinAttempts = 0,
                pinLockedUntilEpochMs = 0L,
            )
        }
        if (activate) {
            _state.value = _state.value.copy(sessionUnlocked = false)
        }
        return true
    }

    /** Liga com o PIN ja definido, travado. Sem PIN, nao liga. */
    fun activate(): Boolean {
        ensureLoaded()
        if (!_state.value.config.hasPin) return false
        if (_state.value.isLocked) return false
        updateConfig { it.copy(enabled = true) }
        _state.value = _state.value.copy(sessionUnlocked = false)
        return true
    }

    /**
     * Confere o PIN. Erro soma tentativa e arma a espera crescente
     * (persistida); acerto zera e destrava a sessao (o filtro continua
     * ate sair do modo). O PIN nunca vai pra log nem pra disco.
     */
    fun verifyPin(pin: String): KidsPinResult {
        ensureLoaded()
        val config = _state.value.config
        if (!config.hasPin) return KidsPinResult.NO_PIN
        val now = WatchProgressClock.nowEpochMs()
        if (now < config.pinLockedUntilEpochMs) return KidsPinResult.WAIT
        val candidate = hashProfilePin(
            profileIndex = ProfileRepository.activeProfileId,
            salt = config.pinSalt,
            pin = pin,
        )
        return if (kidsPinHashMatches(config.pinHash, candidate)) {
            updateConfig {
                it.copy(failedPinAttempts = 0, pinLockedUntilEpochMs = 0L)
            }
            _state.value = _state.value.copy(sessionUnlocked = true)
            KidsPinResult.UNLOCKED
        } else {
            val failed = config.failedPinAttempts + 1
            val waitSeconds = kidsPinWaitSeconds(failed)
            updateConfig {
                it.copy(
                    failedPinAttempts = failed,
                    pinLockedUntilEpochMs = if (waitSeconds > 0) {
                        now + waitSeconds * 1000L
                    } else {
                        0L
                    },
                )
            }
            if (waitSeconds > 0) KidsPinResult.WAIT else KidsPinResult.WRONG_PIN
        }
    }

    /** Segundos restantes da espera do PIN (0 = pode tentar). */
    fun pinWaitRemainingSeconds(): Int {
        ensureLoaded()
        val remainingMs = _state.value.config.pinLockedUntilEpochMs -
            WatchProgressClock.nowEpochMs()
        return if (remainingMs <= 0L) 0 else ((remainingMs + 999L) / 1000L).toInt()
    }

    /** Sai do modo (desliga o filtro). Exige sessao destravada pelo PIN. */
    fun exitKidsMode(): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        updateConfig { it.copy(enabled = false) }
        _state.value = _state.value.copy(sessionUnlocked = false)
        return true
    }

    /** Troca de conta: apaga PIN/config de todos os perfis. */
    fun clearLocalState() {
        (1..MAX_PROFILES).forEach { profileIndex ->
            runCatching { KidsModeStorage.clear(profileIndex) }
        }
        loadedForProfileId = null
        _state.value = KidsModeState()
    }

    /** Trava a sessao de novo sem sair do modo. */
    fun lockSession() {
        _state.value = _state.value.copy(sessionUnlocked = false)
    }
}
