package com.nuvio.app.features.privatehome

import com.nuvio.app.features.kids.kidsPinHashMatches
import com.nuvio.app.features.kids.kidsPinIsValid
import com.nuvio.app.features.kids.kidsPinWaitSeconds
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.generateProfilePinSalt
import com.nuvio.app.features.profiles.hashProfilePin
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Storage por perfil (a chave ja carrega o perfil ativo). */
internal expect object PrivateHomeStorage {
    fun load(): String?
    fun save(value: String)
    fun clear(profileIndex: Int)
}

/**
 * Estado da home privada do perfil ativo.
 *
 * [config] e [items] persistem. [sessionUnlocked] e so desta sessao:
 * fechar o app, trocar de perfil ou sair da home privada (com
 * lockOnLeave) volta pra travado. [entryRequested] e o pedido de
 * entrada (linha nas configuracoes ou gesto) que a casca do app
 * atende pedindo o PIN e navegando; nao persiste.
 */
internal data class PrivateHomeState(
    val config: PrivateHomeConfig = PrivateHomeConfig(),
    val items: List<PrivateHomeItem> = emptyList(),
    val sessionUnlocked: Boolean = false,
    val entryRequested: Boolean = false,
) {
    /** Escondendo titulos do cofre fora dele. */
    val isActive: Boolean get() = config.isActive

    /** Ativo e sem PIN digitado nesta sessao. */
    val isLocked: Boolean get() = config.isActive && !sessionUnlocked

    /** Chaves do cofre; vazio quando desligado (nada filtra). */
    val vaultKeys: Set<String>
        get() = if (isActive) privateVaultKeys(items) else emptySet()

    fun isPrivate(candidateKeys: Set<String>): Boolean =
        isActive && isPrivateTitle(vaultKeys, candidateKeys)

    fun isPrivateTitle(
        type: String,
        id: String,
        imdbId: String? = null,
        tmdbId: Int? = null,
    ): Boolean = isPrivate(privateTitleKeys(type, id, imdbId, tmdbId))
}

internal enum class PrivatePinResult {
    UNLOCKED,
    WRONG_PIN,
    WAIT,
    NO_PIN,
}

