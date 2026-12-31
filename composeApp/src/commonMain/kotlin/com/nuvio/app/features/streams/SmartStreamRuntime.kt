package com.nuvio.app.features.streams

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.parseRuntimeMinutes

private const val MIN_RUNTIME_MINUTES = 2
private const val MAX_RUNTIME_MINUTES = 600

/**
 * Duracao real do titulo/episodio pros Mbps estimados (Enhanced): meta ja
 * em cache (peek, sem rede), runtime do episodio quando plausivel
 * (2-600 min), senao o runtime do titulo, senao o tipico 45/120 min.
 * Numero fora da faixa plausivel e tratado como nao declarado.
 */
internal fun smartRuntimeSeconds(
    type: String,
    metaId: String?,
    videoId: String?,
    season: Int?,
    episode: Int?,
): Int {
    val fallback = SmartStreamRanking.runtimeSeconds(isEpisode = season != null && episode != null)
    val meta = runCatching { metaId?.let { MetaDetailsRepository.peek(type, it) } }.getOrNull() ?: return fallback
    return meta.knownRuntimeMinutes(videoId, season, episode)?.let { it * 60 } ?: fallback
}

internal fun MetaDetails.knownRuntimeMinutes(videoId: String?, season: Int?, episode: Int?): Int? {
    val video = videos.firstOrNull { it.id == videoId }
        ?: videos.firstOrNull { season != null && it.season == season && it.episode == episode }
    val plausible = MIN_RUNTIME_MINUTES..MAX_RUNTIME_MINUTES
    return video?.runtime?.takeIf { it in plausible } ?: parseRuntimeMinutes(runtime)?.takeIf { it in plausible }
}
