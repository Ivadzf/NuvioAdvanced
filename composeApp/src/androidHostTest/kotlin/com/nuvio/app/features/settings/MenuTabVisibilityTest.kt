package com.nuvio.app.features.settings

import com.nuvio.app.AppScreenTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MenuTabVisibilityTest {
    @Test
    fun padraoTudoVisivel() {
        assertEquals(emptySet(), decodeHiddenMenuTabs(null))
        assertEquals(emptySet(), decodeHiddenMenuTabs(""))
        assertEquals(AppScreenTab.Home, firstVisibleMenuTab(emptySet()))
    }

    @Test
    fun perfilNuncaSomeESempreSobraUmaAba() {
        val all = AppScreenTab.entries.toSet()
        val sanitized = sanitizeHiddenMenuTabs(all)
        assertFalse(AppScreenTab.Settings in sanitized)
        assertEquals(HideableMenuTabs.size - 1, sanitized.size)
        assertEquals(AppScreenTab.Home, firstVisibleMenuTab(sanitized))
    }

    @Test
    fun ultimaAbaVisivelNaoEsconde() {
        val hidden = setOf(AppScreenTab.Search, AppScreenTab.Library, AppScreenTab.LiveTv)
        assertFalse(canHideMenuTab(AppScreenTab.Home, hidden))
        assertTrue(canHideMenuTab(AppScreenTab.Search, hidden))
        assertFalse(canHideMenuTab(AppScreenTab.Settings, emptySet()))
    }

    @Test
    fun liveTvDesligadaContaNaTrava() {
        val hidden = setOf(AppScreenTab.Search, AppScreenTab.Library)
        assertFalse(
            canHideMenuTab(AppScreenTab.Home, hidden, liveTvNavigationEnabled = false),
        )
        assertTrue(
            canHideMenuTab(AppScreenTab.Home, hidden, liveTvNavigationEnabled = true),
        )
    }

    @Test
    fun encodeDecodeIdaEVolta() {
        val hidden = setOf(AppScreenTab.Library, AppScreenTab.Home)
        assertEquals(hidden, decodeHiddenMenuTabs(encodeHiddenMenuTabs(hidden)))
        assertEquals(
            setOf(AppScreenTab.Search),
            decodeHiddenMenuTabs("search,Settings,lixo"),
        )
    }
}
