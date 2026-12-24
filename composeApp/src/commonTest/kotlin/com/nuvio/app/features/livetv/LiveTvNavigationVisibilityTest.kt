package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvNavigationVisibilityTest {

    @Test
    fun tabShowsWithNoSourceConfigured() {
        // Instalacao limpa / perfil novo: sem playlist, sem portal, sem
        // conta Xtream e sem canais de addon a aba ja aparece.
        assertTrue(LiveTvUiState().showInNavigation)
    }

    @Test
    fun tabShowsWithAddonChannelsOffAndNoPlaylist() {
        assertTrue(LiveTvUiState(isAddonChannelsEnabled = false).showInNavigation)
    }

    @Test
    fun tabHidesOnlyWhenPersonTurnedItOff() {
        assertFalse(LiveTvUiState(isNavigationEnabled = false).showInNavigation)
    }
}
