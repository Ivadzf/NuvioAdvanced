package com.nuvio.app.features.kids

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.livetv.LiveTvChannel
import com.nuvio.app.features.livetv.LiveTvVodItem
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

/**
 * Ponte dos modelos do app pra regra pura [kidsAllows]. Fora do modo
 * infantil tudo devolve a lista original, sem copia nem reordenacao.
 */

internal fun MetaPreview.kidsContent(): KidsContent = KidsContent(
    kind = KidsContentKind.TITLE,
    title = name,
    genres = genres,
    ageRatingRaw = ageRating,
    language = language,
)

internal fun MetaDetails.kidsContent(): KidsContent = KidsContent(
    kind = KidsContentKind.TITLE,
    title = name,
    genres = genres,
    ageRatingRaw = ageRating,
    language = language,
)

internal fun LiveTvChannel.kidsContent(): KidsContent = KidsContent(
    kind = KidsContentKind.CHANNEL,
    title = name,
    category = group,
)

internal fun LiveTvVodItem.kidsContent(categoryName: String?): KidsContent = KidsContent(
    kind = KidsContentKind.USER_VOD,
    title = name,
    category = categoryName,
)

internal fun DownloadItem.kidsContent(): KidsContent = KidsContent(
    kind = KidsContentKind.DOWNLOAD,
    title = title,
    category = recordingChannelName,
)

/**
 * Continuar assistindo nao guarda classificacao/genero: e desconhecido
 * e segue a regra do desconhecido (padrao esconder). Ao tocar, os
 * detalhes conferem de novo com o metadado completo.
 */
internal fun ContinueWatchingItem.kidsContent(): KidsContent = KidsContent(
    kind = KidsContentKind.TITLE,
    title = title,
)

internal fun List<MetaPreview>.metaPreviewsFilteredForKids(config: KidsModeConfig): List<MetaPreview> =
    if (!config.isActive) this else filter { kidsAllows(config, it.kidsContent()) }

internal fun List<HomeCatalogSection>.sectionsFilteredForKids(
    config: KidsModeConfig,
): List<HomeCatalogSection> {
    if (!config.isActive) return this
    return mapNotNull { section ->
        val items = section.items.metaPreviewsFilteredForKids(config)
        if (items.isEmpty()) {
            null
        } else {
            section.copy(items = items, availableItemCount = items.size)
        }
    }
}

internal fun List<LiveTvChannel>.channelsFilteredForKids(
    config: KidsModeConfig,
): List<LiveTvChannel> =
    if (!config.isActive) this else filter { kidsAllows(config, it.kidsContent()) }

internal fun List<DownloadItem>.downloadsFilteredForKids(
    config: KidsModeConfig,
): List<DownloadItem> =
    if (!config.isActive) this else filter { kidsAllows(config, it.kidsContent()) }

internal fun List<ContinueWatchingItem>.continueWatchingFilteredForKids(
    config: KidsModeConfig,
): List<ContinueWatchingItem> =
    if (!config.isActive) this else filter { kidsAllows(config, it.kidsContent()) }
