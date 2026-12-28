package com.nuvio.app.features.streams

import com.nuvio.app.core.i18n.localizedBadgeEnterUrl
import com.nuvio.app.core.i18n.localizedBadgeImportFailed
import com.nuvio.app.core.i18n.localizedBadgeImportLimit
import com.nuvio.app.core.i18n.localizedBadgeUrlSchemeInvalid
import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class StreamBadgeSettingsUiState(
    /** Imports + selos do usuario ja somados (pronto p/ casar/exibir). */
    val rules: StreamBadgeRules = StreamBadgeRules(),
    val userFilters: UserStreamFilters = UserStreamFilters(),
    val showFileSizeBadges: Boolean = true,
    val showAddonLogo: Boolean = false,
    val showStreamSearch: Boolean = false,
    val showInPlayer: Boolean = false,
    val playerBadgeSource: String = "",
    val badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    val backgroundMode: StreamBackgroundMode = StreamBackgroundMode.Normal,
)

enum class StreamBackgroundMode {
    Normal,
    Cinematic,
}

enum class StreamBadgePlacement {
    TOP,
    BOTTOM,
}

object StreamBadgeSettingsRepository {
    private val _uiState = MutableStateFlow(StreamBadgeSettingsUiState())
    val uiState: StateFlow<StreamBadgeSettingsUiState> = _uiState.asStateFlow()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private var hasLoaded = false
    private var streamBadgeRules = StreamBadgeRules()
    private var userStreamFilters = UserStreamFilters()
    private var showFileSizeBadges = true
    private var showAddonLogo = false
    private var showStreamSearch = false
    private var showInPlayer = false
    private var playerBadgeSource = ""
    private var badgePlacement = StreamBadgePlacement.BOTTOM
    private var backgroundMode = StreamBackgroundMode.Normal

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun clearLocalState() {
        hasLoaded = false
        streamBadgeRules = StreamBadgeRules()
        userStreamFilters = UserStreamFilters()
        showFileSizeBadges = true
        showAddonLogo = false
        showStreamSearch = false
        showInPlayer = false
        playerBadgeSource = ""
        badgePlacement = StreamBadgePlacement.BOTTOM
        backgroundMode = StreamBackgroundMode.Normal
        _uiState.value = StreamBadgeSettingsUiState()
    }

    fun snapshot(): StreamBadgeRules {
        ensureLoaded()
        return _uiState.value.rules
    }

    fun userFiltersSnapshot(): UserStreamFilters {
        ensureLoaded()
        return userStreamFilters
    }

    fun upsertUserQuickFilter(filter: UserQuickFilter) {
        ensureLoaded()
        val next = userStreamFilters.upsertQuickFilter(filter)
        if (next == userStreamFilters) return
        userStreamFilters = next
        saveUserStreamFilters()
        publish()
    }

    fun deleteUserQuickFilter(id: String) {
        ensureLoaded()
        val next = userStreamFilters.deleteQuickFilter(id)
        if (next == userStreamFilters) return
        userStreamFilters = next
        saveUserStreamFilters()
        publish()
    }

    fun upsertUserStreamBadge(badge: UserStreamBadge) {
        ensureLoaded()
        val next = userStreamFilters.upsertBadge(badge)
        if (next == userStreamFilters) return
        userStreamFilters = next
        saveUserStreamFilters()
        publish()
    }

    fun deleteUserStreamBadge(id: String) {
        ensureLoaded()
        val next = userStreamFilters.deleteBadge(id)
        if (next == userStreamFilters) return
        userStreamFilters = next
        saveUserStreamFilters()
        publish()
    }

    fun showFileSizeBadgesSnapshot(): Boolean {
        ensureLoaded()
        return _uiState.value.showFileSizeBadges
    }

    fun badgePlacementSnapshot(): StreamBadgePlacement {
        ensureLoaded()
        return _uiState.value.badgePlacement
    }

