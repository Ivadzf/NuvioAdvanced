package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.AppScreenTab
import com.nuvio.app.features.livetv.LiveTvRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_live_tv
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.settings_menu_pages_description
import nuvio.composeapp.generated.resources.settings_menu_pages_last_visible
import nuvio.composeapp.generated.resources.settings_menu_pages_profile_always
import nuvio.composeapp.generated.resources.settings_menu_pages_section
import org.jetbrains.compose.resources.stringResource

/**
 * Menu & Features (ver MenuTabVisibility.kt): um interruptor por aba da
 * barra. A aba TV ao vivo ja tinha interruptor proprio nas configuracoes
 * dela; os dois escrevem juntos para nunca discordarem.
 */
internal fun LazyListScope.menuPagesSettingsContent(isTablet: Boolean) {
    item {
        val hiddenTabs by ThemeSettingsRepository.hiddenMenuTabs.collectAsStateWithLifecycle()
        val liveTvUiState by LiveTvRepository.uiState.collectAsStateWithLifecycle()
        val liveTvVisible = AppScreenTab.LiveTv !in hiddenTabs && liveTvUiState.isNavigationEnabled

        fun isVisible(tab: AppScreenTab): Boolean = when (tab) {
            AppScreenTab.LiveTv -> liveTvVisible
            else -> tab !in hiddenTabs
        }

        fun setVisible(tab: AppScreenTab, visible: Boolean) {
            if (tab == AppScreenTab.LiveTv) {
                if (visible) {
                    ThemeSettingsRepository.setMenuTabHidden(tab, hidden = false)
                    LiveTvRepository.setNavigationEnabled(true)
                } else if (ThemeSettingsRepository.setMenuTabHidden(tab, hidden = true)) {
                    LiveTvRepository.setNavigationEnabled(false)
                }
            } else {
                ThemeSettingsRepository.setMenuTabHidden(tab, hidden = !visible)
            }
        }

        SettingsSection(
            title = stringResource(Res.string.settings_menu_pages_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                HideableMenuTabs.forEachIndexed { index, tab ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    val visible = isVisible(tab)
                    val isLastVisible = visible && !canHideMenuTab(
                        tab = tab,
                        hidden = hiddenTabs,
                        liveTvNavigationEnabled = liveTvUiState.isNavigationEnabled,
                    )
                    SettingsSwitchRow(
                        title = stringResource(
                            when (tab) {
                                AppScreenTab.Home -> Res.string.compose_nav_home
                                AppScreenTab.Search -> Res.string.compose_nav_search
                                AppScreenTab.Library -> Res.string.compose_nav_library
                                AppScreenTab.LiveTv -> Res.string.compose_nav_live_tv
                                AppScreenTab.Settings -> Res.string.compose_nav_profile
                            },
                        ),
                        description = if (isLastVisible) {
                            stringResource(Res.string.settings_menu_pages_last_visible)
                        } else {
                            null
                        },
                        checked = visible,
                        enabled = !isLastVisible,
                        isTablet = isTablet,
                        onCheckedChange = { setVisible(tab, it) },
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.compose_nav_profile),
                    description = stringResource(Res.string.settings_menu_pages_profile_always),
                    checked = true,
                    enabled = false,
                    isTablet = isTablet,
                    onCheckedChange = {},
                )
            }
        }
    }
    item {
        Text(
            text = stringResource(Res.string.settings_menu_pages_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = if (isTablet) 20.dp else 16.dp),
        )
    }
}
