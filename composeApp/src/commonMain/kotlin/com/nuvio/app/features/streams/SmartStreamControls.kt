package com.nuvio.app.features.streams

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.backdropControlColor
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.downloads.DownloadNetworkGuard
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class SmartStreamsState(
    val result: SmartStreamsResult?,
    val settings: SmartStreamSettings,
    val device: SmartDeviceProfile,
    /** Addons com fonte neste titulo, pros chips de ocultar manual. */
    val addonNames: List<String> = emptyList(),
    /** Sondagem precisa em andamento na lista (respondidas de total). */
    val preciseProbeProgress: PreciseProbeProgress? = null,
    /** Para de esperar a sondagem precisa; a lista fica como está. */
    val onCancelPreciseProbe: () -> Unit = {},
)

private const val SmartStreamsLoadingDebounceMs = 150L

@Composable
internal fun rememberSmartStreams(
    listState: StreamsUiState,
    allState: StreamsUiState,
    debridEnabled: Boolean,
    type: String,
    metaId: String?,
    videoId: String?,
    season: Int?,
    episode: Int?,
): SmartStreamsState {
    val settings by SmartStreamSettingsRepository.state.collectAsStateWithLifecycle()
    val onWifi by DownloadNetworkGuard.transportState.collectAsStateWithLifecycle()
    val device = remember(onWifi) { currentSmartDeviceProfile() }
    DisposableEffect(Unit) {
        onDispose { SmartStreamSettingsRepository.onStreamsScreenClosed() }
    }
    // Qualidade real (Lote 3): conforme as sondagens voltam, recomputa com
    // debounce curto pra lista não pular a cada resposta.
    val probeResults by StreamQualityProbe.results.collectAsStateWithLifecycle()
    // Bitrate medido chegando sem mudar linhas também reordena (sondagem
    // precisa: 1080p de bitrate péssimo cai).
    val probeBitrates by StreamQualityProbe.bitrates.collectAsStateWithLifecycle()
    val computed by produceState<Pair<String?, SmartStreamsResult>?>(
        initialValue = null,
        listState, allState, settings, device, debridEnabled,
        type, metaId, videoId, season, episode, probeResults, probeBitrates,
    ) {
        if (allState.isAnyLoading) delay(SmartStreamsLoadingDebounceMs)
        if (probeResults.isNotEmpty()) delay(200)
        value = withContext(SmartStreamRanking.dispatcher) {
            // Duracao real resolvida aqui dentro (peek no cache), fora da
            // composicao: a lista recomputa quando o meta ja esta quente.
            listState.selectedFilter to SmartStreamRanking.compute(
                listState = listState,
                settings = settings,
                device = device,
                debridEnabled = debridEnabled,
                runtimeSeconds = smartRuntimeSeconds(type, metaId, videoId, season, episode),
            )
        }
    }
    val result = computed?.takeIf { it.first == listState.selectedFilter }?.second
    // Sonda o topo da lista ordenada pelo declarado: é quem pode estar
    // mentindo na qualidade. Cache por URL faz isso terminar sozinho.
    // Lote 4: enfileirar é barato e deduplica dentro do probe, que roda em
    // escopo próprio — recompute não cancela mais a sondagem (era o bug do
    // Lote 3: o lote morria no primeiro recompute e nunca redisparava).
    // Topo ordenado primeiro, depois o resto da lista inteira.
    LaunchedEffect(result, allState, settings.verifyRealQuality) {
        if (!settings.verifyRealQuality) return@LaunchedEffect
        val ordered = buildList {
            result?.best?.stream?.let { add(it) }
            addAll(result?.sortedStreams.orEmpty())
            addAll(allState.groups.flatMap { it.streams })
        }
        StreamQualityProbe.enqueue(ordered)
    }
    // Sondagem precisa também na lista (pedido do Davi, 2026-12-26):
    // mesmo interruptor do autoplay, sem conceito duplicado. Mede as
    // primeiras candidatas (teto de fontes/tempo da sondagem precisa)
    // com progresso cancelável; a lista não trava — reordena conforme
    // as medições voltam, pelo cache da sondagem.
    var preciseProgress by remember { mutableStateOf<PreciseProbeProgress?>(null) }
    var preciseCancelled by remember { mutableStateOf(false) }
    val currentResult by rememberUpdatedState(result)
    val preciseCancelledNow by rememberUpdatedState(preciseCancelled)
    LaunchedEffect(settings.preciseProbeBeforeAutoPlay, allState.groups) {
        if (!settings.preciseProbeBeforeAutoPlay) {
            preciseProgress = null
            return@LaunchedEffect
        }
        // Espera a primeira ordenação pra sondar o topo de verdade.
        var waitedMs = 0L
        while (currentResult == null && waitedMs < 3_000L) {
            delay(100L)
            waitedMs += 100L
        }
        val ordered = buildList {
            currentResult?.best?.stream?.let { add(it) }
            addAll(currentResult?.sortedStreams.orEmpty())
            addAll(allState.groups.flatMap { it.streams })
        }
        val candidates = preciseProbeCandidates(ordered, StreamQualityProbe::isProbeable)
        if (candidates.isEmpty()) {
            preciseProgress = null
            return@LaunchedEffect
        }
        preciseCancelled = false
        StreamQualityProbe.probePrecisely(
            streams = candidates,
            timeoutMs = PRECISE_PROBE_TIMEOUT_MS,
            onProgress = { done, total ->
                preciseProgress = if (done >= total) null else PreciseProbeProgress(done, total)
            },
            isCancelled = { preciseCancelledNow },
        )
        preciseProgress = null
    }
    val addonNames = remember(allState.groups) {
        allState.groups
            .filter { it.streams.isNotEmpty() }
            .map { it.addonName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    return SmartStreamsState(
        result = result,
        settings = settings,
        device = device,
        addonNames = addonNames,
        preciseProbeProgress = preciseProgress,
        onCancelPreciseProbe = { preciseCancelled = true },
    )
}

private fun updateFilters(transform: (SmartStreamFilters) -> SmartStreamFilters) {
    SmartStreamSettingsRepository.update { it.copy(filters = transform(it.filters)) }
}

private fun updateHideRules(transform: (StreamHideRules) -> StreamHideRules) {
    SmartStreamSettingsRepository.update { it.copy(hideRules = transform(it.hideRules)) }
}

/** Mostrar tudo: limpa so-PT e o ocultar manual (filtros Smart ficam). */
internal fun showAllHiddenSources() {
    SmartStreamSettingsRepository.update {
        it.copy(
            onlyPortuguese = false,
            audioKindFilter = StreamAudioKindFilter.ANY,
            transportFilter = StreamTransportFilter.ANY,
            hideRules = StreamHideRules(),
        )
    }
}

/** Limpar tudo: filtros Smart + so-PT + ocultar manual. */
private fun clearAllStreamFilters() {
    SmartStreamSettingsRepository.update {
        it.copy(
            filters = SmartStreamFilters(),
            onlyPortuguese = false,
            audioKindFilter = StreamAudioKindFilter.ANY,
            transportFilter = StreamTransportFilter.ANY,
            hideRules = StreamHideRules(),
        )
    }
}

private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SmartStreamControls(
    state: SmartStreamsState,
    onPlay: (StreamItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    var showSort by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showBest by remember { mutableStateOf(false) }
    val result = state.result
    val best = result?.best

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (best != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .ambientLiquidGlass(
                        shape = RoundedCornerShape(16.dp),
                        tint = colors.accent,
                        fallback = colors.accent,
                        blurRadius = 14.dp,
                        refractionHeight = 8.dp,
                        staticFromBackdrop = true,
                    )
                    .combinedClickable(
                        onClick = { onPlay(best.stream) },
                        onLongClick = { showBest = true },
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.onAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = colors.onAccent)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.smart_streams_play_best),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.onAccent,
                        maxLines = 1,
                    )
                    val summary = best.info.summary(stringResource(Res.string.smart_streams_instant)).ifBlank { best.stream.addonName }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onAccent.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (result?.bestIsHidden == true) {
                        Text(
                            text = stringResource(Res.string.smart_streams_best_hidden_only),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onAccent.copy(alpha = 0.85f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmartBarButton(
                icon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = smartSortTitle(state.settings.sortMode),
                highlighted = false,
                trailing = {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = { showSort = true },
                modifier = Modifier.weight(1f),
            )
            SmartBarButton(
                icon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = stringResource(Res.string.smart_streams_filters),
                highlighted = state.settings.activeFilterCount > 0,
                trailing = if (state.settings.activeFilterCount > 0) {
                    {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 20.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = state.settings.activeFilterCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = colors.onAccent,
                            )
                        }
                    }
                } else {
                    null
                },
                onClick = { showFilters = true },
                modifier = Modifier.weight(1f),
            )
        }

        val chips = activeFilterChips(state.settings, rememberSmartLabels())
        if (chips.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chips.forEach { chip ->
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .ambientLiquidGlass(
                                    shape = CircleShape,
                                    tint = StreamGlassTint,
                                    fallback = backdropControlColor(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
                                    blurRadius = 14.dp,
                                    refractionHeight = 8.dp,
                                    staticFromBackdrop = true,
                                )
                                .border(1.dp, colors.accent.copy(alpha = 0.55f), CircleShape)
                                .clickable(onClick = chip.remove)
                                .padding(start = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                            )
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(Res.string.smart_streams_remove_filter, chip.label),
                                tint = colors.textPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(Res.string.smart_streams_clear_all),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { clearAllStreamFilters() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
        }

        state.preciseProbeProgress?.let { progress ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(
                        Res.string.precise_probe_progress,
                        progress.doneSources,
                        progress.totalSources,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(Res.string.smart_streams_precise_probe_cancel),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { state.onCancelPreciseProbe() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
        }

        if (result != null && result.totalCount > 0) {
            val order = when (state.settings.sortMode) {
                SmartSortMode.BEST_MATCH -> stringResource(Res.string.smart_streams_order_best)
                SmartSortMode.HIGHEST_QUALITY -> stringResource(Res.string.smart_streams_order_quality)
                SmartSortMode.SMALLEST_FILE -> stringResource(Res.string.smart_streams_order_smallest)
                SmartSortMode.LARGEST_FILE -> stringResource(Res.string.smart_streams_order_largest)
                SmartSortMode.ADDON_ORDER -> stringResource(Res.string.smart_streams_order_addon)
            }
            Text(
                text = stringResource(Res.string.smart_streams_count, result.shownCount, result.totalCount, order),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
                color = colors.textMuted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        if (result != null && result.hiddenCount > 0) {
            SmartHiddenNotice(
                hiddenCount = result.hiddenCount,
                showingHiddenOnly = result.showingHiddenOnly,
            )
        }
    }

    if (showSort) SmartSortSheet(state = state, onDismiss = { showSort = false })
    if (showFilters) SmartFiltersSheet(state = state, onDismiss = { showFilters = false })
    if (showBest && best != null) {
        SmartBestSheet(
            state = state,
            best = best,
            onPlay = { onPlay(best.stream) },
            onDismiss = { showBest = false },
        )
    }
}

/**
 * Contador de fontes escondidas (so-PT/ocultar manual) + Mostrar tudo.
 * Tambem usado com a ordenacao inteligente desligada, onde os controles
 * Smart nao aparecem mas o filtro continua valendo pra lista.
 */
@Composable
internal fun SmartHiddenNotice(
    hiddenCount: Int,
    showingHiddenOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (showingHiddenOnly) {
                stringResource(Res.string.smart_streams_hidden_only_showing, hiddenCount)
            } else {
                stringResource(Res.string.smart_streams_hidden_count, hiddenCount)
            },
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(Res.string.smart_streams_show_all),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { showAllHiddenSources() }
                .padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun SmartBarButton(
    icon: @Composable () -> Unit,
    label: String,
    highlighted: Boolean,
    trailing: (@Composable () -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .ambientLiquidGlass(
                shape = shape,
                tint = StreamGlassTint,
                fallback = backdropControlColor(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
                blurRadius = 14.dp,
                refractionHeight = 8.dp,
                staticFromBackdrop = true,
            )
            .then(if (highlighted) Modifier.border(1.dp, colors.accent.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Box(contentAlignment = Alignment.Center) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides colors.textPrimary,
            ) { icon() }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        trailing?.invoke()
    }
}

private data class SmartFilterChip(val label: String, val remove: () -> Unit)

private fun activeFilterChips(settings: SmartStreamSettings, labels: SmartLabels): List<SmartFilterChip> = buildList {
    val filters = settings.filters
    if (settings.onlyPortuguese) {
        add(
            SmartFilterChip(labels.onlyPortuguese) {
                SmartStreamSettingsRepository.update { it.copy(onlyPortuguese = false) }
            },
        )
    }
    when (settings.audioKindFilter) {
        StreamAudioKindFilter.ANY -> Unit
        StreamAudioKindFilter.DUBBED_ONLY -> add(
            SmartFilterChip(labels.dubbedOnly) {
                SmartStreamSettingsRepository.update { it.copy(audioKindFilter = StreamAudioKindFilter.ANY) }
            },
        )
        StreamAudioKindFilter.SUBTITLED_ONLY -> add(
            SmartFilterChip(labels.subtitledOnly) {
                SmartStreamSettingsRepository.update { it.copy(audioKindFilter = StreamAudioKindFilter.ANY) }
            },
        )
    }
    when (settings.transportFilter) {
        StreamTransportFilter.ANY -> Unit
        StreamTransportFilter.DIRECT_ONLY -> add(
            SmartFilterChip(labels.directOnly) {
                SmartStreamSettingsRepository.update { it.copy(transportFilter = StreamTransportFilter.ANY) }
            },
        )
        StreamTransportFilter.P2P_ONLY -> add(
            SmartFilterChip(labels.p2pOnly) {
                SmartStreamSettingsRepository.update { it.copy(transportFilter = StreamTransportFilter.ANY) }
            },
        )
    }
    if (settings.hideRules.isActive) {
        add(
            SmartFilterChip(labels.hiddenRules(settings.hideRules.activeCount)) {
                updateHideRules { StreamHideRules() }
            },
        )
    }
    SmartResolution.entries.reversed().filter { it in filters.resolutions }.forEach { value ->
        add(SmartFilterChip(value.label) { updateFilters { it.copy(resolutions = it.resolutions - value) } })
    }
    SmartHdrFilter.entries.filter { it in filters.hdr }.forEach { value ->
        add(SmartFilterChip(value.label) { updateFilters { it.copy(hdr = it.hdr - value) } })
    }
    SmartCodec.entries.filter { it in filters.codecs }.forEach { value ->
        add(SmartFilterChip(labels.codec(value)) { updateFilters { it.copy(codecs = it.codecs - value) } })
    }
    SmartAudio.entries.filter { it in filters.audio }.forEach { value ->
        add(SmartFilterChip(labels.audio(value)) { updateFilters { it.copy(audio = it.audio - value) } })
    }
    SmartSource.entries.reversed().filter { it in filters.sources }.forEach { value ->
        add(SmartFilterChip(value.label) { updateFilters { it.copy(sources = it.sources - value) } })
    }
    filters.maxSizeGb?.let { gb ->
        add(SmartFilterChip(labels.underSize(gb)) { updateFilters { it.copy(maxSizeGb = null) } })
    }
    if (filters.instantOnly) add(SmartFilterChip(labels.instantOnly) { updateFilters { it.copy(instantOnly = false) } })
    if (!filters.hideLowQuality) {
        add(SmartFilterChip(labels.showingLowQuality) { updateFilters { it.copy(hideLowQuality = true) } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        scope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }
    val scrollState = rememberScrollState()
    val closing = sheetState.targetValue == SheetValue.Hidden
    LaunchedEffect(closing) {
        if (closing) scrollState.stopScroll()
    }
    NuvioModalBottomSheet(scrollContent = false, onDismissRequest = close, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState, enabled = !closing)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content(close)
        }
    }
}

@Composable
private fun SheetTitle(text: String, subtitle: String? = null) {
    Column(modifier = Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.nuvio.colors.textPrimary,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
        color = MaterialTheme.nuvio.colors.textMuted,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.nuvio.colors.surfaceCard),
        content = content,
    )
}

@Composable
private fun GroupDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp)
            .height(1.dp)
            .background(MaterialTheme.nuvio.colors.borderSubtle),
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textMuted,
                uncheckedTrackColor = colors.borderDefault,
            ),
        )
    }
}

@Composable
private fun <T> Segmented(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(colors.surfaceCard)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(11.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isSelected) colors.accent else Color.Transparent)
                    .clickable { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (isSelected) colors.onAccent else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipSection(
    title: String,
    options: List<T>,
    selected: Set<T>,
    label: (T) -> String,
    onToggle: (T) -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { option ->
                val isSelected = option in selected
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) colors.accent.copy(alpha = 0.14f) else colors.surfaceCard)
                        .border(
                            1.dp,
                            if (isSelected) colors.accent.copy(alpha = 0.6f) else colors.borderDefault,
                            CircleShape,
                        )
                        .clickable { onToggle(option) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label(option),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (isSelected) colors.textPrimary else colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Boolean = false) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.accent)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = colors.onAccent)
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.onAccent,
        )
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, colors.borderDefault, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun SmartSortSheet(state: SmartStreamsState, onDismiss: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    SmartSheet(onDismiss = onDismiss) { close ->
        SheetTitle(stringResource(Res.string.smart_streams_sort_title))
        GroupCard {
            SmartSortMode.entries.forEachIndexed { index, mode ->
                if (index > 0) GroupDivider()
                val isSelected = mode == state.settings.sortMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 62.dp)
                        .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable {
                            SmartStreamSettingsRepository.update { it.copy(sortMode = mode) }
                            close()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = smartSortTitle(mode),
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(text = smartSortDescription(mode), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                    }
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .border(2.dp, if (isSelected) colors.accent else colors.borderStrong, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(colors.accent))
                        }
                    }
                }
            }
        }
        GroupCard {
            SwitchRow(
                title = stringResource(Res.string.smart_streams_verify_quality),
                subtitle = stringResource(Res.string.smart_streams_verify_quality_description),
                checked = state.settings.verifyRealQuality,
                onCheckedChange = { checked -> SmartStreamSettingsRepository.update { it.copy(verifyRealQuality = checked) } },
            )
            GroupDivider()
            // Mesmo interruptor da sondagem precisa do autoplay
            // (Configurações → Reprodução): ligado, mede as primeiras
            // fontes aqui na lista também e reordena pelo bitrate real.
            SwitchRow(
                title = stringResource(Res.string.precise_probe_title),
                subtitle = stringResource(Res.string.precise_probe_description),
                checked = state.settings.preciseProbeBeforeAutoPlay,
                onCheckedChange = { checked ->
                    SmartStreamSettingsRepository.update { it.copy(preciseProbeBeforeAutoPlay = checked) }
                },
            )
            GroupDivider()
            SwitchRow(
                title = stringResource(Res.string.smart_streams_remember),
                subtitle = stringResource(Res.string.smart_streams_remember_description),
                checked = state.settings.rememberChoices,
                onCheckedChange = { checked -> SmartStreamSettingsRepository.update { it.copy(rememberChoices = checked) } },
            )
        }
    }
}

@Composable
private fun SmartFiltersSheet(state: SmartStreamsState, onDismiss: () -> Unit) {
    val labels = rememberSmartLabels()
    SmartSheet(onDismiss = onDismiss) { close ->
        SheetTitle(stringResource(Res.string.smart_streams_filters))
        SmartFilterSections(
            settings = state.settings,
            labels = labels,
            availableAddons = state.addonNames,
            hiddenCount = state.result?.hiddenCount ?: 0,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = stringResource(Res.string.smart_streams_reset),
                onClick = { clearAllStreamFilters() },
                modifier = Modifier.weight(1f),
            )
            PrimaryButton(
                text = stringResource(Res.string.smart_streams_show_count, state.result?.shownCount ?: 0),
                onClick = close,
                modifier = Modifier.weight(2f),
            )
        }
    }
}