    suspend fun importStreamBadgeRulesFromUrl(url: String): StreamBadgeImportResult {
        ensureLoaded()
        val normalizedUrl = url.trim()
        if (normalizedUrl.isBlank()) {
            return StreamBadgeImportResult.Error(localizedBadgeEnterUrl())
        }
        if (!normalizedUrl.startsWith("https://", ignoreCase = true) &&
            !normalizedUrl.startsWith("http://", ignoreCase = true)
        ) {
            return StreamBadgeImportResult.Error(localizedBadgeUrlSchemeInvalid())
        }

        return try {
            val currentRules = streamBadgeRules.normalized()
            val isExistingImport = currentRules.imports.any { import ->
                import.sourceUrl.equals(normalizedUrl, ignoreCase = true)
            }
            if (!isExistingImport && currentRules.imports.size >= STREAM_BADGE_IMPORT_LIMIT) {
                return StreamBadgeImportResult.Error(localizedBadgeImportLimit(STREAM_BADGE_IMPORT_LIMIT))
            }
            val payload = httpGetText(normalizedUrl)
            val parsedImport = StreamBadgeRulesParser.parse(
                sourceUrl = normalizedUrl,
                payload = payload,
            )
            streamBadgeRules = currentRules.upsert(parsedImport, activate = true)
            saveStreamBadgeRules()
            publish()
            StreamBadgeImportResult.Success(streamBadgeRules)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            StreamBadgeImportResult.Error(error.message ?: localizedBadgeImportFailed())
        }
    }

    fun setActiveStreamBadgeRulesSource(sourceUrl: String) {
        ensureLoaded()
        val currentRules = streamBadgeRules.normalized()
        val nextRules = currentRules.setActiveSource(sourceUrl)
        if (nextRules == currentRules) return
        streamBadgeRules = nextRules
        saveStreamBadgeRules()
        publish()
    }

    fun deleteStreamBadgeRulesSource(sourceUrl: String) {
        ensureLoaded()
        val currentRules = streamBadgeRules.normalized()
        val nextRules = currentRules.removeSource(sourceUrl)
        if (nextRules == currentRules) return
        streamBadgeRules = nextRules
        saveStreamBadgeRules()
        publish()
    }

    fun setShowFileSizeBadges(enabled: Boolean) {
        ensureLoaded()
        if (showFileSizeBadges == enabled) return
        showFileSizeBadges = enabled
        StreamBadgeSettingsStorage.saveShowFileSizeBadges(enabled)
        publish()
    }

    fun setShowAddonLogo(enabled: Boolean) {
        ensureLoaded()
        if (showAddonLogo == enabled) return
        showAddonLogo = enabled
        StreamBadgeSettingsStorage.saveShowAddonLogo(enabled)
        publish()
    }

    fun setShowStreamSearch(enabled: Boolean) {
        ensureLoaded()
        if (showStreamSearch == enabled) return
        showStreamSearch = enabled
        StreamBadgeSettingsStorage.saveShowStreamSearch(enabled)
        publish()
    }

    fun setShowInPlayer(enabled: Boolean) {
        ensureLoaded()
        if (showInPlayer == enabled) return
        showInPlayer = enabled
        StreamBadgeSettingsStorage.saveShowInPlayer(enabled)
        publish()
    }

    fun setPlayerBadgeSource(source: String) {
        ensureLoaded()
        if (playerBadgeSource == source) return
        playerBadgeSource = source
        StreamBadgeSettingsStorage.savePlayerBadgeSource(source)
        publish()
    }

    fun setBadgePlacement(placement: StreamBadgePlacement) {
        ensureLoaded()
        if (badgePlacement == placement) return
        badgePlacement = placement
        StreamBadgeSettingsStorage.saveStreamBadgePlacement(placement.name)
        publish()
    }

    fun setBackgroundMode(mode: StreamBackgroundMode) {
        ensureLoaded()
        if (backgroundMode == mode) return
        backgroundMode = mode
        StreamBadgeSettingsStorage.saveStreamBackgroundMode(mode.name.lowercase())
        publish()
    }

