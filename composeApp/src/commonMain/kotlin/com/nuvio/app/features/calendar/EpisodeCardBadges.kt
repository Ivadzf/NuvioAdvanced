package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.parseEpisodeReleaseEpochMs

/** Episodio lancado ha no maximo isto e ainda nao assistido conta como novo. */
internal const val EPISODE_CARD_BADGE_NEW_WINDOW_MS = 7 * CALENDAR_DAY_MS

data class EpisodeCardBadge(
    /** Lancados e nao assistidos dentro da janela que o calendario guarda. */
    val remainingAired: Int,
    val hasNewEpisode: Boolean,
)

/**
 * Badge dos cards a partir do snapshot do calendario (sem rede nova).
 * Limite conhecido: o calendario corta episodios antigos (janela de
 * [CALENDAR_PAST_WINDOW_MS]/[CALENDAR_MAX_EPISODES]), entao [EpisodeCardBadge.remainingAired]
 * e o restante recente lancado, nao o total historico da serie.
 */
internal fun buildEpisodeCardBadges(
    series: List<CalendarSeries>,
    watched: CalendarWatched,
    nowMs: Long,
): Map<String, EpisodeCardBadge> {
    val badges = HashMap<String, EpisodeCardBadge>()
    for (show in series) {
        var remaining = 0
        var hasNew = false
        for (episode in show.episodes) {
            val releasedAt = parseEpisodeReleaseEpochMs(episode.released) ?: continue
            if (releasedAt > nowMs) continue
            val entry = CalendarEntry(
                key = "${show.contentId}:${episode.season}:${episode.episode}",
                contentId = show.contentId,
                contentType = show.contentType,
                name = show.name,
                poster = show.poster,
                background = show.background,
                episode = episode,
                releasedAt = releasedAt,
            )
            if (watched.contains(entry)) continue
            remaining += 1
            if (nowMs - releasedAt <= EPISODE_CARD_BADGE_NEW_WINDOW_MS) hasNew = true
        }
        if (remaining > 0) {
            badges[show.contentId] = EpisodeCardBadge(
                remainingAired = remaining,
                hasNewEpisode = hasNew,
            )
        }
    }
    return badges
}
