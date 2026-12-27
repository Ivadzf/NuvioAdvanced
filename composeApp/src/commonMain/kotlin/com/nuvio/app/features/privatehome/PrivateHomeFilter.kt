package com.nuvio.app.features.privatehome

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibrarySection
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

/**
 * Ponte dos modelos do app pro cofre. Fora da home privada, titulo do
 * cofre nao aparece — nem com a sessao destravada. Cofre desligado ou
 * vazio devolve a lista original, sem copia nem reordenacao.
 */

internal fun MetaPreview.privateKeys(): Set<String> =
    privateTitleKeys(type = type, id = id)

internal fun MetaDetails.privateKeys(): Set<String> =
    privateTitleKeys(type = type, id = id, imdbId = imdbId)

internal fun LibraryItem.privateKeys(): Set<String> =
    privateTitleKeys(type = type, id = id, imdbId = imdbId, tmdbId = tmdbId)

internal fun ContinueWatchingItem.privateKeys(): Set<String> =
    privateTitleKeys(type = parentMetaType, id = parentMetaId)

internal fun DownloadItem.privateKeys(): Set<String> =
    privateTitleKeys(type = parentMetaType, id = parentMetaId)

internal fun MetaPreview.toPrivateHomeItem(): PrivateHomeItem = PrivateHomeItem(
    type = type,
    id = id,
    name = name,
    poster = poster,
    keys = privateKeys(),
)

internal fun LibraryItem.toPrivateHomeItem(): PrivateHomeItem = PrivateHomeItem(
    type = type,
    id = id,
    name = name,
    poster = poster,
    keys = privateKeys(),
)

internal fun ContinueWatchingItem.toPrivateHomeItem(): PrivateHomeItem = PrivateHomeItem(
    type = parentMetaType,
    id = parentMetaId,
    name = title,
    poster = poster ?: imageUrl,
    keys = privateKeys(),
)

internal fun List<MetaPreview>.metaPreviewsFilteredForPrivate(
    state: PrivateHomeState,
): List<MetaPreview> {
    val vaultKeys = state.vaultKeys
    if (vaultKeys.isEmpty()) return this
    return filterNot { isPrivateTitle(vaultKeys, it.privateKeys()) }
}

internal fun List<HomeCatalogSection>.sectionsFilteredForPrivate(
    state: PrivateHomeState,
): List<HomeCatalogSection> {
    if (state.vaultKeys.isEmpty()) return this
    return mapNotNull { section ->
        val items = section.items.metaPreviewsFilteredForPrivate(state)
        if (items.isEmpty()) {
            null
        } else {
            section.copy(items = items, availableItemCount = items.size)
        }
    }
}

internal fun List<ContinueWatchingItem>.continueWatchingFilteredForPrivate(
    state: PrivateHomeState,
): List<ContinueWatchingItem> {
    val vaultKeys = state.vaultKeys
    if (vaultKeys.isEmpty()) return this
    return filterNot { isPrivateTitle(vaultKeys, it.privateKeys()) }
}

internal fun List<LibraryItem>.libraryItemsFilteredForPrivate(
    state: PrivateHomeState,
): List<LibraryItem> {
    val vaultKeys = state.vaultKeys
    if (vaultKeys.isEmpty()) return this
    return filterNot { isPrivateTitle(vaultKeys, it.privateKeys()) }
}

internal fun List<LibrarySection>.librarySectionsFilteredForPrivate(
    state: PrivateHomeState,
): List<LibrarySection> {
    if (state.vaultKeys.isEmpty()) return this
    return mapNotNull { section ->
        val items = section.items.libraryItemsFilteredForPrivate(state)
        if (items.isEmpty()) null else section.copy(items = items)
    }
}

internal fun List<DownloadItem>.downloadsFilteredForPrivate(
    state: PrivateHomeState,
): List<DownloadItem> {
    val vaultKeys = state.vaultKeys
    if (vaultKeys.isEmpty()) return this
    return filterNot { isPrivateTitle(vaultKeys, it.privateKeys()) }
}
