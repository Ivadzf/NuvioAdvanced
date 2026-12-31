package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.parseEpisodeReleaseEpochMs
import com.nuvio.app.core.time.releaseHasExactTime

/**
 * Proximo episodio de serie acompanhada, a partir do snapshot do
 * calendario (sem rede nova): alimenta o widget Upcoming. O
 * countdown em si vive em core/time ([com.nuvio.app.core.time.ReleaseCountdown]).
 */
data class UpcomingEpisode(
    val contentId: String,
    val contentType: String,
    val name: String,
    val season: Int,
    val episode: Int,
    val episodeTitle: String?,
    val released: String,
    val releasedAt: Long,
    val hasExactTime: Boolean,
)

/**
 * Episodios futuros das series acompanhadas, do mais proximo p/ o mais
 * longe. Mesma deduplicacao do calendario (mesmo nome/temporada/
 * episodio/data listado por dois alvos irmaos conta uma vez).
 */
internal fun upcomingEpisodes(
    series: List<CalendarSeries>,
    nowMs: Long,
    limit: Int = Int.MAX_VALUE,
): List<UpcomingEpisode> {
    val seen = HashSet<String>()
    val upcoming = ArrayList<UpcomingEpisode>()
    for (show in series) {
        for (episode in show.episodes) {
            val releasedAt = parseEpisodeReleaseEpochMs(episode.released) ?: continue
            if (releasedAt <= nowMs) continue
            if (!seen.add("${show.name.lowercase()}|${episode.season}|${episode.episode}|${episode.released}")) {
                continue
            }
            upcoming += UpcomingEpisode(
                contentId = show.contentId,
                contentType = show.contentType,
                name = show.name.ifBlank { show.contentId },
                season = episode.season,
                episode = episode.episode,
                episodeTitle = episode.title?.takeIf { it.isNotBlank() },
                released = episode.released,
                releasedAt = releasedAt,
                hasExactTime = releaseHasExactTime(episode.released),
            )
        }
    }
    return upcoming
        .sortedWith(
            compareBy<UpcomingEpisode> { it.releasedAt }
                .thenBy { it.name.lowercase() }
                .thenBy { it.season }
                .thenBy { it.episode },
        )
        .take(limit)
}
