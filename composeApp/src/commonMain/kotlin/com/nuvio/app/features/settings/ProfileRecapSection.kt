package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watched.WatchedClock
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.normalizedMarkedAt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.profile_recap_active_days
import nuvio.composeapp.generated.resources.profile_recap_description
import nuvio.composeapp.generated.resources.profile_recap_empty
import nuvio.composeapp.generated.resources.profile_recap_episodes
import nuvio.composeapp.generated.resources.profile_recap_genres
import nuvio.composeapp.generated.resources.profile_recap_movies
import nuvio.composeapp.generated.resources.profile_recap_period_30d
import nuvio.composeapp.generated.resources.profile_recap_period_365d
import nuvio.composeapp.generated.resources.profile_recap_period_7d
import nuvio.composeapp.generated.resources.profile_recap_period_all
import nuvio.composeapp.generated.resources.profile_recap_section
import nuvio.composeapp.generated.resources.profile_recap_series
import nuvio.composeapp.generated.resources.profile_recap_time
import org.jetbrains.compose.resources.stringResource

/**
 * Local usage recap for the active profile, computed on-device from the
 * watched history already loaded for Profile Insights. Nothing is sent
 * anywhere: no telemetry, no new storage. Watch time reuses the same
 * per-title fallbacks as the insights total (115 min/movie, 42 min/episode)
 * and is labelled approximate in the UI.
 */
internal enum class ProfileRecapPeriod(val days: Long?) {
    LAST_7_DAYS(7L),
    LAST_30_DAYS(30L),
    LAST_365_DAYS(365L),
    ALL_TIME(null),
}

internal data class ProfileRecapStats(
    val movieCount: Int,
    val episodeCount: Int,
    val seriesCount: Int,
    val estimatedMinutes: Long,
    val activeDays: Int,
    val topGenres: List<String>,
)

internal fun buildProfileRecapStats(
    watchedItems: List<WatchedItem>,
    libraryItems: List<LibraryItem>,
    period: ProfileRecapPeriod,
    nowEpochMs: Long,
): ProfileRecapStats {
    val cutoff = period.days?.let { days -> nowEpochMs - days * ProfileRecapDayMs }
    val movieIds = mutableSetOf<String>()
    val episodeKeys = mutableSetOf<String>()
    val seriesIds = mutableSetOf<String>()
    val activeDayBuckets = mutableSetOf<Long>()
    val watchedTitleKeys = mutableSetOf<String>()

    watchedItems.forEach { rawItem ->
        val item = rawItem.normalizedMarkedAt()
        val markedAt = item.markedAtEpochMs
        if (markedAt <= 0L || markedAt > nowEpochMs) return@forEach
        if (cutoff != null && markedAt < cutoff) return@forEach
        val id = item.id.trim().takeIf { it.isNotBlank() } ?: return@forEach
        when (item.type.recapContentKind()) {
            "movie" -> if (item.season == null && item.episode == null) {
                movieIds += id
                watchedTitleKeys += "movie:$id"
                activeDayBuckets += markedAt / ProfileRecapDayMs
            }
            "series" -> if (item.season != null && item.episode != null) {
                episodeKeys += "$id:${item.season}:${item.episode}"
                seriesIds += id
                watchedTitleKeys += "series:$id"
                activeDayBuckets += markedAt / ProfileRecapDayMs
            }
        }
    }

    val genreCounts = HashMap<String, Int>()
    libraryItems.forEach { item ->
        val kind = item.type.recapContentKind() ?: return@forEach
        if ("$kind:${item.id.trim()}" !in watchedTitleKeys) return@forEach
        item.genres
            .flatMap { genre -> genre.split('&') }
            .map { genre -> genre.trim() }
            .filter { genre -> genre.isNotBlank() }
            .distinctBy { genre -> genre.lowercase() }
            .forEach { genre -> genreCounts[genre] = (genreCounts[genre] ?: 0) + 1 }
    }

    return ProfileRecapStats(
        movieCount = movieIds.size,
        episodeCount = episodeKeys.size,
        seriesCount = seriesIds.size,
        estimatedMinutes = movieIds.size * ProfileRecapFallbackMovieMinutes +
            episodeKeys.size * ProfileRecapFallbackEpisodeMinutes,
        activeDays = activeDayBuckets.size,
        topGenres = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenBy { it.key.lowercase() })
            .take(3)
            .map { it.key },
    )
}

private fun String.recapContentKind(): String? =
    when (trim().lowercase()) {
        "movie", "film" -> "movie"
        "series", "show", "tv", "tvshow", "anime" -> "series"
        else -> null
    }

@Composable
internal fun ProfileRecapSection(
    isTablet: Boolean,
    watchedItems: List<WatchedItem>,
    libraryItems: List<LibraryItem>,
) {
    var period by remember { mutableStateOf(ProfileRecapPeriod.LAST_30_DAYS) }
    val stats = remember(watchedItems, libraryItems, period) {
        buildProfileRecapStats(
            watchedItems = watchedItems,
            libraryItems = libraryItems,
            period = period,
            nowEpochMs = WatchedClock.nowEpochMs(),
        )
    }
    SettingsSection(
        title = stringResource(Res.string.profile_recap_section),
        isTablet = isTablet,
    ) {
        SettingsGroup(isTablet = isTablet) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.profile_recap_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileRecapPeriod.entries.forEach { option ->
                        FilterChip(
                            selected = period == option,
                            onClick = { period = option },
                            label = {
                                Text(
                                    text = stringResource(
                                        when (option) {
                                            ProfileRecapPeriod.LAST_7_DAYS ->
                                                Res.string.profile_recap_period_7d
                                            ProfileRecapPeriod.LAST_30_DAYS ->
                                                Res.string.profile_recap_period_30d
                                            ProfileRecapPeriod.LAST_365_DAYS ->
                                                Res.string.profile_recap_period_365d
                                            ProfileRecapPeriod.ALL_TIME ->
                                                Res.string.profile_recap_period_all
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }
                if (stats.movieCount == 0 && stats.episodeCount == 0) {
                    Text(
                        text = stringResource(Res.string.profile_recap_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ProfileRecapStatRow(
                        label = stringResource(Res.string.profile_recap_time),
                        value = profileRecapDurationLabel(stats.estimatedMinutes),
                    )
                    ProfileRecapStatRow(
                        label = stringResource(Res.string.profile_recap_movies),
                        value = stats.movieCount.toString(),
                    )
                    ProfileRecapStatRow(
                        label = stringResource(Res.string.profile_recap_episodes),
                        value = stats.episodeCount.toString(),
                    )
                    ProfileRecapStatRow(
                        label = stringResource(Res.string.profile_recap_series),
                        value = stats.seriesCount.toString(),
                    )
                    ProfileRecapStatRow(
                        label = stringResource(Res.string.profile_recap_active_days),
                        value = stats.activeDays.toString(),
                    )
                    if (stats.topGenres.isNotEmpty()) {
                        ProfileRecapStatRow(
                            label = stringResource(Res.string.profile_recap_genres),
                            value = stats.topGenres.joinToString(separator = ", "),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileRecapStatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun profileRecapDurationLabel(totalMinutes: Long): String {
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "~${hours}h ${minutes}min"
        hours > 0L -> "~${hours}h"
        else -> "~${minutes}min"
    }
}

private const val ProfileRecapDayMs = 24L * 60L * 60L * 1000L
private const val ProfileRecapFallbackMovieMinutes = 115L
private const val ProfileRecapFallbackEpisodeMinutes = 42L
