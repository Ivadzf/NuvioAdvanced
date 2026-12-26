package com.nuvio.app.features.tmdb

import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.player.DeviceLanguagePreferences
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.AppLanguage
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TmdbSettingsRepository {
    private val _uiState = MutableStateFlow(TmdbSettings())
    val uiState: StateFlow<TmdbSettings> = _uiState.asStateFlow()

    private var hasLoaded = false

    private var enabled = false
    private var apiKey = ""
    private var language = "en"
    private var useTrailers = true
    private var useArtwork = true
    private var useBasicInfo = true
    private var useDetails = true
    private var useCredits = true
    private var useProductions = true
    private var useNetworks = true
    private var useEpisodes = true
    private var useEpisodeRatings = true
    private var useSeasonPosters = true
    private var useMoreLikeThis = true
    private var useCollections = true
    private var useForYouRows = true
    private var titleLanguage = TmdbTitleLanguage.APP
    private var keyNoticeSeen = false

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun snapshot(): TmdbSettings {
        ensureLoaded()
        return _uiState.value
    }

    fun effectiveApiKey(): String = snapshot().apiKey.ifBlank { TmdbConfig.API_KEY }

    /**
     * Aviso de primeira vez da chave TMDB: só p/ quem ainda não viu e não tem
     * chave nenhuma (nem pessoal, nem do build). Dispensar ou ir pras
     * configurações marca como visto p/ sempre (por perfil).
     */
    fun shouldShowKeyNotice(): Boolean {
        ensureLoaded()
        return !keyNoticeSeen && effectiveApiKey().isBlank()
    }

    fun markKeyNoticeSeen() {
        ensureLoaded()
        if (keyNoticeSeen) return
        keyNoticeSeen = true
        TmdbSettingsStorage.saveKeyNoticeSeen(true)
    }

    fun setEnabled(value: Boolean) {
        ensureLoaded()
        if (enabled == value) return
        enabled = value
        publish()
        TmdbSettingsStorage.saveEnabled(value)
    }

    fun setApiKey(value: String) {
        ensureLoaded()
        val normalized = value.trim()
        // Chave colocada = enriquecimento acende, sem segundo interruptor
        // escondido. Desligar depois no interruptor continua valendo até a
        // chave ser salva de novo.
        val shouldEnable = normalized.isNotBlank() && !enabled
        if (apiKey == normalized && !shouldEnable) return
        apiKey = normalized
        if (shouldEnable) enabled = true
        publish()
        TmdbSettingsStorage.saveApiKey(normalized)
        if (shouldEnable) TmdbSettingsStorage.saveEnabled(true)
        invalidateMetadata()
    }

    fun setLanguage(value: String) {
        ensureLoaded()
        val normalized = normalizeLanguage(value)
        // Salvar mesmo quando igual ao padrão atual: a escolha manual fica
        // persistida e não é sobrescrita se o idioma do app mudar depois.
        TmdbSettingsStorage.saveLanguage(normalized)
        if (language == normalized) return
        language = normalized
        publish()
    }

    fun setUseTrailers(value: Boolean) = setBoolean(
        current = useTrailers,
        next = value,
        update = { useTrailers = it },
        persist = TmdbSettingsStorage::saveUseTrailers,
    )

    fun setUseArtwork(value: Boolean) = setBoolean(
        current = useArtwork,
        next = value,
        update = { useArtwork = it },
        persist = TmdbSettingsStorage::saveUseArtwork,
    )

    fun setUseBasicInfo(value: Boolean) = setBoolean(
        current = useBasicInfo,
        next = value,
        update = { useBasicInfo = it },
        persist = TmdbSettingsStorage::saveUseBasicInfo,
    )

    fun setUseDetails(value: Boolean) = setBoolean(
        current = useDetails,
        next = value,
        update = { useDetails = it },
        persist = TmdbSettingsStorage::saveUseDetails,
    )

    fun setUseCredits(value: Boolean) = setBoolean(
        current = useCredits,
        next = value,
        update = { useCredits = it },
        persist = TmdbSettingsStorage::saveUseCredits,
    )

    fun setUseProductions(value: Boolean) = setBoolean(
        current = useProductions,
        next = value,
        update = { useProductions = it },
        persist = TmdbSettingsStorage::saveUseProductions,
    )

    fun setUseNetworks(value: Boolean) = setBoolean(
        current = useNetworks,
        next = value,
        update = { useNetworks = it },
        persist = TmdbSettingsStorage::saveUseNetworks,
    )

    fun setUseEpisodes(value: Boolean) = setBoolean(
        current = useEpisodes,
        next = value,
        update = { useEpisodes = it },
        persist = TmdbSettingsStorage::saveUseEpisodes,
    )

    fun setUseEpisodeRatings(value: Boolean) {
        ensureLoaded()
        if (useEpisodeRatings == value) return
        useEpisodeRatings = value
        publish()
        TmdbSettingsStorage.saveUseEpisodeRatings(value)
        invalidateEpisodeRatingMetadata()
    }

    fun setUseSeasonPosters(value: Boolean) = setBoolean(
        current = useSeasonPosters,
        next = value,
        update = { useSeasonPosters = it },
        persist = TmdbSettingsStorage::saveUseSeasonPosters,
    )

    fun setUseMoreLikeThis(value: Boolean) = setBoolean(
        current = useMoreLikeThis,
        next = value,
        update = { useMoreLikeThis = it },
        persist = TmdbSettingsStorage::saveUseMoreLikeThis,
    )

    fun setUseCollections(value: Boolean) = setBoolean(
        current = useCollections,
        next = value,
        update = { useCollections = it },
        persist = TmdbSettingsStorage::saveUseCollections,
    )

    fun setUseForYouRows(value: Boolean) = setBoolean(
        current = useForYouRows,
        next = value,
        update = { useForYouRows = it },
        persist = TmdbSettingsStorage::saveUseForYouRows,
    )

    fun setTitleLanguage(value: TmdbTitleLanguage) {
        ensureLoaded()
        if (titleLanguage == value) return
        titleLanguage = value
        publish()
        TmdbSettingsStorage.saveTitleLanguage(value.storageId)
        TmdbMetadataService.clearEnrichmentCache()
        invalidateMetadata()
    }

    private fun setBoolean(
        current: Boolean,
        next: Boolean,
        update: (Boolean) -> Unit,
        persist: (Boolean) -> Unit,
    ) {
        ensureLoaded()
        if (current == next) return
        update(next)
        publish()
        persist(next)
    }

    private fun loadFromDisk() {
        val wasLoaded = hasLoaded
        val previousApiKey = apiKey
        val previousUseEpisodeRatings = useEpisodeRatings
        hasLoaded = true
        apiKey = TmdbSettingsStorage.loadApiKey()?.trim().orEmpty()
        // Sem escolha salva, quem já tem chave (pessoal ou do build) nasce
        // com o enriquecimento ligado; desligar explicitamente é respeitado.
        enabled = TmdbSettingsStorage.loadEnabled()
            ?: apiKey.ifBlank { TmdbConfig.API_KEY }.isNotBlank()
        keyNoticeSeen = TmdbSettingsStorage.loadKeyNoticeSeen() ?: false
        // Sem escolha salva (loadLanguage null — o padrão antigo "en" nunca
        // era persistido), o idioma do TMDB segue o idioma do app/perfil e
        // é recalculado a cada carga, sem gravar nada. Escolha manual salva
        // continua mandando.
        val storedLanguage = TmdbSettingsStorage.loadLanguage()
        language = if (storedLanguage == null) {
            defaultTmdbLanguage(
                appLanguage = AppLanguage.fromCode(ThemeSettingsStorage.loadSelectedAppLanguage()),
                deviceLanguageCodes = DeviceLanguagePreferences.preferredLanguageCodes(),
            )
        } else {
            normalizeLanguage(storedLanguage)
        }
        useTrailers = TmdbSettingsStorage.loadUseTrailers() ?: true
        useArtwork = TmdbSettingsStorage.loadUseArtwork() ?: true
        useBasicInfo = TmdbSettingsStorage.loadUseBasicInfo() ?: true
        useDetails = TmdbSettingsStorage.loadUseDetails() ?: true
        useCredits = TmdbSettingsStorage.loadUseCredits() ?: true
        useProductions = TmdbSettingsStorage.loadUseProductions() ?: true
        useNetworks = TmdbSettingsStorage.loadUseNetworks() ?: true
        useEpisodes = TmdbSettingsStorage.loadUseEpisodes() ?: true
        useEpisodeRatings = TmdbSettingsStorage.loadUseEpisodeRatings() ?: true
        useSeasonPosters = TmdbSettingsStorage.loadUseSeasonPosters() ?: true
        useMoreLikeThis = TmdbSettingsStorage.loadUseMoreLikeThis() ?: true
        useCollections = TmdbSettingsStorage.loadUseCollections() ?: true
        useForYouRows = TmdbSettingsStorage.loadUseForYouRows() ?: true
        titleLanguage = TmdbTitleLanguage.fromStorageId(TmdbSettingsStorage.loadTitleLanguage())
        publish()
        if (wasLoaded && previousApiKey != apiKey) {
            invalidateMetadata()
        }
        if (wasLoaded && previousUseEpisodeRatings != useEpisodeRatings) {
            invalidateEpisodeRatingMetadata()
        }
    }

    private fun publish() {
        _uiState.value = TmdbSettings(
            enabled = enabled,
            apiKey = apiKey,
            language = language,
            useTrailers = useTrailers,
            useArtwork = useArtwork,
            useBasicInfo = useBasicInfo,
            useDetails = useDetails,
            useCredits = useCredits,
            useProductions = useProductions,
            useNetworks = useNetworks,
            useEpisodes = useEpisodes,
            useEpisodeRatings = useEpisodeRatings,
            useSeasonPosters = useSeasonPosters,
            useMoreLikeThis = useMoreLikeThis,
            useCollections = useCollections,
            useForYouRows = useForYouRows,
            titleLanguage = titleLanguage,
        )
    }

    private fun invalidateMetadata() {
        MetaDetailsRepository.clear()
        ContinueWatchingEnrichmentCache.clearAll(ProfileRepository.activeProfileId)
    }

    private fun invalidateEpisodeRatingMetadata() {
        MetaDetailsRepository.clear()
    }
}

