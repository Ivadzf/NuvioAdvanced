package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Storage por perfil (a chave ja carrega o perfil ativo). */
internal expect object DiscoveryPreferencesStorage {
    fun load(): String?
    fun save(value: String)
    fun clear(profileIndex: Int)
}

/**
 * Preferencias de descoberta do perfil ativo: generos bloqueados,
 * fileira Picked for you ligada/desligada e feedback Like/Not for me.
 * Tudo local, por perfil; trocar de perfil relê o storage dele.
 */
internal object DiscoveryPreferencesRepository {
    // Sem ler storage/perfil/plataforma no inicializador: o estado
    // carrega no ensureLoaded e a cada troca de perfil.
    private val _state = MutableStateFlow(DiscoveryPreferences())
    val state: StateFlow<DiscoveryPreferences> = _state.asStateFlow()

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
        _state.value = decodeDiscoveryPreferences(
            runCatching { DiscoveryPreferencesStorage.load() }.getOrNull(),
        )
    }

    private fun update(transform: (DiscoveryPreferences) -> DiscoveryPreferences) {
        ensureLoaded()
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        runCatching {
            DiscoveryPreferencesStorage.save(encodeDiscoveryPreferences(next))
        }
    }

    fun setPickedForYouEnabled(enabled: Boolean) {
        update { it.copy(pickedForYouEnabled = enabled) }
    }

    fun toggleBlockedGenre(genre: DiscoveryGenre) {
        update { current ->
            val next = if (genre.key in current.blockedGenreKeys) {
                current.blockedGenreKeys - genre.key
            } else {
                current.blockedGenreKeys + genre.key
            }
            current.copy(blockedGenreKeys = next)
        }
    }

    /**
     * Like/Not for me num titulo da fileira. Avaliar de novo troca o
     * voto; o genero declarado fica guardado p/ alimentar o gosto
     * mesmo quando o titulo sai dos catalogos.
     */
    fun setFeedback(item: MetaPreview, liked: Boolean) {
        val key = item.stableKey()
        update { current ->
            val entry = DiscoveryFeedbackEntry(
                key = key,
                type = item.type,
                id = item.id,
                name = item.name,
                genreKeys = discoveryGenresOf(item.genres).map { it.key },
                liked = liked,
                updatedAtEpochMs = WatchProgressClock.nowEpochMs(),
            )
            current.copy(
                feedback = (current.feedback.filterNot { it.key == key } + entry)
                    .takeLast(DiscoveryFeedbackMaxEntries),
            )
        }
    }

    /** Apaga so o feedback (Like/Not for me); generos bloqueados ficam. */
    fun clearFeedback() {
        update { it.copy(feedback = emptyList()) }
    }

    /** Troca de conta: apaga as preferencias de todos os perfis. */
    fun clearLocalState() {
        (1..MAX_PROFILES).forEach { profileIndex ->
            runCatching { DiscoveryPreferencesStorage.clear(profileIndex) }
        }
        loadedForProfileId = null
        _state.value = DiscoveryPreferences()
    }
}
