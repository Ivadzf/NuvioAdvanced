package com.nuvio.app.features.livetv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_button_play
import nuvio.composeapp.generated.resources.live_tv_catchup_replay
import nuvio.composeapp.generated.resources.live_tv_catchup_section
import nuvio.composeapp.generated.resources.live_tv_catchup_watch_from_start
import nuvio.composeapp.generated.resources.live_tv_epg_guide_title
import nuvio.composeapp.generated.resources.live_tv_epg_minutes_left
import nuvio.composeapp.generated.resources.live_tv_epg_next
import nuvio.composeapp.generated.resources.live_tv_epg_no_programs
import nuvio.composeapp.generated.resources.live_tv_epg_now
import nuvio.composeapp.generated.resources.live_tv_epg_on_now
import nuvio.composeapp.generated.resources.live_tv_epg_time_range
import nuvio.composeapp.generated.resources.live_tv_record_rules_from_program
import nuvio.composeapp.generated.resources.live_tv_reminder_action
import nuvio.composeapp.generated.resources.live_tv_reminder_action_remove
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
fun rememberLiveTvEpgNowMillis(): Long {
    var nowMillis by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = Clock.System.now().toEpochMilliseconds()
            delay(30_000L - nowMillis % 30_000L)
        }
    }
    return nowMillis
}

fun formatLiveTvEpgTime(epochMillis: Long): String {
    val dateTime = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${dateTime.hour.toString().padStart(2, '0')}:${dateTime.minute.toString().padStart(2, '0')}"
}

/** "HH:mm" hoje; "dd/MM HH:mm" nos outros dias (busca alcanca +48 h). */
fun formatLiveTvEpgDayTime(epochMillis: Long, nowMillis: Long): String {
    val timeZone = TimeZone.currentSystemDefault()
    val dateTime = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(timeZone)
    val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
    val time = formatLiveTvEpgTime(epochMillis)
    return if (dateTime.date == today) {
        time
    } else {
        "${dateTime.dayOfMonth.toString().padStart(2, '0')}/" +
            "${dateTime.monthNumber.toString().padStart(2, '0')} $time"
    }
}

@Composable
fun liveTvEpgTimeRange(program: LiveTvEpgProgram): String =
    stringResource(
        Res.string.live_tv_epg_time_range,
        formatLiveTvEpgTime(program.startMillis),
        formatLiveTvEpgTime(program.endMillis),
    )

@Composable
fun LiveTvEpgProgressBar(
    progress: Float,
    trackColor: Color,
    progressColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(3.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(trackColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(99.dp))
                .background(progressColor),
        )
    }
}