internal object PrivateHomeRepository {
    // Sem ler storage/perfil/plataforma no inicializador: o estado
    // carrega no ensureLoaded (MainActivity) e a cada troca de perfil,
    // igual ao modo infantil.
    private val _state = MutableStateFlow(PrivateHomeState())
    val state: StateFlow<PrivateHomeState> = _state.asStateFlow()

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
        val payload = decodePrivateHomePayload(
            runCatching { PrivateHomeStorage.load() }.getOrNull(),
        )
        _state.value = PrivateHomeState(
            config = payload.config,
            items = payload.items,
            sessionUnlocked = false,
            entryRequested = false,
        )
    }

    private fun persist() {
        val current = _state.value
        runCatching {
            PrivateHomeStorage.save(
                encodePrivateHomePayload(
                    PrivateHomePayload(config = current.config, items = current.items),
                ),
            )
        }
    }

    // transform por ultimo: lambda fora dos parenteses liga nele,
    // nao no persistAfter.
    private fun update(
        persistAfter: Boolean = true,
        transform: (PrivateHomeState) -> PrivateHomeState,
    ) {
        ensureLoaded()
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        if (persistAfter) persist()
    }

    /**
     * Muda opcoes (gesto, esconder entrada, travar ao sair). Com o
     * cofre ligado e travado, nao muda nada: primeiro o PIN. Esconder
     * a entrada forca o gesto ligado, senao nao sobra como entrar.
     */
    fun updateSettings(transform: (PrivateHomeConfig) -> PrivateHomeConfig): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        update { current ->
            val changed = transform(current.config).copy(
                enabled = current.config.enabled,
                pinSalt = current.config.pinSalt,
                pinHash = current.config.pinHash,
                failedPinAttempts = current.config.failedPinAttempts,
                pinLockedUntilEpochMs = current.config.pinLockedUntilEpochMs,
            )
            current.copy(
                config = if (changed.hideSettingsEntry) {
                    changed.copy(gestureEnabled = true)
                } else {
                    changed
                },
            )
        }
        return true
    }

    /**
     * Define/troca o PIN (so salt + hash, reusando o padrao do modo
     * infantil/perfil). Criar o primeiro PIN liga o cofre ja travado.
     * Trocar com o cofre ligado exige a sessao destravada. Esquecer o
     * PIN nao tem recuperacao no app: os titulos seguem escondidos.
     */
    fun setPin(pin: String): Boolean {
        ensureLoaded()
        if (!kidsPinIsValid(pin)) return false
        if (_state.value.isLocked) return false
        val salt = generateProfilePinSalt()
        val hash = hashProfilePin(
            profileIndex = ProfileRepository.activeProfileId,
            salt = salt,
            pin = pin,
        )
        val wasActive = _state.value.isActive
        update { current ->
            current.copy(
                config = current.config.copy(
                    pinSalt = salt,
                    pinHash = hash,
                    enabled = true,
                    failedPinAttempts = 0,
                    pinLockedUntilEpochMs = 0L,
                ),
                // Primeiro PIN: entrega travado. Troca destravado: segue
                // destravado nesta sessao.
                sessionUnlocked = wasActive && current.sessionUnlocked,
            )
        }
        return true
    }

    /**
     * Confere o PIN. Erro soma tentativa e arma a espera crescente
     * (persistida, mesma escala do modo infantil); acerto zera.
     * [unlockSession] falso serve pra autorizar guardar um titulo sem
     * destravar a sessao (segurar o poster fora do cofre).
     */
    fun verifyPin(pin: String, unlockSession: Boolean = true): PrivatePinResult {
        ensureLoaded()
        val config = _state.value.config
        if (!config.hasPin) return PrivatePinResult.NO_PIN
        val now = WatchProgressClock.nowEpochMs()
        if (now < config.pinLockedUntilEpochMs) return PrivatePinResult.WAIT
        val candidate = hashProfilePin(
            profileIndex = ProfileRepository.activeProfileId,
            salt = config.pinSalt,
            pin = pin,
        )
        return if (kidsPinHashMatches(config.pinHash, candidate)) {
            update { current ->
                current.copy(
                    config = current.config.copy(
                        failedPinAttempts = 0,
                        pinLockedUntilEpochMs = 0L,
                    ),
                    sessionUnlocked = current.sessionUnlocked || unlockSession,
                )
            }
            PrivatePinResult.UNLOCKED
        } else {
            val failed = config.failedPinAttempts + 1
            val waitSeconds = kidsPinWaitSeconds(failed)
            update { current ->
                current.copy(
                    config = current.config.copy(
                        failedPinAttempts = failed,
                        pinLockedUntilEpochMs = if (waitSeconds > 0) {
                            now + waitSeconds * 1000L
                        } else {
                            0L
                        },
                    ),
                )
            }
            if (waitSeconds > 0) PrivatePinResult.WAIT else PrivatePinResult.WRONG_PIN
        }
    }

    /** Segundos restantes da espera do PIN (0 = pode tentar). */
    fun pinWaitRemainingSeconds(): Int {
        ensureLoaded()
        val remainingMs = _state.value.config.pinLockedUntilEpochMs -
            WatchProgressClock.nowEpochMs()
        return if (remainingMs <= 0L) 0 else ((remainingMs + 999L) / 1000L).toInt()
    }

    /** Pede a entrada (configuracoes/gesto); a casca pede o PIN e navega. */
    fun requestEntry() {
        ensureLoaded()
        if (!_state.value.isActive) return
        update(persistAfter = false) { it.copy(entryRequested = true) }
    }

    fun consumeEntryRequest() {
        update(persistAfter = false) { it.copy(entryRequested = false) }
    }

    /**
     * Guarda um titulo no cofre. Exige sessao destravada ou PIN recem
     * conferido pra esta acao ([pinVerified]). Titulo ja no cofre so
     * ganha aliases novos.
     */
    fun addItem(item: PrivateHomeItem, pinVerified: Boolean = false): Boolean {
        ensureLoaded()
        val current = _state.value
        if (!current.isActive) return false
        if (current.isLocked && !pinVerified) return false
        val stamped = if (item.addedAtEpochMs > 0L) {
            item
        } else {
            item.copy(addedAtEpochMs = WatchProgressClock.nowEpochMs())
        }
        update { state -> state.copy(items = upsertPrivateHomeItem(state.items, stamped)) }
        return true
    }

    /**
     * Enriquece aliases de titulo ja privado (detalhes revelaram
     * IMDb/TMDB). Nao guarda titulo novo nem exige sessao: so completa
     * a identidade de quem ja esta escondido.
     */
    fun enrichAliases(item: PrivateHomeItem) {
        ensureLoaded()
        val current = _state.value
        if (!current.isActive) return
        val keys = item.keys.ifEmpty { privateTitleKeys(item.type, item.id) }
        if (!current.isPrivate(keys)) return
        update { state -> state.copy(items = upsertPrivateHomeItem(state.items, item)) }
    }

    /** Tira do cofre (volta a aparecer fora). Exige sessao destravada. */
    fun removeItem(candidateKeys: Set<String>): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        update { state ->
            state.copy(items = removePrivateHomeItem(state.items, candidateKeys))
        }
        return true
    }

    /**
     * Desliga o cofre: os titulos voltam a aparecer fora. PIN e lista
     * ficam guardados pra religar depois; exige sessao destravada.
     */
    fun disable(): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        update { current ->
            current.copy(
                config = current.config.copy(enabled = false),
                sessionUnlocked = false,
                entryRequested = false,
            )
        }
        return true
    }

    /**
     * Exclui a home privada inteira: PIN, opcoes e a lista do cofre
     * somem. Os titulos nao sao apagados de lugar nenhum — eles so
     * estavam escondidos na exibicao, entao voltam a aparecer na home,
     * busca, biblioteca e continuar assistindo como antes. Exige
     * sessao destravada (a tela confirma com o PIN antes de chamar).
     */
    fun deleteVault(): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        update { PrivateHomeState() }
        return true
    }

    /**
     * Remove so o PIN: desliga o cofre e apaga salt/hash. A lista do
     * cofre fica guardada; definir um PIN novo religa e esconde de
     * novo. Exige sessao destravada (a tela confirma com o PIN atual).
     */
    fun removePin(): Boolean {
        ensureLoaded()
        if (_state.value.isLocked) return false
        if (!_state.value.config.hasPin) return false
        update { current ->
            current.copy(
                config = current.config.copy(
                    enabled = false,
                    pinSalt = "",
                    pinHash = "",
                    failedPinAttempts = 0,
                    pinLockedUntilEpochMs = 0L,
                ),
                sessionUnlocked = false,
                entryRequested = false,
            )
        }
        return true
    }

    /** Religa com o PIN ja definido, travado. Sem PIN, nao liga. */
    fun enable(): Boolean {
        ensureLoaded()
        if (!_state.value.config.hasPin) return false
        if (_state.value.isLocked) return false
        update { current ->
            current.copy(
                config = current.config.copy(enabled = true),
                sessionUnlocked = false,
            )
        }
        return true
    }

    /** Trava a sessao de novo sem desligar o cofre. */
    fun lockSession() {
        update(persistAfter = false) {
            it.copy(sessionUnlocked = false, entryRequested = false)
        }
    }

    /** Troca de conta: apaga PIN/config/cofre de todos os perfis. */
    fun clearLocalState() {
        (1..MAX_PROFILES).forEach { profileIndex ->
            runCatching { PrivateHomeStorage.clear(profileIndex) }
        }
        loadedForProfileId = null
        _state.value = PrivateHomeState()
    }
}
