package com.nuvio.app.features.settings

import com.nuvio.app.AppScreenTab

/**
 * Menu & Features: esconder paginas/abas da barra de navegacao.
 *
 * Ideia adaptada do "Menu & Features" do NuvioPlusIPTV-Mobile
 * (homelessbrian/ghbarker, GPL-3.0); implementacao propria deste fork,
 * sem codigo copiado. Padrao: tudo visivel. Perfil/Configuracoes nunca
 * some (e o caminho de volta) e pelo menos uma aba alem dele fica
 * visivel, para ninguem ficar sem navegacao.
 */
internal val HideableMenuTabs: List<AppScreenTab> = listOf(
    AppScreenTab.Home,
    AppScreenTab.Search,
    AppScreenTab.Library,
    AppScreenTab.LiveTv,
)

/** Remove o que nao pode sumir e garante ao menos uma aba visivel. */
internal fun sanitizeHiddenMenuTabs(hidden: Set<AppScreenTab>): Set<AppScreenTab> {
    val cleaned = hidden.intersect(HideableMenuTabs.toSet())
    return if (cleaned.size >= HideableMenuTabs.size) {
        cleaned - HideableMenuTabs.first()
    } else {
        cleaned
    }
}

internal fun decodeHiddenMenuTabs(raw: String?): Set<AppScreenTab> {
    if (raw.isNullOrBlank()) return emptySet()
    return sanitizeHiddenMenuTabs(
        raw.split(',')
            .mapNotNull { name ->
                AppScreenTab.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            }
            .toSet(),
    )
}

internal fun encodeHiddenMenuTabs(hidden: Set<AppScreenTab>): String =
    HideableMenuTabs.filter { it in hidden }.joinToString(",") { it.name }

/** True se [tab] pode ser escondida sem deixar a barra so com Perfil. */
internal fun canHideMenuTab(
    tab: AppScreenTab,
    hidden: Set<AppScreenTab>,
    liveTvNavigationEnabled: Boolean = true,
): Boolean {
    if (tab !in HideableMenuTabs) return false
    if (tab in hidden) return true
    val visibleAfter = HideableMenuTabs.count { candidate ->
        candidate != tab &&
            candidate !in hidden &&
            (candidate != AppScreenTab.LiveTv || liveTvNavigationEnabled)
    }
    return visibleAfter >= 1
}

/** Primeira aba visivel na ordem da barra; Perfil e o ultimo recurso. */
internal fun firstVisibleMenuTab(hidden: Set<AppScreenTab>): AppScreenTab =
    HideableMenuTabs.firstOrNull { it !in hidden } ?: AppScreenTab.Settings
