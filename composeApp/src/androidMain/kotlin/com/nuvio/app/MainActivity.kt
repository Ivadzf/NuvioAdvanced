package com.nuvio.app

import android.content.Intent
import android.content.res.Configuration
import com.nuvio.app.features.audiosync.AudioSyncFallback
import com.nuvio.app.features.autosync.AutoSyncPreferencesAndroid
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent

import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.diagnostics.SentryInitializer
import com.nuvio.app.core.deeplink.handleAppUrl
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.startup.StartupPreloader
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.core.ui.CardDepthStyleStorage
import com.nuvio.app.core.ui.NuvioSheetBackdrop
import com.nuvio.app.core.ui.NuvioSheetBackdropHost
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.core.ui.PosterCardStyleStorage
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.collection.CollectionMobileSettingsStorage
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.downloads.DownloadNetworkGuard
import com.nuvio.app.features.downloads.DownloadsLiveStatusPlatform
import com.nuvio.app.features.downloads.DownloadsPlatformDownloader
import com.nuvio.app.features.downloads.DownloadsSettingsStorage
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.downloads.DownloadsStoragePlatform
import com.nuvio.app.features.library.LibraryDisplaySettingsStorage
import com.nuvio.app.features.library.LibraryReleaseScheduleStorage
import com.nuvio.app.features.membership.MemberAssetStorage
import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.features.calendar.CalendarRepository
import com.nuvio.app.features.calendar.CalendarStorage
import com.nuvio.app.features.calendar.UpcomingWidgetSync
import com.nuvio.app.features.calendar.upcomingEpisodes
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.features.livetv.LiveTvRecordingRulePlatform
import com.nuvio.app.features.livetv.LiveTvReminderPlatform
import com.nuvio.app.features.livetv.LiveTvStorage
import com.nuvio.app.features.details.MetaScreenSettingsStorage
import com.nuvio.app.features.details.OmdbEpisodeRatingsStorage
import com.nuvio.app.features.details.OmdbSettingsStorage
import com.nuvio.app.features.details.SeasonViewModeStorage
import com.nuvio.app.features.ratings.UserRatingsStorage
import com.nuvio.app.features.home.HomeCatalogSettingsStorage
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationPlatform
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationsStorage
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.PlayerTrackPreferenceStorage
import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.SubtitleFileCache
import com.nuvio.app.features.player.PlayerPictureInPictureManager
import com.nuvio.app.features.p2p.P2pSettingsStorage
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.plugins.PluginStorage
import com.nuvio.app.features.profiles.AvatarStorage
import com.nuvio.app.features.profiles.ProfileBiometricAuth
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.search.AddonSearchSettingsStorage
import com.nuvio.app.features.trailer.CardPreviewSettingsStorage
import com.nuvio.app.features.search.DiscoverSelectionStorage
import com.nuvio.app.features.search.SearchHistoryStorage
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.settings.ProfileTitleFactsStorage
import com.nuvio.app.features.settings.SentrySettingsStorage
import com.nuvio.app.features.settings.AppIconPlatform
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktCommentsStorage
import com.nuvio.app.features.trakt.TraktLibraryStorage
import com.nuvio.app.features.trakt.TraktSyncStorage
import com.nuvio.app.features.trakt.TraktSettingsStorage
import com.nuvio.app.features.mdblist.PlatformMdbListAuthPersistence
import com.nuvio.app.features.mdblist.PlatformMdbListSyncStorage
import com.nuvio.app.features.anilist.PlatformAniListAuthPersistence
import com.nuvio.app.features.anilist.PlatformAniListSyncStorage
import com.nuvio.app.features.wetrakr.PlatformWeTrakrAuthPersistence
import com.nuvio.app.features.wetrakr.PlatformWeTrakrSyncStorage
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbAuthPersistence
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbSyncStorage
import com.nuvio.app.features.simkl.SimklAuthStorage
import com.nuvio.app.features.simkl.SimklSyncStorage
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.features.usenet.UsenetPlatform
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.streams.SmartStreamSettingsStorage
import com.nuvio.app.features.watching.domain.WatchedThresholdStorage
import com.nuvio.app.features.streams.StreamLinkCacheStorage
import com.nuvio.app.features.streams.StreamBadgeSettingsStorage
import com.nuvio.app.features.streams.BingeGroupCacheStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesStorage
import com.nuvio.app.features.watchprogress.ResumePromptStorage
import com.nuvio.app.features.watchprogress.ContinueSurfacesSync
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

