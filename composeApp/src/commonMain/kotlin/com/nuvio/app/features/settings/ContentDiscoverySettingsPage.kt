package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.features.discovery.DiscoveryGenre
import com.nuvio.app.features.discovery.DiscoveryPreferencesRepository
import com.nuvio.app.features.search.SearchHistoryRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.collections_header
import nuvio.composeapp.generated.resources.discovery_genre_action
import nuvio.composeapp.generated.resources.discovery_genre_adventure
import nuvio.composeapp.generated.resources.discovery_genre_animation
import nuvio.composeapp.generated.resources.discovery_genre_comedy
import nuvio.composeapp.generated.resources.discovery_genre_crime
import nuvio.composeapp.generated.resources.discovery_genre_documentary
import nuvio.composeapp.generated.resources.discovery_genre_drama
import nuvio.composeapp.generated.resources.discovery_genre_family
import nuvio.composeapp.generated.resources.discovery_genre_fantasy
import nuvio.composeapp.generated.resources.discovery_genre_history
import nuvio.composeapp.generated.resources.discovery_genre_horror
import nuvio.composeapp.generated.resources.discovery_genre_music
import nuvio.composeapp.generated.resources.discovery_genre_mystery
import nuvio.composeapp.generated.resources.discovery_genre_reality
import nuvio.composeapp.generated.resources.discovery_genre_romance
import nuvio.composeapp.generated.resources.discovery_genre_scifi
import nuvio.composeapp.generated.resources.discovery_genre_thriller
import nuvio.composeapp.generated.resources.discovery_genre_war
import nuvio.composeapp.generated.resources.discovery_genre_western
import nuvio.composeapp.generated.resources.settings_discovery_blocked_genres_description
import nuvio.composeapp.generated.resources.settings_discovery_blocked_genres_title
import nuvio.composeapp.generated.resources.settings_discovery_picked_description
import nuvio.composeapp.generated.resources.settings_discovery_picked_title
import nuvio.composeapp.generated.resources.settings_discovery_reset_feedback_description
import nuvio.composeapp.generated.resources.settings_discovery_reset_feedback_title
import nuvio.composeapp.generated.resources.settings_discovery_section_blocked_genres
import nuvio.composeapp.generated.resources.settings_discovery_section_picked
import nuvio.composeapp.generated.resources.compose_settings_page_addons
import nuvio.composeapp.generated.resources.compose_settings_page_catalogs
import nuvio.composeapp.generated.resources.compose_settings_page_media_servers
import nuvio.composeapp.generated.resources.compose_settings_page_plugins
import nuvio.composeapp.generated.resources.settings_content_discovery_addons_description
import nuvio.composeapp.generated.resources.settings_content_discovery_addons_description_appstore
import nuvio.composeapp.generated.resources.settings_content_discovery_catalogs_description
import nuvio.composeapp.generated.resources.settings_content_discovery_collections_description
import nuvio.composeapp.generated.resources.settings_content_discovery_media_servers_description
import nuvio.composeapp.generated.resources.settings_content_discovery_plugins_description
import nuvio.composeapp.generated.resources.settings_content_discovery_section_home
import nuvio.composeapp.generated.resources.settings_content_discovery_section_sources
import nuvio.composeapp.generated.resources.settings_content_discovery_section_search
import nuvio.composeapp.generated.resources.settings_content_discovery_recent_searches
import nuvio.composeapp.generated.resources.settings_content_discovery_recent_searches_description
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.contentDiscoveryContent(
    isTablet: Boolean,
    showPluginsEntry: Boolean,
    onAddonsClick: () -> Unit,
    onPluginsClick: () -> Unit,
    onMediaServersClick: () -> Unit,
    onCatalogsClick: () -> Unit,
    onCollectionsClick: () -> Unit,
) {
    item {
        val recentSearchesEnabled by remember {
            SearchHistoryRepository.ensureLoaded()
            SearchHistoryRepository.enabled
        }.collectAsStateWithLifecycle()

        SettingsSection(
            title = stringResource(Res.string.settings_content_discovery_section_search),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_content_discovery_recent_searches),
                    description = stringResource(Res.string.settings_content_discovery_recent_searches_description),
                    checked = recentSearchesEnabled,
                    isTablet = isTablet,
                    onCheckedChange = SearchHistoryRepository::setEnabled,
                )
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.settings_content_discovery_section_sources),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_addons),
                    description = stringResource(
                        if (AppFeaturePolicy.personalMediaAddonCopyEnabled) {
                            Res.string.settings_content_discovery_addons_description_appstore
                        } else {
                            Res.string.settings_content_discovery_addons_description
                        },
                    ),
                    isTablet = isTablet,
                    onClick = onAddonsClick,
                )
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_media_servers),
                    description = stringResource(Res.string.settings_content_discovery_media_servers_description),
                    isTablet = isTablet,
                    onClick = onMediaServersClick,
                )
                if (showPluginsEntry) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.compose_settings_page_plugins),
                        description = stringResource(Res.string.settings_content_discovery_plugins_description),
                        isTablet = isTablet,
                        onClick = onPluginsClick,
                    )
                }
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.settings_content_discovery_section_home),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_catalogs),
                    description = stringResource(Res.string.settings_content_discovery_catalogs_description),
                    isTablet = isTablet,
                    onClick = onCatalogsClick,
                )
                SettingsNavigationRow(
                    title = stringResource(Res.string.collections_header),
                    description = stringResource(Res.string.settings_content_discovery_collections_description),
                    isTablet = isTablet,
                    onClick = onCollectionsClick,
                )
            }
        }
    }

    item {
        val discoveryPreferences by remember {
            DiscoveryPreferencesRepository.ensureLoaded()
            DiscoveryPreferencesRepository.state
        }.collectAsStateWithLifecycle()

        SettingsSection(
            title = stringResource(Res.string.settings_discovery_section_picked),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_discovery_picked_title),
                    description = stringResource(Res.string.settings_discovery_picked_description),
                    checked = discoveryPreferences.pickedForYouEnabled,
                    isTablet = isTablet,
                    onCheckedChange = DiscoveryPreferencesRepository::setPickedForYouEnabled,
                )
                if (discoveryPreferences.feedback.isNotEmpty()) {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_discovery_reset_feedback_title),
                        description = stringResource(
                            Res.string.settings_discovery_reset_feedback_description,
                            discoveryPreferences.feedback.size,
                        ),
                        isTablet = isTablet,
                        onClick = DiscoveryPreferencesRepository::clearFeedback,
                    )
                }
            }
        }
    }

    item {
        val discoveryPreferences by remember {
            DiscoveryPreferencesRepository.ensureLoaded()
            DiscoveryPreferencesRepository.state
        }.collectAsStateWithLifecycle()

        SettingsSection(
            title = stringResource(Res.string.settings_discovery_section_blocked_genres),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsChipRow(
                    title = stringResource(Res.string.settings_discovery_blocked_genres_title),
                    description = stringResource(
                        Res.string.settings_discovery_blocked_genres_description,
                    ),
                    isTablet = isTablet,
                ) {
                    DiscoveryGenre.entries.forEach { genre ->
                        Chip(
                            label = discoveryGenreLabel(genre),
                            selected = genre.key in discoveryPreferences.blockedGenreKeys,
                            onClick = {
                                DiscoveryPreferencesRepository.toggleBlockedGenre(genre)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun discoveryGenreLabel(genre: DiscoveryGenre): String = stringResource(
    when (genre) {
        DiscoveryGenre.ACTION -> Res.string.discovery_genre_action
        DiscoveryGenre.ADVENTURE -> Res.string.discovery_genre_adventure
        DiscoveryGenre.ANIMATION -> Res.string.discovery_genre_animation
        DiscoveryGenre.COMEDY -> Res.string.discovery_genre_comedy
        DiscoveryGenre.CRIME -> Res.string.discovery_genre_crime
        DiscoveryGenre.DOCUMENTARY -> Res.string.discovery_genre_documentary
        DiscoveryGenre.DRAMA -> Res.string.discovery_genre_drama
        DiscoveryGenre.FAMILY -> Res.string.discovery_genre_family
        DiscoveryGenre.FANTASY -> Res.string.discovery_genre_fantasy
        DiscoveryGenre.HISTORY -> Res.string.discovery_genre_history
        DiscoveryGenre.HORROR -> Res.string.discovery_genre_horror
        DiscoveryGenre.MUSIC -> Res.string.discovery_genre_music
        DiscoveryGenre.MYSTERY -> Res.string.discovery_genre_mystery
        DiscoveryGenre.REALITY -> Res.string.discovery_genre_reality
        DiscoveryGenre.ROMANCE -> Res.string.discovery_genre_romance
        DiscoveryGenre.SCIFI -> Res.string.discovery_genre_scifi
        DiscoveryGenre.THRILLER -> Res.string.discovery_genre_thriller
        DiscoveryGenre.WAR -> Res.string.discovery_genre_war
        DiscoveryGenre.WESTERN -> Res.string.discovery_genre_western
    },
)
