package com.nuvio.app.features.tmdb

import android.app.Application
import android.content.Context
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.sync.encodeSyncBoolean
import com.nuvio.app.core.sync.encodeSyncString
import com.nuvio.app.features.settings.AppLanguage
import kotlinx.serialization.json.buildJsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TmdbSettingsRepositoryTest {
    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_tmdb_settings", Context.MODE_PRIVATE).edit().clear().commit()
        TmdbSettingsStorage.initialize(context)
        TmdbSettingsRepository.onProfileChanged()
    }

    @AfterTest
    fun clearState() {
        initialize()
    }

    @Test
    fun enrichmentCanBeEnabledAndReloadedWithoutAPersonalKey() {
        assertFalse(TmdbSettingsRepository.snapshot().enabled)

        TmdbSettingsRepository.setEnabled(true)
        TmdbSettingsRepository.onProfileChanged()

        val settings = TmdbSettingsRepository.snapshot()
        assertTrue(settings.enabled)
        assertEquals("", settings.apiKey)
        assertTrue(TmdbSettingsRepository.effectiveApiKey() == TmdbConfig.API_KEY)
        assertNull(TmdbSettingsStorage.exportToSyncPayload()["tmdb_api_key"])
    }

    @Test
    fun savedPersonalKeyOverridesBundledKeyAndSurvivesReload() {
        TmdbSettingsRepository.setApiKey("  personal-key  ")
        TmdbSettingsRepository.onProfileChanged()

        assertEquals("personal-key", TmdbSettingsRepository.snapshot().apiKey)
        assertEquals("personal-key", TmdbSettingsRepository.effectiveApiKey())
        // Chave colocada acende o enriquecimento sem segundo interruptor.
        assertTrue(TmdbSettingsRepository.snapshot().enabled)
        assertNull(TmdbSettingsStorage.exportToSyncPayload()["tmdb_api_key"])
    }

    @Test
    fun clearingPersonalKeyRestoresBundledKeyWithoutDisablingEnrichment() {
        TmdbSettingsRepository.setEnabled(true)
        TmdbSettingsRepository.setApiKey("personal-key")
        TmdbSettingsRepository.setApiKey("  ")
        TmdbSettingsRepository.onProfileChanged()

        assertEquals("", TmdbSettingsRepository.snapshot().apiKey)
        assertTrue(TmdbSettingsRepository.effectiveApiKey() == TmdbConfig.API_KEY)
        assertTrue(TmdbSettingsRepository.snapshot().enabled)
    }

    @Test
    fun legacyPersonalKeysAreRestoredAndExcludedFromSync() {
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("nuvio_tmdb_settings", Context.MODE_PRIVATE)
            .edit()
            .putString(ProfileScopedKey.of("tmdb_api_key"), "legacy-personal-key")
            .commit()
        TmdbSettingsRepository.onProfileChanged()
        TmdbSettingsRepository.setEnabled(true)
        TmdbSettingsRepository.onProfileChanged()

        assertTrue(TmdbSettingsRepository.snapshot().enabled)
        assertEquals("legacy-personal-key", TmdbSettingsRepository.effectiveApiKey())
        assertNull(TmdbSettingsStorage.exportToSyncPayload()["tmdb_api_key"])
    }

    @Test
    fun syncedSettingsIgnoreLegacyPersonalKeys() {
        TmdbSettingsStorage.replaceFromSyncPayload(buildJsonObject {
            put("tmdb_enabled", encodeSyncBoolean(true))
            put("tmdb_api_key", encodeSyncString("remote-personal-key"))
        })
        TmdbSettingsRepository.onProfileChanged()

        assertTrue(TmdbSettingsRepository.snapshot().enabled)
        assertEquals("", TmdbSettingsRepository.snapshot().apiKey)
        assertTrue(TmdbSettingsRepository.effectiveApiKey() == TmdbConfig.API_KEY)
        assertNull(TmdbSettingsStorage.exportToSyncPayload()["tmdb_api_key"])

        TmdbSettingsRepository.setEnabled(false)
        TmdbSettingsRepository.onProfileChanged()

        assertFalse(TmdbSettingsRepository.snapshot().enabled)
    }

    @Test
    fun settingsSyncPreservesLocalOverride() {
        TmdbSettingsRepository.setApiKey("local-key")

        TmdbSettingsStorage.replaceFromSyncPayload(buildJsonObject {
            put("tmdb_enabled", encodeSyncBoolean(true))
            put("tmdb_api_key", encodeSyncString("remote-key"))
        })
        TmdbSettingsRepository.onProfileChanged()

        assertEquals("local-key", TmdbSettingsRepository.effectiveApiKey())
        assertTrue(TmdbSettingsRepository.snapshot().enabled)
        assertNull(TmdbSettingsStorage.exportToSyncPayload()["tmdb_api_key"])

        TmdbSettingsStorage.replaceFromSyncPayload(buildJsonObject {})
        TmdbSettingsRepository.onProfileChanged()

        assertEquals("local-key", TmdbSettingsRepository.effectiveApiKey())
    }

    @Test
    fun keyNoticeShowsOnceUntilDismissed() {
        // Sem chave nenhuma (build sem TMDB_API_KEY): aviso aparece.
        if (TmdbConfig.API_KEY.isNotBlank()) return
        assertTrue(TmdbSettingsRepository.shouldShowKeyNotice())

        TmdbSettingsRepository.markKeyNoticeSeen()
        assertFalse(TmdbSettingsRepository.shouldShowKeyNotice())

        TmdbSettingsRepository.onProfileChanged()
        assertFalse(TmdbSettingsRepository.shouldShowKeyNotice())
    }

    @Test
    fun keyNoticeNeverShowsWithAKeyConfigured() {
        TmdbSettingsRepository.setApiKey("personal-key")
        assertFalse(TmdbSettingsRepository.shouldShowKeyNotice())
    }

    @Test
    fun defaultLanguageFollowsAppLanguage() {
        assertEquals(
            "pt-BR",
            defaultTmdbLanguage(AppLanguage.PORTUGUESE_BRAZIL, listOf("en-US", "en")),
        )
        assertEquals("pt", defaultTmdbLanguage(AppLanguage.PORTUGUESE, listOf("pt-BR")))
        assertEquals("es", defaultTmdbLanguage(AppLanguage.SPANISH, emptyList()))
        assertEquals("zh-TW", defaultTmdbLanguage(AppLanguage.CHINESE_TRADITIONAL, emptyList()))
        assertEquals("zh-CN", defaultTmdbLanguage(AppLanguage.CHINESE, emptyList()))
    }

    @Test
    fun defaultLanguageFollowsDeviceWhenAppUsesDeviceLanguage() {
        assertEquals(
            "pt-BR",
            defaultTmdbLanguage(AppLanguage.DEVICE, listOf("pt-BR", "pt", "en")),
        )
        assertEquals("en", defaultTmdbLanguage(AppLanguage.DEVICE, listOf("en-US", "en")))
        // Idioma do aparelho sem mapa no TMDB cai em inglês.
        assertEquals("en", defaultTmdbLanguage(AppLanguage.DEVICE, listOf("xx-YY")))
        assertEquals("en", defaultTmdbLanguage(AppLanguage.DEVICE, emptyList()))
    }

    @Test
    fun manualLanguageChoicePersistsAndWinsOverDefault() {
        TmdbSettingsRepository.setLanguage("es")
        TmdbSettingsRepository.onProfileChanged()

        assertEquals("es", TmdbSettingsRepository.snapshot().language)
    }

    @Test
    fun explicitDisableSurvivesReloadWithKey() {
        TmdbSettingsRepository.setApiKey("personal-key")
        TmdbSettingsRepository.setEnabled(false)
        TmdbSettingsRepository.onProfileChanged()

        assertFalse(TmdbSettingsRepository.snapshot().enabled)
    }
}