open class MainActivity : AppCompatActivity() {
    private val startupScope = MainScope()
    private var contentReady = false

    // Elo protegido (padrao do crash de perfil): inicializacao de
    // downloads/gravacao/regras que falha vira log e o app abre
    // degradado — item de gravacao afetado vira Failed no restore,
    // nunca crash nem splash preso na abertura.
    private fun initializeSafely(name: String, block: () -> Unit) {
        runCatching(block).onFailure { error ->
            Log.w("MainActivity", "Startup init failed: $name", error)
        }
    }

    private fun applyEdgeToEdge(lightTheme: Boolean = false) {
        // Tema claro pede icones escuros na barra de status/navegacao.
        if (lightTheme) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(
                    scrim = android.graphics.Color.TRANSPARENT,
                    darkScrim = android.graphics.Color.TRANSPARENT,
                ),
                navigationBarStyle = SystemBarStyle.light(
                    scrim = android.graphics.Color.TRANSPARENT,
                    darkScrim = android.graphics.Color.TRANSPARENT,
                ),
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(
                    scrim = android.graphics.Color.TRANSPARENT,
                ),
                navigationBarStyle = SystemBarStyle.dark(
                    scrim = 0xFF020404.toInt(),
                ),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        applyEdgeToEdge()
        ThemeSettingsStorage.initialize(applicationContext)
        com.nuvio.app.core.ui.background.AppBackgroundStorage.initialize(applicationContext)
        AppIconPlatform.initialize(applicationContext)
        SentrySettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.plugins.PluginScrapingStorage.initialize(applicationContext)
        com.nuvio.app.features.cloud.WebDavStorage.initialize(applicationContext)
        SentryInitializer.start(application)
        super.onCreate(savedInstanceState)
        ProfileBiometricAuth.initialize(this)
        AutoSyncPreferencesAndroid.initialize(applicationContext) // AutoSync hook
        AudioSyncFallback.initialize(applicationContext)
        window.setBackgroundDrawableResource(R.color.nuvio_background)
        SyncClientIdentityStorage.initialize(applicationContext)
        AddonHttpClientProvider.initialize(applicationContext)
        AddonStorage.initialize(applicationContext)
        AuthStorage.initialize(applicationContext)
        ServerConfigurationStorage.initialize(applicationContext)
        LibraryStorage.initialize(applicationContext)
        initializeSafely("liveTvStorage") { LiveTvStorage.initialize(applicationContext) }
        AppFileCache.initialize(applicationContext)
        WatchedStorage.initialize(applicationContext)
        MetaScreenSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.shuffle.EpisodeShuffleStorage.initialize(applicationContext)
        HomeCatalogSettingsStorage.initialize(applicationContext)
        PlayerSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.player.seekpreview.SeekPreviewAndroid.initialize(applicationContext)
        PlayerTrackPreferenceStorage.initialize(applicationContext)
        P2pSettingsStorage.initialize(applicationContext)
        P2pStreamingEngine.initialize(applicationContext)
        UsenetPlatform.initialize(applicationContext)
        ExternalPlayerPlatform.initialize(applicationContext)
        SubtitleFileCache.initialize(applicationContext)
        ProfileStorage.initialize(applicationContext)
        AvatarStorage.initialize(applicationContext)
        ProfilePinCacheStorage.initialize(applicationContext)
        MemberAssetStorage.initialize(applicationContext)
        DiscoverSelectionStorage.initialize(applicationContext)
        AddonSearchSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.player.SubtitleTtsSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.party.voice.TurnSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.player.SecondSubtitleSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.player.SubtitleTranslateSettingsStorage.initialize(applicationContext)
        CardPreviewSettingsStorage.initialize(applicationContext)
        SearchHistoryStorage.initialize(applicationContext)
        SeasonViewModeStorage.initialize(applicationContext)
        PosterCardStyleStorage.initialize(applicationContext)
        CustomPosterUrlStorage.initialize(applicationContext)
        CardDepthStyleStorage.initialize(applicationContext)
        DebridSettingsStorage.initialize(applicationContext)
        TmdbSettingsStorage.initialize(applicationContext)
        OmdbEpisodeRatingsStorage.initialize(applicationContext)
        OmdbSettingsStorage.initialize(applicationContext)
        UserRatingsStorage.initialize(applicationContext)
        MdbListSettingsStorage.initialize(applicationContext)
        TraktAuthStorage.initialize(applicationContext)
        TraktCommentsStorage.initialize(applicationContext)
        TraktLibraryStorage.initialize(applicationContext)
        TraktSettingsStorage.initialize(applicationContext)
        TraktSyncStorage.initialize(applicationContext)
        PlatformMdbListAuthPersistence.initialize(applicationContext)
        ServerStorage.initialize(applicationContext)
        PlatformMdbListSyncStorage.initialize(applicationContext)
        PlatformAniListAuthPersistence.initialize(applicationContext)
        PlatformAniListSyncStorage.initialize(applicationContext)
        PlatformWeTrakrAuthPersistence.initialize(applicationContext)
        PlatformWeTrakrSyncStorage.initialize(applicationContext)
        PlatformPublicMetaDbAuthPersistence.initialize(applicationContext)
        PlatformPublicMetaDbSyncStorage.initialize(applicationContext)
        clearLegacyDiscordRpcState()
        SimklAuthStorage.initialize(applicationContext)
        SimklSyncStorage.initialize(applicationContext)
        LibraryDisplaySettingsStorage.initialize(applicationContext)
        LibraryReleaseScheduleStorage.initialize(applicationContext)
        ContinueWatchingPreferencesStorage.initialize(applicationContext)
        ResumePromptStorage.initialize(applicationContext)
        ContinueWatchingEnrichmentStorage.initialize(applicationContext)
        EpisodeReleaseNotificationsStorage.initialize(applicationContext)
        CalendarStorage.initialize(applicationContext)
        WatchProgressStorage.initialize(applicationContext)
        StreamLinkCacheStorage.initialize(applicationContext)
        SmartStreamSettingsStorage.initialize(applicationContext)
        com.nuvio.app.features.kids.KidsModeStorage.initialize(applicationContext)
        com.nuvio.app.features.kids.KidsModeRepository.ensureLoaded()
        com.nuvio.app.features.privatehome.PrivateHomeStorage.initialize(applicationContext)
        com.nuvio.app.features.privatehome.PrivateHomeRepository.ensureLoaded()
        com.nuvio.app.features.discovery.DiscoveryPreferencesStorage.initialize(applicationContext)
        com.nuvio.app.features.discovery.DiscoveryPreferencesRepository.ensureLoaded()
        WatchedThresholdStorage.initialize(applicationContext)
        StreamBadgeSettingsStorage.initialize(applicationContext)
        BingeGroupCacheStorage.initialize(applicationContext)
        ProfileTitleFactsStorage.initialize(applicationContext)
        PluginStorage.initialize(applicationContext)
        CollectionMobileSettingsStorage.initialize(applicationContext)
        CollectionStorage.initialize(applicationContext)
        initializeSafely("downloadsStorage") { DownloadsStorage.initialize(applicationContext) }
        initializeSafely("downloadsStoragePlatform") { DownloadsStoragePlatform.initialize(applicationContext) }
        initializeSafely("downloadsPlatformDownloader") { DownloadsPlatformDownloader.initialize(applicationContext) }
        initializeSafely("downloadsLiveStatus") { DownloadsLiveStatusPlatform.initialize(applicationContext) }
        initializeSafely("downloadsSettings") { DownloadsSettingsStorage.initialize(applicationContext) }
        initializeSafely("downloadNetworkGuard") { DownloadNetworkGuard.initialize(applicationContext) }
        initializeSafely("liveTvPlaylistFile") { com.nuvio.app.features.livetv.LiveTvPlaylistFilePlatform.initialize(applicationContext) }
        AndroidAppUpdaterPlatform.initialize(applicationContext)
        PlatformLocalAccountDataCleaner.initialize(applicationContext)
        EpisodeReleaseNotificationPlatform.initialize(applicationContext)
        EpisodeReleaseNotificationPlatform.bindActivity(this)
        initializeSafely("liveTvReminders") { LiveTvReminderPlatform.initialize(applicationContext) }
        initializeSafely("liveTvRecordingRules") { LiveTvRecordingRulePlatform.initialize(applicationContext) }
        initializeSafely("liveTvRemindersBind") { LiveTvReminderPlatform.bindActivity(this) }
        // Widget Continue + Watch Next do sistema: sincroniza quando a
        // lista de continuar assistindo muda de verdade (ids/ordem ou
        // faixa de 2% de progresso), nao a cada tick do player.
        startupScope.launch {
            WatchProgressRepository.uiState
                .map { state -> state.continueWatchingEntries }
                .distinctUntilChanged { previous, current ->
                    previous.continueSurfacesSignature() ==
                        current.continueSurfacesSignature()
                }
                .collect { entries ->
                    initializeSafely("continueSurfacesSync") {
                        ContinueSurfacesSync.sync(applicationContext, entries)
                    }
                }
        }
        // Widget Upcoming: proximos episodios do snapshot do calendario
        // (sem rede nova; o refresh do calendario segue onde ja era).
        // Sincroniza so quando a lista de proximos muda de verdade.
        startupScope.launch {
            CalendarRepository.series
                .map { series ->
                    upcomingEpisodes(
                        series = series,
                        nowMs = EpisodeReleaseDatePlatform.nowEpochMs(),
                        limit = 4,
                    )
                }
                .distinctUntilChanged { previous, current ->
                    previous.map { "${it.contentId}|${it.season}|${it.episode}|${it.releasedAt}" } ==
                        current.map { "${it.contentId}|${it.season}|${it.episode}|${it.releasedAt}" }
                }
                .collect { upcoming ->
                    initializeSafely("upcomingWidgetSync") {
                        UpcomingWidgetSync.sync(applicationContext, upcoming)
                    }
                }
        }
        splashScreen.setKeepOnScreenCondition { !contentReady }
        splashScreen.setOnExitAnimationListener {
            it.remove()
            applyEdgeToEdge()
        }

        if (StartupPreloader.isComplete) {
            showContent()
        } else {
            startupScope.launch {
                runCatching { StartupPreloader.awaitReady() }
                    .onFailure { error -> Log.w("MainActivity", "Startup preload failed", error) }
                if (!isFinishing && !isDestroyed) showContent()
            }
        }
    }

