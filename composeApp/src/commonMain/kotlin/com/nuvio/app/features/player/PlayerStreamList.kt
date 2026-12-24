package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.streams.LocalStreamSizeLabelFormat
import com.nuvio.app.features.streams.SharedStream
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamCard
import com.nuvio.app.features.streams.StreamCardSkeleton
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.displayAddonName
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.streams.isSelectableForPlayback
import com.nuvio.app.features.streams.rememberStreamSizeLabelFormat
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_no_streams_found
import nuvio.composeapp.generated.resources.player_audio_source_current
import nuvio.composeapp.generated.resources.player_audio_source_none
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerStreamList(
    streamsUiState: StreamsUiState,
    onStreamSelected: (StreamItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        start = 8.dp,
        top = 14.dp,
        end = 8.dp,
        bottom = 8.dp,
    ),
    currentStream: PlayerCurrentStream? = null,
    currentLabel: String? = null,
    sharedStream: SharedStream? = null,
    // Lote 4: modo áudio — tocar numa fonte usa só o áudio dela; só fonte direta serve.
    audioMode: Boolean = false,
    audioSourceUrl: String? = null,
    onAudioStreamSelected: ((StreamItem) -> Unit)? = null,
) {
    val debridSettings by remember {
        DebridSettingsRepository.ensureLoaded()
        DebridSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val streamBadgeSettings by remember {
        StreamBadgeSettingsRepository.ensureLoaded()
        StreamBadgeSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val streams = streamsUiState.allStreams
    val visibleGroups = streamsUiState.filteredGroups
    val listState = rememberLazyListState()
    var userScrolledList by remember { mutableStateOf(false) }
    var scrolledToCurrent by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) userScrolledList = true
        }
    }
    // As on TV, picking another addon filter starts at the top of its results.
    var shownFilter by remember { mutableStateOf(streamsUiState.selectedFilter) }
    LaunchedEffect(streamsUiState.selectedFilter) {
        if (streamsUiState.selectedFilter == shownFilter) return@LaunchedEffect
        shownFilter = streamsUiState.selectedFilter
        scrolledToCurrent = true
        listState.scrollToItem(0)
    }

    when {
        streams.isEmpty() && sharedStream == null && streamsUiState.isAnyLoading -> {
            Column(
                modifier = modifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(4) {
                    StreamCardSkeleton()
                }
            }
        }

        streams.isEmpty() && sharedStream == null -> {
            val error = visibleGroups.firstOrNull { it.error != null }?.error
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = error ?: stringResource(Res.string.compose_player_no_streams_found),
                    color = Color.White.copy(alpha = if (error == null) 0.7f else 0.85f),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        else -> {
            val streamKeys = remember(streams) { streams.stablePlayerKeys() }
            val currentStreamIndex = remember(streams, currentStream) {
                streams.currentPlayerStreamIndex(currentStream)
            }
            // The list opens on the stream playing now. Results keep arriving, so it may show up
            // after others; it is scrolled to then, unless the user has scrolled already.
            LaunchedEffect(currentStreamIndex) {
                if (currentStreamIndex < 0 || scrolledToCurrent || userScrolledList) return@LaunchedEffect
                scrolledToCurrent = true
                listState.scrollToItem(currentStreamIndex)
            }
            // Lista do som agrupada por addon, sem fonte inutil p/ audio
            // (ideia adaptada do JOTV 1.0.35, Apache-2.0): so fonte direta
            // fornece audio; torrent/debrid nao resolvido some da lista em
            // vez de aparecer morto. Calculado aqui fora da LazyColumn
            // porque displayAddonName() e @Composable.
            val audioGroups: List<Pair<String, List<StreamItem>>> = if (audioMode) {
                val grouped = streams
                    .filter { it.playableDirectUrl != null }
                    .groupBy { it.addonId }
                    .values
                val result = mutableListOf<Pair<String, List<StreamItem>>>()
                for (group in grouped) {
                    result += group.first().displayAddonName() to group
                }
                result
            } else {
                emptyList()
            }
            val formatStreamSize = rememberStreamSizeLabelFormat()
            CompositionLocalProvider(LocalStreamSizeLabelFormat provides formatStreamSize) {
            LazyColumn(
                state = listState,
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = contentPadding,
            ) {
                sharedStream?.let { shared ->
                    item(key = "shared_stream") {
                        StreamCard(
                            stream = shared.stream,
                            enabled = true,
                            appendInstantServiceToDefaultName = false,
                            showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                            showAddonLogo = streamBadgeSettings.showAddonLogo,
                            badgePlacement = streamBadgeSettings.badgePlacement,
                            isCurrent = true,
                            currentLabel = shared.label,
                            onClick = { onStreamSelected(shared.stream) },
                        )
                    }
                }
                if (audioMode) {
                    if (audioGroups.isEmpty() && !streamsUiState.isAnyLoading) {
                        item(key = "audio_none") {
                            Text(
                                text = stringResource(Res.string.player_audio_source_none),
                                color = Color.White.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                    }
                    audioGroups.forEach { (addonName, group) ->
                        item(key = "audio_group_$addonName") {
                            Text(
                                text = "$addonName \u00b7 ${group.size}",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        itemsIndexed(
                            items = group,
                            key = { index, stream -> "audio_" + stream.stableAudioKey() + "::" + index },
                        ) { _, stream ->
                            val isAudioSource = audioSourceUrl != null &&
                                stream.playableDirectUrl == audioSourceUrl
                            StreamCard(
                                stream = stream,
                                enabled = true,
                                appendInstantServiceToDefaultName = debridSettings.canResolvePlayableLinks &&
                                    !debridSettings.hasCustomStreamFormatting,
                                showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                                showAddonLogo = streamBadgeSettings.showAddonLogo,
                                badgePlacement = streamBadgeSettings.badgePlacement,
                                isCurrent = isAudioSource,
                                currentLabel = stringResource(Res.string.player_audio_source_current),
                                onClick = { onAudioStreamSelected?.invoke(stream) },
                            )
                        }
                    }
                } else {
                itemsIndexed(
                    items = streams,
                    key = { index, _ -> streamKeys[index] },
                ) { index, stream ->
                    StreamCard(
                        stream = stream,
                        enabled = stream.isSelectableForPlayback(debridSettings.canResolvePlayableLinks),
                        appendInstantServiceToDefaultName = debridSettings.canResolvePlayableLinks &&
                            !debridSettings.hasCustomStreamFormatting,
                        showFileSizeBadges = streamBadgeSettings.showFileSizeBadges,
                        showAddonLogo = streamBadgeSettings.showAddonLogo,
                        badgePlacement = streamBadgeSettings.badgePlacement,
                        isCurrent = index == currentStreamIndex,
                        currentLabel = currentLabel,
                        onClick = { onStreamSelected(stream) },
                    )
                }
                }
                if (streamsUiState.isAnyLoading) {
                    item {
                        StreamCardSkeleton()
                    }
                }
            }
            }
        }
    }
}

private fun StreamItem.stableAudioKey(): String =
    listOf(addonId, playableDirectUrl ?: streamLabel, streamLabel).joinToString("::")