    private fun loadFromDisk() {
        hasLoaded = true
        val storedRules = parseStreamBadgeRules(StreamBadgeSettingsStorage.loadStreamBadgeRules())
        val legacyRules = if (storedRules == null) {
            parseStreamBadgeRules(StreamBadgeSettingsStorage.loadLegacyDebridStreamBadgeRules())
        } else {
            null
        }
        // Imports gravados nao carregam selos do usuario (campo separado);
        // zera por seguranca p/ nunca duplicar na injecao do publish().
        streamBadgeRules = (storedRules ?: legacyRules ?: StreamBadgeRules())
            .copy(userBadges = emptyList())
        userStreamFilters = parseUserStreamFilters(StreamBadgeSettingsStorage.loadUserStreamFilters())
        showFileSizeBadges = StreamBadgeSettingsStorage.loadShowFileSizeBadges() ?: true
        showAddonLogo = StreamBadgeSettingsStorage.loadShowAddonLogo() ?: false
        showStreamSearch = StreamBadgeSettingsStorage.loadShowStreamSearch() ?: false
        showInPlayer = StreamBadgeSettingsStorage.loadShowInPlayer() ?: false
        playerBadgeSource = StreamBadgeSettingsStorage.loadPlayerBadgeSource().orEmpty()
        backgroundMode = StreamBadgeSettingsStorage.loadStreamBackgroundMode()
            ?.let { storedMode -> StreamBackgroundMode.entries.firstOrNull { it.name.equals(storedMode, ignoreCase = true) } }
            ?: StreamBackgroundMode.Normal
        badgePlacement = StreamBadgeSettingsStorage.loadStreamBadgePlacement()
            ?.let { storedPlacement ->
                StreamBadgePlacement.entries.firstOrNull { placement ->
                    placement.name.equals(storedPlacement, ignoreCase = true)
                }
            }
            ?: StreamBadgePlacement.BOTTOM
        if (legacyRules != null) {
            saveStreamBadgeRules()
            StreamBadgeSettingsStorage.clearLegacyDebridStreamBadgeRules()
        }
        publish()
    }

    private fun publish() {
        _uiState.value = StreamBadgeSettingsUiState(
            rules = streamBadgeRules.copy(userBadges = userStreamFilters.badges),
            userFilters = userStreamFilters,
            showFileSizeBadges = showFileSizeBadges,
            showAddonLogo = showAddonLogo,
            showStreamSearch = showStreamSearch,
            showInPlayer = showInPlayer,
            playerBadgeSource = playerBadgeSource,
            badgePlacement = badgePlacement,
            backgroundMode = backgroundMode,
        )
    }

    private fun saveUserStreamFilters() {
        val normalizedFilters = userStreamFilters.normalized()
        val payload = if (normalizedFilters.isEmpty) {
            ""
        } else {
            json.encodeToString(normalizedFilters)
        }
        StreamBadgeSettingsStorage.saveUserStreamFilters(payload)
    }

    private fun parseUserStreamFilters(value: String?): UserStreamFilters {
        if (value.isNullOrBlank()) return UserStreamFilters()
        return try {
            json.decodeFromString<UserStreamFilters>(value).normalized()
        } catch (_: SerializationException) {
            UserStreamFilters()
        } catch (_: IllegalArgumentException) {
            UserStreamFilters()
        }
    }

    private fun saveStreamBadgeRules() {
        // Nunca grava selos do usuario junto dos imports (JSON separado).
        val normalizedRules = streamBadgeRules.copy(userBadges = emptyList()).normalized()
        val payload = if (normalizedRules.hasImport) {
            json.encodeToString(normalizedRules)
        } else {
            ""
        }
        StreamBadgeSettingsStorage.saveStreamBadgeRules(payload)
    }

    private fun parseStreamBadgeRules(value: String?): StreamBadgeRules? {
        if (value.isNullOrBlank()) return null
        val decodedRules = try {
            json.decodeFromString<StreamBadgeRules>(value).normalized()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (decodedRules?.hasImport == true) return decodedRules

        val legacyRules = try {
            json.decodeFromString<LegacyStreamBadgeRules>(value)
                .toBadgeRules()
                .normalized()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        return legacyRules?.takeIf { it.hasImport } ?: decodedRules
    }
}

@Serializable
private data class LegacyStreamBadgeRules(
    val sourceUrl: String = "",
    val filters: List<StreamBadgeFilter> = emptyList(),
    val groups: List<StreamBadgeGroup> = emptyList(),
) {
    fun toBadgeRules(): StreamBadgeRules =
        StreamBadgeRules(
            imports = listOf(
                StreamBadgeImport(
                    sourceUrl = sourceUrl,
                    filters = filters,
                    groups = groups,
                ),
            ),
        )
}