@Composable
internal fun LiveTvEpgNowNext(
    programs: List<LiveTvEpgProgram>,
    nowMillis: Long,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val tokens = MaterialTheme.nuvio
    val current = programs.currentProgram(nowMillis)
    val next = programs.nextProgram(nowMillis)
    if (current == null && next == null) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (current != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_epg_now),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = current.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textSecondary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LiveTvEpgProgressBar(
                progress = current.progressAt(nowMillis),
                trackColor = tokens.colors.borderSubtle,
                progressColor = tokens.colors.accent,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (next != null) {
            Text(
                text = "${stringResource(Res.string.live_tv_epg_next)} ${formatLiveTvEpgTime(next.startMillis)} · ${next.title}",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTvEpgGuideSheet(
    channel: LiveTvChannel,
    programs: List<LiveTvEpgProgram>,
    nowMillis: Long,
    onPlayClick: () -> Unit,
    onDismiss: () -> Unit,
    hasReminder: (LiveTvEpgProgram) -> Boolean = { false },
    onReminderClick: (LiveTvEpgProgram) -> Unit = {},
    onCatchupClick: (LiveTvEpgProgram) -> Unit = {},
    onRecordRuleClick: (LiveTvEpgProgram) -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val upcoming = remember(programs, nowMillis) { programs.upcomingPrograms(nowMillis) }
    // Reprise: programas passados que a fonte arquiva, mais recente primeiro.
    // Canal sem arquivo declarado não mostra seção nem botão nenhum.
    val replayablePast = remember(channel, programs, nowMillis) {
        programs
            .filter { it.endMillis <= nowMillis && channel.isCatchupAvailable(it, nowMillis) }
            .sortedByDescending { it.startMillis }
    }
    val dismiss: () -> Unit = {
        coroutineScope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }
    // Fecha a folha (animacao inteira) antes de abrir o player: tocar
    // com a folha aberta fazia a tela girar com ela por cima.
    val closeThen: (() -> Unit) -> Unit = { action ->
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = {})
            action()
        }
    }

    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = dismiss,
        sheetState = sheetState,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tokens.colors.surfaceCard),
                contentAlignment = Alignment.Center,
            ) {
                if (!channel.logoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = channel.logoUrl,
                        contentDescription = channel.name,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = tokens.colors.textMuted,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_epg_guide_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                )
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = { closeThen(onPlayClick) },
                color = tokens.colors.overlaySelected,
                shape = tokens.shapes.chip,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                    )
                    Text(
                        text = stringResource(Res.string.live_tv_button_play),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        NuvioBottomSheetDivider()
        if (upcoming.isEmpty() && replayablePast.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_epg_no_programs),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = 28.dp,
                ),
            ) {
                if (replayablePast.isNotEmpty()) {
                    item(key = "catchup-section") {
                        Text(
                            text = stringResource(Res.string.live_tv_catchup_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textMuted,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    items(
                        items = replayablePast,
                        key = { program -> "catchup:${program.startMillis}:${program.title}" },
                    ) { program ->
                        LiveTvEpgProgramRow(
                            program = program,
                            nowMillis = nowMillis,
                            catchupLabel = stringResource(Res.string.live_tv_catchup_replay),
                            onCatchupClick = { closeThen { onCatchupClick(program) } },
                        )
                    }
                }
                items(
                    items = upcoming,
                    key = { program -> "${program.startMillis}:${program.title}" },
                ) { program ->
                    LiveTvEpgProgramRow(
                        program = program,
                        nowMillis = nowMillis,
                        hasReminder = hasReminder(program),
                        onReminderClick = { onReminderClick(program) },
                        onRecordRuleClick = { onRecordRuleClick(program) },
                        // No ar com arquivo: assistir do início.
                        catchupLabel = if (
                            program.isAiringAt(nowMillis) &&
                            channel.isCatchupAvailable(program, nowMillis)
                        ) {
                            stringResource(Res.string.live_tv_catchup_watch_from_start)
                        } else {
                            null
                        },
                        onCatchupClick = { closeThen { onCatchupClick(program) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvEpgProgramRow(
    program: LiveTvEpgProgram,
    nowMillis: Long,
    hasReminder: Boolean = false,
    onReminderClick: () -> Unit = {},
    onRecordRuleClick: () -> Unit = {},
    catchupLabel: String? = null,
    onCatchupClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    val isLive = program.isAiringAt(nowMillis)
    var expanded by rememberSaveable(program.startMillis, program.title) { mutableStateOf(false) }
    val hasDescription = !program.description.isNullOrBlank()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (isLive) tokens.colors.overlaySelected else tokens.colors.surface,
        shape = tokens.shapes.compactCard,
        border = if (isLive) null else BorderStroke(NuvioTokens.Border.thin, tokens.colors.borderSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (hasDescription) Modifier.clickable { expanded = !expanded } else Modifier)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (program.endMillis <= nowMillis) {
                        "${formatLiveTvEpgDayTime(program.startMillis, nowMillis)} – ${formatLiveTvEpgTime(program.endMillis)}"
                    } else {
                        liveTvEpgTimeRange(program)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isLive) tokens.colors.accent else tokens.colors.textMuted,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (isLive) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(tokens.colors.accent.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.live_tv_epg_on_now),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.colors.accent,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                if (!program.category.isNullOrBlank()) {
                    Text(
                        text = program.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = program.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (program.endMillis > nowMillis) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(tokens.colors.surfaceCard)
                            .clickable(onClick = onRecordRuleClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FiberManualRecord,
                            contentDescription = stringResource(
                                Res.string.live_tv_record_rules_from_program,
                            ),
                            tint = tokens.colors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (!isLive && program.startMillis > nowMillis) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                if (hasReminder) {
                                    tokens.colors.overlaySelected
                                } else {
                                    tokens.colors.surfaceCard
                                },
                            )
                            .clickable(onClick = onReminderClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (hasReminder) {
                                Icons.Rounded.NotificationsActive
                            } else {
                                Icons.Rounded.NotificationsNone
                            },
                            contentDescription = stringResource(
                                if (hasReminder) {
                                    Res.string.live_tv_reminder_action_remove
                                } else {
                                    Res.string.live_tv_reminder_action
                                },
                            ),
                            tint = if (hasReminder) tokens.colors.accent else tokens.colors.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            if (isLive) {
                val minutesLeft = ((program.endMillis - nowMillis) / 60_000L).coerceAtLeast(1L).toInt()
                LiveTvEpgProgressBar(
                    progress = program.progressAt(nowMillis),
                    trackColor = tokens.colors.borderSubtle,
                    progressColor = tokens.colors.accent,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(Res.string.live_tv_epg_minutes_left, minutesLeft),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                )
            }
            if (catchupLabel != null) {
                Surface(
                    onClick = onCatchupClick,
                    color = tokens.colors.overlaySelected,
                    shape = tokens.shapes.chip,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = tokens.colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = catchupLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (hasDescription) {
                Text(
                    text = program.description.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textSecondary,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