@Composable
private fun SmartFilterSections(
    settings: SmartStreamSettings,
    labels: SmartLabels,
    availableAddons: List<String> = emptyList(),
    hiddenCount: Int = 0,
) {
    val filters = settings.filters
    GroupCard {
        SwitchRow(
            title = stringResource(Res.string.smart_streams_only_portuguese),
            subtitle = stringResource(Res.string.smart_streams_only_portuguese_description),
            checked = settings.onlyPortuguese,
            onCheckedChange = { checked ->
                SmartStreamSettingsRepository.update { it.copy(onlyPortuguese = checked) }
            },
        )
    }
    val anyFilterLabel = stringResource(Res.string.smart_streams_filter_any)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_audio_kind))
        Segmented(
            options = StreamAudioKindFilter.entries,
            selected = settings.audioKindFilter,
            label = { value ->
                when (value) {
                    StreamAudioKindFilter.ANY -> anyFilterLabel
                    StreamAudioKindFilter.DUBBED_ONLY -> labels.dubbedOnly
                    StreamAudioKindFilter.SUBTITLED_ONLY -> labels.subtitledOnly
                }
            },
            onSelect = { value ->
                SmartStreamSettingsRepository.update { it.copy(audioKindFilter = value) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_transport_only))
        Segmented(
            options = StreamTransportFilter.entries,
            selected = settings.transportFilter,
            label = { value ->
                when (value) {
                    StreamTransportFilter.ANY -> anyFilterLabel
                    StreamTransportFilter.DIRECT_ONLY -> labels.directOnly
                    StreamTransportFilter.P2P_ONLY -> labels.p2pOnly
                }
            },
            onSelect = { value ->
                SmartStreamSettingsRepository.update { it.copy(transportFilter = value) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    ChipSection(
        title = stringResource(Res.string.smart_streams_section_resolution),
        options = SmartResolution.entries.reversed(),
        selected = filters.resolutions,
        label = { it.label },
        onToggle = { value -> updateFilters { it.copy(resolutions = it.resolutions.toggle(value)) } },
    )
    ChipSection(
        title = stringResource(Res.string.smart_streams_section_hdr),
        options = SmartHdrFilter.entries,
        selected = filters.hdr,
        label = { it.label },
        onToggle = { value -> updateFilters { it.copy(hdr = it.hdr.toggle(value)) } },
    )
    ChipSection(
        title = stringResource(Res.string.smart_streams_section_video),
        options = listOf(SmartCodec.HEVC, SmartCodec.H264, SmartCodec.AV1),
        selected = filters.codecs,
        label = { labels.codec(it) },
        onToggle = { value -> updateFilters { it.copy(codecs = it.codecs.toggle(value)) } },
    )
    ChipSection(
        title = stringResource(Res.string.smart_streams_section_audio),
        options = SmartAudio.entries,
        selected = filters.audio,
        label = { labels.audio(it) },
        onToggle = { value -> updateFilters { it.copy(audio = it.audio.toggle(value)) } },
    )
    ChipSection(
        title = stringResource(Res.string.smart_streams_section_source),
        options = listOf(SmartSource.REMUX, SmartSource.BLURAY, SmartSource.WEBDL, SmartSource.WEBRIP),
        selected = filters.sources,
        label = { it.label },
        onToggle = { value -> updateFilters { it.copy(sources = it.sources.toggle(value)) } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_file_size))
        Segmented(
            options = listOf<Int?>(null, 5, 10, 20, 30),
            selected = filters.maxSizeGb,
            label = { gb -> if (gb == null) labels.sizeAny else labels.sizeUnder(gb) },
            onSelect = { gb -> updateFilters { it.copy(maxSizeGb = gb) } },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    GroupCard {
        SwitchRow(
            title = stringResource(Res.string.smart_streams_instant_only),
            subtitle = stringResource(Res.string.smart_streams_instant_only_description),
            checked = filters.instantOnly,
            onCheckedChange = { checked -> updateFilters { it.copy(instantOnly = checked) } },
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(Res.string.smart_streams_hide_low_quality),
            subtitle = stringResource(Res.string.smart_streams_hide_low_quality_description),
            checked = filters.hideLowQuality,
            onCheckedChange = { checked -> updateFilters { it.copy(hideLowQuality = checked) } },
        )
    }
    HideSourcesSections(
        settings = settings,
        labels = labels,
        availableAddons = availableAddons,
        hiddenCount = hiddenCount,
    )
}

/**
 * Ocultar manual estilo NuvioTV Cinema: por addon, qualidade declarada,
 * transporte ou texto no nome. Sem prova nao esconde (qualidade/transporte
 * nao declarado fica). Contador + Mostrar tudo no fim.
 */
@Composable
private fun HideSourcesSections(
    settings: SmartStreamSettings,
    labels: SmartLabels,
    availableAddons: List<String>,
    hiddenCount: Int,
) {
    val rules = settings.hideRules
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_hide_sources))
        Text(
            text = stringResource(Res.string.smart_streams_hide_sources_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    val addonOptions = (availableAddons + rules.addonNames)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }
    if (addonOptions.isNotEmpty()) {
        ChipSection(
            title = stringResource(Res.string.smart_streams_hide_by_addon),
            options = addonOptions,
            selected = addonOptions.filter { option ->
                rules.addonNames.any { it.equals(option, ignoreCase = true) }
            }.toSet(),
            label = { it },
            onToggle = { option ->
                updateHideRules { current ->
                    val alreadyHidden = current.addonNames.any { it.equals(option, ignoreCase = true) }
                    current.copy(
                        addonNames = if (alreadyHidden) {
                            current.addonNames.filterNot { it.equals(option, ignoreCase = true) }.toSet()
                        } else {
                            current.addonNames + option
                        },
                    )
                }
            },
        )
    }
    ChipSection(
        title = stringResource(Res.string.smart_streams_hide_by_quality),
        options = SmartResolution.entries.reversed(),
        selected = rules.qualities,
        label = { it.label },
        onToggle = { value -> updateHideRules { it.copy(qualities = it.qualities.toggle(value)) } },
    )
    ChipSection(
        title = stringResource(Res.string.smart_streams_hide_by_transport),
        options = StreamTransportBucket.entries,
        selected = StreamTransportBucket.entries
            .filter { bucket -> bucket.kinds.all { it in rules.transports } }
            .toSet(),
        label = { bucket -> labels.transportBucket(bucket) },
        onToggle = { bucket ->
            updateHideRules { current ->
                val alreadyHidden = bucket.kinds.all { it in current.transports }
                current.copy(
                    transports = if (alreadyHidden) {
                        current.transports - bucket.kinds
                    } else {
                        current.transports + bucket.kinds
                    },
                )
            }
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_hide_by_text))
        HideTextField(
            value = rules.nameContains,
            onValueChange = { text ->
                updateHideRules { it.copy(nameContains = text.take(80)) }
            },
        )
    }
    if (StreamVisibility.isActive(settings)) {
        if (hiddenCount > 0) {
            SmartHiddenNotice(
                hiddenCount = hiddenCount,
                showingHiddenOnly = false,
            )
        } else {
            // Nas Configuracoes nao ha titulo aberto pra contar escondidas:
            // fica so o Mostrar tudo.
            SecondaryButton(
                text = stringResource(Res.string.smart_streams_show_all),
                onClick = { showAllHiddenSources() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun HideTextField(value: String, onValueChange: (String) -> Unit) {
    // Campo local sincronizado: digitar nao pode ser atropelado pelo estado
    // persistido, e limpar por fora (Mostrar tudo) reflete aqui.
    var text by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != text && value.isEmpty()) text = value
    }
    com.nuvio.app.core.ui.NuvioInputField(
        value = text,
        onValueChange = { next ->
            text = next
            onValueChange(next)
        },
        placeholder = stringResource(Res.string.smart_streams_hide_by_text_placeholder),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun SmartStreamPreferencesSheet(onDismiss: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    val settings by SmartStreamSettingsRepository.state.collectAsStateWithLifecycle()
    val addonsState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val labels = rememberSmartLabels()
    SmartSheet(onDismiss = onDismiss) { _ ->
        SheetTitle(stringResource(Res.string.smart_streams_preferences_title), stringResource(Res.string.smart_streams_preferences_description))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(Res.string.smart_streams_section_sort))
            GroupCard {
                SmartSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) GroupDivider()
                    val isSelected = mode == settings.sortMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { SmartStreamSettingsRepository.update { it.copy(sortMode = mode) } }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = smartSortTitle(mode),
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Text(text = smartSortDescription(mode), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                        }
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        GroupCard {
            QualityProfileRow(settings.qualityProfile)
            GroupDivider()
            SettingSegmentRow(title = stringResource(Res.string.smart_streams_highest_resolution)) {
                Segmented(
                    options = SmartResolutionLimit.entries,
                    selected = settings.resolutionLimit,
                    label = { labels.limit(it) },
                    onSelect = { value -> SmartStreamSettingsRepository.update { it.copy(resolutionLimit = value) } },
                    modifier = Modifier.width(180.dp),
                )
            }
            GroupDivider()
            SettingSegmentRow(title = stringResource(Res.string.smart_streams_on_mobile_data)) {
                Segmented(
                    options = SmartMobileData.entries,
                    selected = settings.mobileData,
                    label = { labels.mobile(it) },
                    onSelect = { value -> SmartStreamSettingsRepository.update { it.copy(mobileData = value) } },
                    modifier = Modifier.width(180.dp),
                )
            }
            GroupDivider()
            SwitchRow(
                title = stringResource(Res.string.smart_streams_remember),
                subtitle = stringResource(Res.string.smart_streams_remember_description),
                checked = settings.rememberChoices,
                onCheckedChange = { checked -> SmartStreamSettingsRepository.update { it.copy(rememberChoices = checked) } },
            )
        }
        SmartCriteriaOrderSection(settings = settings)
        SmartAddonPrioritySection(settings = settings, addonsState = addonsState)
        SmartWaitModeSection(settings = settings)
        SecondaryButton(
            text = stringResource(Res.string.smart_streams_custom_reset),
            onClick = { SmartStreamSettingsRepository.resetCustomOrder() },
            modifier = Modifier.fillMaxWidth(),
        )
        SmartFilterSections(settings = settings, labels = labels)
        SecondaryButton(
            text = stringResource(Res.string.smart_streams_reset),
            onClick = { clearAllStreamFilters() },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SmartCriteriaOrderSection(settings: SmartStreamSettings) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_criteria))
        Text(
            text = stringResource(Res.string.smart_streams_criteria_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        DraggableOrderList(
            items = settings.criteriaOrder.normalizedCriteriaOrder(),
            keyOf = { it.name },
            labelOf = { criterion -> smartCriterionLabel(criterion) },
            onReorder = { order ->
                SmartStreamSettingsRepository.update { it.copy(criteriaOrder = order) }
            },
        )
    }
}

private data class AddonPriorityItem(val id: String, val name: String)

@Composable
private fun SmartAddonPrioritySection(
    settings: SmartStreamSettings,
    addonsState: com.nuvio.app.features.addons.AddonsUiState,
) {
    val installed = remember(addonsState, settings.addonPriority) {
        val addons = addonsState.addons.enabledAddons().mapNotNull { addon ->
            val manifest = addon.manifest ?: return@mapNotNull null
            AddonPriorityItem(id = manifest.id, name = addon.displayTitle)
        }.distinctBy { it.id }
        val byId = addons.associateBy { it.id }
        val prioritized = settings.addonPriority.mapNotNull { byId[it] }
        prioritized + addons.filter { it.id !in settings.addonPriority }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_addon_priority))
        Text(
            text = stringResource(Res.string.smart_streams_addon_priority_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (installed.isEmpty()) {
            Text(
                text = stringResource(Res.string.smart_streams_addon_priority_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.nuvio.colors.textMuted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            DraggableOrderList(
                items = installed,
                keyOf = { it.id },
                labelOf = { item -> item.name to null },
                onReorder = { order ->
                    SmartStreamSettingsRepository.update {
                        it.copy(addonPriority = order.map { item -> item.id })
                    }
                },
            )
        }
    }
}

@Composable
private fun SmartWaitModeSection(settings: SmartStreamSettings) {
    val colors = MaterialTheme.nuvio.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(Res.string.smart_streams_section_wait))
        GroupCard {
            SmartWaitMode.entries.forEachIndexed { index, mode ->
                if (index > 0) GroupDivider()
                val isSelected = mode == settings.waitMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable {
                            SmartStreamSettingsRepository.update { it.copy(waitMode = mode) }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = smartWaitModeTitle(mode),
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = smartWaitModeDescription(mode),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                    if (isSelected) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun smartCriterionLabel(criterion: SmartSortCriterion): Pair<String, String?> = when (criterion) {
    SmartSortCriterion.AUDIO_GROUP ->
        stringResource(Res.string.smart_streams_criterion_audio) to
            stringResource(Res.string.smart_streams_criterion_audio_description)
    SmartSortCriterion.ADDON_PRIORITY ->
        stringResource(Res.string.smart_streams_criterion_addon) to
            stringResource(Res.string.smart_streams_criterion_addon_description)
    SmartSortCriterion.COMPATIBILITY ->
        stringResource(Res.string.smart_streams_criterion_compatibility) to
            stringResource(Res.string.smart_streams_criterion_compatibility_description)
    SmartSortCriterion.QUALITY ->
        stringResource(Res.string.smart_streams_criterion_quality) to
            stringResource(Res.string.smart_streams_criterion_quality_description)
    SmartSortCriterion.SMART_SCORE ->
        stringResource(Res.string.smart_streams_criterion_score) to
            stringResource(Res.string.smart_streams_criterion_score_description)
    SmartSortCriterion.INSTANT ->
        stringResource(Res.string.smart_streams_criterion_instant) to
            stringResource(Res.string.smart_streams_criterion_instant_description)
    SmartSortCriterion.TRANSPORT ->
        stringResource(Res.string.smart_streams_criterion_transport) to
            stringResource(Res.string.smart_streams_criterion_transport_description)
    SmartSortCriterion.SIZE_SEEDS ->
        stringResource(Res.string.smart_streams_criterion_size_seeds) to
            stringResource(Res.string.smart_streams_criterion_size_seeds_description)
}

@Composable
private fun smartWaitModeTitle(mode: SmartWaitMode): String = when (mode) {
    SmartWaitMode.CURRENT -> stringResource(Res.string.smart_streams_wait_current)
    SmartWaitMode.WAIT_ALL -> stringResource(Res.string.smart_streams_wait_all)
    SmartWaitMode.FIRST_GOOD -> stringResource(Res.string.smart_streams_wait_first_good)
}

@Composable
private fun smartWaitModeDescription(mode: SmartWaitMode): String = when (mode) {
    SmartWaitMode.CURRENT -> stringResource(Res.string.smart_streams_wait_current_description)
    SmartWaitMode.WAIT_ALL -> stringResource(Res.string.smart_streams_wait_all_description)
    SmartWaitMode.FIRST_GOOD -> stringResource(Res.string.smart_streams_wait_first_good_description)
}

private fun <T> List<T>.movedItem(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * Lista arrastavel pela alca (Frente 2): arrastar troca com o vizinho ao
 * passar de metade da linha e salva a cada troca. A copia local segura a
 * ordem durante o arrasto; fora dele, segue a lista que vem de fora
 * (troca de perfil, redefinir).
 */
@Composable
private fun <T> DraggableOrderList(
    items: List<T>,
    keyOf: (T) -> String,
    labelOf: @Composable (T) -> Pair<String, String?>,
    onReorder: (List<T>) -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    val rowHeightPx = with(LocalDensity.current) { 64.dp.toPx() }
    var localItems by remember { mutableStateOf(items) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetPx by remember { mutableStateOf(0f) }
    val currentOnReorder by rememberUpdatedState(onReorder)
    LaunchedEffect(items) {
        if (draggingKey == null) localItems = items
    }
    GroupCard {
        localItems.forEachIndexed { index, item ->
            if (index > 0) GroupDivider()
            val key = keyOf(item)
            val isDragging = key == draggingKey
            val (title, subtitle) = labelOf(item)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .then(
                        if (isDragging) {
                            Modifier
                                .zIndex(1f)
                                .offset { IntOffset(0, dragOffsetPx.roundToInt()) }
                                .background(colors.accent.copy(alpha = 0.14f))
                        } else {
                            Modifier
                        },
                    )
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textMuted,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pointerInput(key) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingKey = key
                                    dragOffsetPx = 0f
                                },
                                onDragEnd = {
                                    draggingKey = null
                                    dragOffsetPx = 0f
                                },
                                onDragCancel = {
                                    draggingKey = null
                                    dragOffsetPx = 0f
                                },
                            ) { change, dragAmount ->
                                change.consume()
                                var offset = dragOffsetPx + dragAmount.y
                                var list = localItems
                                var currentIndex = list.indexOfFirst { keyOf(it) == key }
                                while (offset > rowHeightPx / 2 && currentIndex in 0 until list.lastIndex) {
                                    list = list.movedItem(currentIndex, currentIndex + 1)
                                    currentIndex += 1
                                    offset -= rowHeightPx
                                }
                                while (offset < -rowHeightPx / 2 && currentIndex > 0) {
                                    list = list.movedItem(currentIndex, currentIndex - 1)
                                    currentIndex -= 1
                                    offset += rowHeightPx
                                }
                                if (list !== localItems) {
                                    localItems = list
                                    currentOnReorder(list)
                                }
                                dragOffsetPx = offset
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Menu,
                        contentDescription = stringResource(Res.string.smart_streams_drag_handle, title),
                        tint = colors.textMuted,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartBestSheet(
    state: SmartStreamsState,
    best: SmartPick,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    val device = state.device
    val labels = rememberSmartLabels()
    SmartSheet(onDismiss = onDismiss) { close ->
        val streamName = listOfNotNull(best.stream.addonName, best.stream.streamLabel.takeIf { it.isNotBlank() })
            .joinToString(" · ")
        SheetTitle(stringResource(Res.string.smart_streams_best_title), streamName)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(Res.string.smart_streams_this_device))
            GroupCard {
                InfoRow(stringResource(Res.string.smart_streams_screen), smartScreenLabel(device))
                GroupDivider()
                InfoRow(stringResource(Res.string.smart_streams_smooth_video), smartVideoLabel(device))
                GroupDivider()
                InfoRow(stringResource(Res.string.smart_streams_memory), device.memoryLabel)
                GroupDivider()
                InfoRow(stringResource(Res.string.smart_streams_connection), smartConnectionLabel(device.onWifi))
            }
        }

        if (best.reasons.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(Res.string.smart_streams_why))
                GroupCard {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        best.reasons.forEach { reason ->
                            Row(
                                modifier = Modifier.heightIn(min = 40.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(text = smartReasonText(reason), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                            }
                        }
                    }
                }
            }
        }

        GroupCard {
            QualityProfileRow(state.settings.qualityProfile)
            GroupDivider()
            SettingSegmentRow(title = stringResource(Res.string.smart_streams_highest_resolution)) {
                Segmented(
                    options = SmartResolutionLimit.entries,
                    selected = state.settings.resolutionLimit,
                    label = { labels.limit(it) },
                    onSelect = { value -> SmartStreamSettingsRepository.update { it.copy(resolutionLimit = value) } },
                    modifier = Modifier.width(180.dp),
                )
            }
            GroupDivider()
            SettingSegmentRow(title = stringResource(Res.string.smart_streams_on_mobile_data)) {
                Segmented(
                    options = SmartMobileData.entries,
                    selected = state.settings.mobileData,
                    label = { labels.mobile(it) },
                    onSelect = { value -> SmartStreamSettingsRepository.update { it.copy(mobileData = value) } },
                    modifier = Modifier.width(180.dp),
                )
            }
        }

        PrimaryButton(
            text = stringResource(Res.string.smart_streams_play_this),
            icon = true,
            onClick = {
                close()
                onPlay()
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun QualityProfileRow(selected: SmartQualityProfile) {
    val colors = MaterialTheme.nuvio.colors
    val names = mapOf(
        SmartQualityProfile.EFFICIENCY to stringResource(Res.string.smart_streams_quality_efficiency),
        SmartQualityProfile.BALANCED to stringResource(Res.string.smart_streams_quality_balanced),
        SmartQualityProfile.MAXIMUM to stringResource(Res.string.smart_streams_quality_maximum),
    )
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.smart_streams_quality_title),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        Segmented(
            options = SmartQualityProfile.entries,
            selected = selected,
            label = { names.getValue(it) },
            onSelect = { value -> SmartStreamSettingsRepository.update { it.copy(qualityProfile = value) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(
                when (selected) {
                    SmartQualityProfile.EFFICIENCY -> Res.string.smart_streams_quality_efficiency_description
                    SmartQualityProfile.BALANCED -> Res.string.smart_streams_quality_balanced_description
                    SmartQualityProfile.MAXIMUM -> Res.string.smart_streams_quality_maximum_description
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun SettingSegmentRow(title: String, control: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.nuvio.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        control()
    }
}

@Composable
internal fun SmartFiltersEmptyBlock(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.smart_streams_empty_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        Text(
            text = stringResource(Res.string.smart_streams_empty_message),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted,
        )
        SecondaryButton(
            text = stringResource(Res.string.smart_streams_clear_filters),
            onClick = { clearAllStreamFilters() },
            modifier = Modifier.width(200.dp),
        )
    }
}

internal fun LazyListScope.smartSortedStreamSection(
    streams: List<StreamItem>,
    bestStream: StreamItem?,
    debridEnabled: Boolean,
    appendInstantServiceToDefaultName: Boolean,
    showFileSizeBadges: Boolean,
    showAddonLogo: Boolean,
    badgePlacement: StreamBadgePlacement,
    torrentNotSupportedText: String,
    onStreamSelected: (stream: StreamItem, resumePositionMs: Long?, resumeProgressFraction: Float?) -> Unit,
    onStreamLongPress: (StreamItem) -> Unit,
    resumePositionMs: Long?,
    resumeProgressFraction: Float?,
) {
    itemsIndexed(
        items = streams,
        key = { index, stream ->
            streamCardRenderKey(sectionKey = "smart", sourceIndex = 0, itemIndex = index, stream = stream)
        },
    ) { _, stream ->
        val pendingUrls by StreamQualityProbe.pending.collectAsStateWithLifecycle()
        val isSelectable = stream.isSelectableForPlayback(debridEnabled)
        val isUnsupportedTorrentStream =
            stream.needsLocalDebridResolve &&
                !AppFeaturePolicy.p2pEnabled &&
                !(debridEnabled && stream.isAddonDebridCandidate)
        StreamCard(
            stream = stream,
            enabled = isSelectable || isUnsupportedTorrentStream,
            appendInstantServiceToDefaultName = appendInstantServiceToDefaultName,
            showFileSizeBadges = showFileSizeBadges,
            showAddonLogo = showAddonLogo,
            badgePlacement = badgePlacement,
            isCurrent = stream == bestStream,
            currentLabel = when {
                stream != bestStream -> null
                // Selo definitivo só com o topo sondado e provado: pendente
                // ou falha de sondagem mantém "verificando…" (Lote 5 — o
                // Opala ganhava "Melhor correspondência" sem prova nenhuma).
                StreamQualityProbe.isProbeable(stream) &&
                    StreamQualityProbe.verifiedLines(stream) == null ->
                    stringResource(Res.string.smart_streams_verifying_quality)
                else -> stringResource(Res.string.smart_streams_best_match)
            },
            showLastUsedWhenCurrent = true,
            onClick = {
                if (isSelectable) {
                    onStreamSelected(stream, resumePositionMs, resumeProgressFraction)
                } else if (isUnsupportedTorrentStream) {
                    NuvioToastController.show(torrentNotSupportedText)
                }
            },
            onLongClick = {
                if (
                    stream.playableDirectUrl != null ||
                    stream.shouldOpenExternally ||
                    stream.isAddonDebridCandidate ||
                    stream.needsServerPreparation
                ) {
                    onStreamLongPress(stream)
                }
            },
        )
        Spacer(modifier = Modifier.height(10.dp))
    }
}