internal fun normalizeLanguage(value: String?): String {
    val trimmed = value?.trim()?.replace('_', '-') ?: return ""
    return trimmed.takeIf { it.isNotBlank() } ?: ""
}

/**
 * Idioma padrão do TMDB quando a pessoa nunca escolheu um: segue o idioma
 * do app (opção "aparelho" resolve pelo locale do aparelho), mapeado p/
 * código que o TMDB aceita. Idioma sem mapa cai em inglês.
 */
internal fun defaultTmdbLanguage(
    appLanguage: AppLanguage,
    deviceLanguageCodes: List<String>,
): String {
    if (appLanguage != AppLanguage.DEVICE) {
        return tmdbLanguageCode(appLanguage.code) ?: "en"
    }
    return deviceLanguageCodes.firstNotNullOfOrNull(::tmdbLanguageCode) ?: "en"
}

private val tmdbSupportedLanguages = setOf(
    "ar", "bg", "bn", "ca", "cs", "da", "de", "el", "en", "es", "et",
    "fa", "fi", "fil", "fr", "he", "hi", "hr", "hu", "id", "it", "ja",
    "ko", "lt", "lv", "ms", "nb", "nl", "pl", "pt", "ro", "ru", "sk",
    "sl", "sr", "sv", "ta", "te", "th", "tr", "uk", "ur", "vi", "zh",
)

internal fun tmdbLanguageCode(tag: String): String? {
    val parts = tag.trim().replace('_', '-').split('-').filter { it.isNotBlank() }
    if (parts.isEmpty()) return null
    // Códigos legados do Android/Java p/ os atuais que o TMDB usa.
    val language = when (val raw = parts[0].lowercase()) {
        "iw" -> "he"
        "in" -> "id"
        "no", "nn" -> "nb"
        else -> raw
    }
    if (language !in tmdbSupportedLanguages) return null
    val script = parts.getOrNull(1)?.takeIf { it.length == 4 }
        ?.lowercase()?.replaceFirstChar { it.uppercase() }
    val region = parts.firstOrNull { it.length == 2 && it != parts[0] }?.uppercase()
    return when {
        // TMDB não aceita zh-Hant/zh solto: tradicional vira zh-TW e o
        // restante zh-CN.
        language == "zh" && (script == "Hant" || region in setOf("TW", "HK", "MO")) -> "zh-TW"
        language == "zh" -> "zh-CN"
        // Região só onde muda o metadado de verdade (pt-BR ≠ pt-PT);
        // o resto vai só o idioma, como já era com "en".
        language == "pt" && region == "BR" -> "pt-BR"
        else -> language
    }
}