    private fun showContent() {
        handleIncomingAppIntent(intent)
        setContent {
            val isLightTheme by com.nuvio.app.features.settings.ThemeSettingsRepository.isLightTheme
                .collectAsStateWithLifecycle()
            androidx.compose.runtime.SideEffect { applyEdgeToEdge(isLightTheme) }
            val sheetBackdropSource = rememberNuvioBackdrop()
            val sheetBackdrop = remember(sheetBackdropSource) { NuvioSheetBackdrop(sheetBackdropSource) }
            NuvioSheetBackdropHost(sheetBackdrop = sheetBackdrop) {
                App()
            }
        }
        contentReady = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (contentReady) handleIncomingAppIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PlayerPictureInPictureManager.onUserLeaveHint(this)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PlayerPictureInPictureManager.onPictureInPictureModeChanged(this, isInPictureInPictureMode)
    }

    override fun onDestroy() {
        startupScope.cancel()
        EpisodeReleaseNotificationPlatform.unbindActivity(this)
        LiveTvReminderPlatform.unbindActivity(this)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        if (EpisodeReleaseNotificationPlatform.handlePermissionRequestResult(requestCode, grantResults)) {
            return
        }
        if (LiveTvReminderPlatform.handlePermissionRequestResult(requestCode, grantResults)) {
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    /**
     * Discord Rich Presence was removed (it signed in with the user's
     * account token, which can get the account suspended). Anyone who had
     * connected still has the token, settings and login session saved;
     * wipe them once, the first time this version opens.
     */
    private fun clearLegacyDiscordRpcState() {
        runCatching {
            val preferences = applicationContext.getSharedPreferences(
                "nuvio_discord_rpc",
                android.content.Context.MODE_PRIVATE,
            )
            if (preferences.all.isEmpty()) return
            preferences.edit().clear().commit()
            runCatching {
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry("com.nuvio.media.discord.token.v1")
            }
            // The login WebView session lived in the shared cookie/storage
            // jars; clear them like the old logout did.
            runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
            runCatching { android.webkit.CookieManager.getInstance().flush() }
            runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
        }
    }

    private fun handleIncomingAppIntent(intent: Intent?) {
        val appUrl = (intent?.dataString ?: intent?.getStringExtra(LinkActivity.EXTRA_LINK))?.trim().orEmpty()
        if (appUrl.isBlank()) return
        handleAppUrl(appUrl)
    }
}

private fun List<com.nuvio.app.features.watchprogress.WatchProgressEntry>.continueSurfacesSignature(): String =
    joinToString("|") { entry ->
        val percentBucket = (entry.progressFraction * 50f).toInt()
        "${entry.parentMetaId}:${entry.videoId}:$percentBucket:${entry.title}"
    }
