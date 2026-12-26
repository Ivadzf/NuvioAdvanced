package com.nuvio.app.features.livetv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_organize_cancel
import nuvio.composeapp.generated.resources.live_tv_organize_save
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_fri
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_mon
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_sat
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_sun
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_thu
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_tue
import nuvio.composeapp.generated.resources.live_tv_record_rule_day_wed
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_already
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_channel
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_drm
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_limit
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_storage
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_unsupported
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_missed_window
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_started
import nuvio.composeapp.generated.resources.live_tv_record_rule_notice_waiting
import nuvio.composeapp.generated.resources.live_tv_record_rules_channel_any
import nuvio.composeapp.generated.resources.live_tv_record_rules_channel_pick
import nuvio.composeapp.generated.resources.live_tv_record_rules_channel_search
import nuvio.composeapp.generated.resources.live_tv_record_rules_days
import nuvio.composeapp.generated.resources.live_tv_record_rules_days_all
import nuvio.composeapp.generated.resources.live_tv_record_rules_delete
import nuvio.composeapp.generated.resources.live_tv_record_rules_early
import nuvio.composeapp.generated.resources.live_tv_record_rules_edit
import nuvio.composeapp.generated.resources.live_tv_record_rules_empty
import nuvio.composeapp.generated.resources.live_tv_record_rules_enabled
import nuvio.composeapp.generated.resources.live_tv_record_rules_late
import nuvio.composeapp.generated.resources.live_tv_record_rules_match_contains
import nuvio.composeapp.generated.resources.live_tv_record_rules_match_exact
import nuvio.composeapp.generated.resources.live_tv_record_rules_max
import nuvio.composeapp.generated.resources.live_tv_record_rules_new
import nuvio.composeapp.generated.resources.live_tv_record_rules_next
import nuvio.composeapp.generated.resources.live_tv_record_rules_next_none
import nuvio.composeapp.generated.resources.live_tv_record_rules_note
import nuvio.composeapp.generated.resources.live_tv_record_rules_notices
import nuvio.composeapp.generated.resources.live_tv_record_rules_notices_clear
import nuvio.composeapp.generated.resources.live_tv_record_rules_only_new
import nuvio.composeapp.generated.resources.live_tv_record_rules_only_new_note
import nuvio.composeapp.generated.resources.live_tv_record_rules_pending
import nuvio.composeapp.generated.resources.live_tv_record_rules_program
import nuvio.composeapp.generated.resources.live_tv_record_rules_recorded
import nuvio.composeapp.generated.resources.live_tv_record_rules_title
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

// Lista e editor das regras de gravacao (Frente 6). A lista mostra
// proxima execucao na grade atual, fila de espera por vaga e os
// avisos recentes (incl. regra perdida com o app fechado).

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvRecordingRulesSheet(
    channels: List<LiveTvChannel>,
    nowMillis: Long,
    initialProgramTitle: String? = null,
    initialChannel: LiveTvChannel? = null,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
        }
    }
    val rulesState by remember {
        LiveTvRecordingRulesRepository.ensureLoaded()
        LiveTvRecordingRulesRepository.state
    }.collectAsStateWithLifecycle()
    var editingRule by remember { mutableStateOf<LiveTvRecordingRule?>(null) }
    var creatingNew by remember {
        mutableStateOf(initialProgramTitle != null)
    }

    NuvioModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_record_rules_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { creatingNew = true }) {
                    Text(stringResource(Res.string.live_tv_record_rules_new))
                }
            }
            Text(
                text = stringResource(Res.string.live_tv_record_rules_note),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            rulesState.pending.forEach { pending ->
                Text(
                    text = stringResource(
                        Res.string.live_tv_record_rules_pending,
                        pending.programTitle,
                        pending.channelName,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.accent,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (rulesState.rules.isEmpty()) {
                Text(
                    text = stringResource(Res.string.live_tv_record_rules_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textMuted,
                )
            }
            rulesState.rules.forEach { rule ->
                val next = LiveTvRecordingRulesRepository.nextOccurrence(rule, nowMillis)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rule.programTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (rule.isAnyChannel) {
                                    stringResource(Res.string.live_tv_record_rules_channel_any)
                                } else {
                                    rule.channelName
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = rule.isEnabled,
                            onCheckedChange = { enabled ->
                                LiveTvRecordingRulesRepository.setRuleEnabled(rule.id, enabled)
                            },
                        )
                    }
                    Text(
                        text = if (next == null) {
                            stringResource(Res.string.live_tv_record_rules_next_none)
                        } else {
                            stringResource(
                                Res.string.live_tv_record_rules_next,
                                formatLiveTvEpgDayTime(next.recordStartMillis, nowMillis),
                                next.channel.name,
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                    )
                    Text(
                        text = stringResource(
                            Res.string.live_tv_record_rules_recorded,
                            rule.recordedCount.toString() +
                                (rule.maxRecordings?.let { max -> "/$max" } ?: ""),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editingRule = rule }) {
                            Text(stringResource(Res.string.live_tv_record_rules_edit))
                        }
                        TextButton(
                            onClick = {
                                LiveTvRecordingRulesRepository.deleteRule(rule.id)
                            },
                        ) {
                            Text(stringResource(Res.string.live_tv_record_rules_delete))
                        }
                    }
                }
                NuvioBottomSheetDivider()
            }
            if (rulesState.notices.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.live_tv_record_rules_notices),
                        style = MaterialTheme.typography.titleSmall,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { LiveTvRecordingRulesRepository.clearNotices() },
                    ) {
                        Text(stringResource(Res.string.live_tv_record_rules_notices_clear))
                    }
                }
                rulesState.notices.take(8).forEach { notice ->
                    Text(
                        text = liveTvRecordingRuleNoticeText(notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    val ruleToEdit = editingRule
    if (creatingNew || ruleToEdit != null) {
        LiveTvRecordingRuleEditorSheet(
            channels = channels,
            existing = ruleToEdit,
            initialProgramTitle = if (creatingNew) initialProgramTitle else null,
            initialChannel = if (creatingNew) initialChannel else null,
            onDismiss = {
                creatingNew = false
                editingRule = null
            },
        )
    }
}

@Composable
private fun liveTvRecordingRuleNoticeText(
    notice: LiveTvRecordingRuleNoticeEntry,
): String {
    val resource = when (notice.code) {
        LiveTvRecordingRuleNotice.STARTED -> Res.string.live_tv_record_rule_notice_started
        LiveTvRecordingRuleNotice.WAITING_LIMIT -> Res.string.live_tv_record_rule_notice_waiting
        LiveTvRecordingRuleNotice.ALREADY_RECORDING -> Res.string.live_tv_record_rule_notice_already
        LiveTvRecordingRuleNotice.MISSED_LIMIT -> Res.string.live_tv_record_rule_notice_missed_limit
        LiveTvRecordingRuleNotice.MISSED_STORAGE -> Res.string.live_tv_record_rule_notice_missed_storage
        LiveTvRecordingRuleNotice.MISSED_UNSUPPORTED ->
            Res.string.live_tv_record_rule_notice_missed_unsupported
        LiveTvRecordingRuleNotice.MISSED_DRM -> Res.string.live_tv_record_rule_notice_missed_drm
        LiveTvRecordingRuleNotice.MISSED_CHANNEL ->
            Res.string.live_tv_record_rule_notice_missed_channel
        else -> Res.string.live_tv_record_rule_notice_missed_window
    }
    return stringResource(resource, notice.programTitle, notice.channelName)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveTvRecordingRuleEditorSheet(
    channels: List<LiveTvChannel>,
    existing: LiveTvRecordingRule?,
    initialProgramTitle: String?,
    initialChannel: LiveTvChannel?,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
        }
    }
    var programTitle by remember(existing?.id) {
        mutableStateOf(existing?.programTitle ?: initialProgramTitle.orEmpty())
    }
    var match by remember(existing?.id) {
        mutableStateOf(existing?.match ?: LiveTvRecordingRuleMatch.Contains)
    }
    var selectedChannel by remember(existing?.id) {
        mutableStateOf(
            when {
                existing == null -> initialChannel
                existing.isAnyChannel -> null
                else -> channels.firstOrNull { channel ->
                    liveTvChannelOrganizerKeys(channel).any { it in existing.channelKeys }
                }
            },
        )
    }
    var anyChannel by remember(existing?.id) {
        mutableStateOf(existing?.isAnyChannel ?: (initialChannel == null))
    }
    var channelSearch by remember(existing?.id) { mutableStateOf("") }
    var weekdays by remember(existing?.id) {
        mutableStateOf(existing?.weekdays ?: emptySet())
    }
    var earlyText by remember(existing?.id) {
        mutableStateOf((existing?.startEarlyMinutes ?: 0).toString())
    }
    var lateText by remember(existing?.id) {
        mutableStateOf((existing?.endLateMinutes ?: 0).toString())
    }
    var onlyNew by remember(existing?.id) {
        mutableStateOf(existing?.onlyNewEpisodes ?: false)
    }
    var maxText by remember(existing?.id) {
        mutableStateOf(existing?.maxRecordings?.toString().orEmpty())
    }
    var enabled by remember(existing?.id) {
        mutableStateOf(existing?.isEnabled ?: true)
    }
    val dayLabels = listOf(
        1 to Res.string.live_tv_record_rule_day_mon,
        2 to Res.string.live_tv_record_rule_day_tue,
        3 to Res.string.live_tv_record_rule_day_wed,
        4 to Res.string.live_tv_record_rule_day_thu,
        5 to Res.string.live_tv_record_rule_day_fri,
        6 to Res.string.live_tv_record_rule_day_sat,
        7 to Res.string.live_tv_record_rule_day_sun,
    )
    val channelResults = remember(channels, channelSearch) {
        val query = normalizeLiveTvSearchText(channelSearch)
        channels
            .filter { channel ->
                query.isBlank() ||
                    normalizeLiveTvSearchText(channel.name).contains(query)
            }
            .take(30)
    }

    NuvioModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(
                    if (existing == null) {
                        Res.string.live_tv_record_rules_new
                    } else {
                        Res.string.live_tv_record_rules_edit
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            NuvioInputField(
                value = programTitle,
                onValueChange = { programTitle = it },
                placeholder = stringResource(Res.string.live_tv_record_rules_program),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiveTvPanelFilterChip(
                    label = stringResource(Res.string.live_tv_record_rules_match_contains),
                    selected = match == LiveTvRecordingRuleMatch.Contains,
                    onClick = { match = LiveTvRecordingRuleMatch.Contains },
                )
                LiveTvPanelFilterChip(
                    label = stringResource(Res.string.live_tv_record_rules_match_exact),
                    selected = match == LiveTvRecordingRuleMatch.Exact,
                    onClick = { match = LiveTvRecordingRuleMatch.Exact },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiveTvPanelFilterChip(
                    label = stringResource(Res.string.live_tv_record_rules_channel_any),
                    selected = anyChannel,
                    onClick = { anyChannel = true },
                )
                LiveTvPanelFilterChip(
                    label = selectedChannel?.name
                        ?: stringResource(Res.string.live_tv_record_rules_channel_pick),
                    selected = !anyChannel,
                    onClick = { anyChannel = false },
                )
            }
            if (!anyChannel) {
                NuvioInputField(
                    value = channelSearch,
                    onValueChange = { channelSearch = it },
                    placeholder = stringResource(
                        Res.string.live_tv_record_rules_channel_search,
                    ),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(
                        items = channelResults,
                        key = { channel -> "rule-channel:${channel.id}" },
                    ) { channel ->
                        Text(
                            text = channel.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (selectedChannel?.id == channel.id) {
                                tokens.colors.accent
                            } else {
                                tokens.colors.textPrimary
                            },
                            fontWeight = if (selectedChannel?.id == channel.id) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedChannel = channel }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        )
                    }
                }
            }
            Text(
                text = stringResource(Res.string.live_tv_record_rules_days),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiveTvPanelFilterChip(
                    label = stringResource(Res.string.live_tv_record_rules_days_all),
                    selected = weekdays.isEmpty(),
                    onClick = { weekdays = emptySet() },
                )
                dayLabels.forEach { (day, label) ->
                    LiveTvPanelFilterChip(
                        label = stringResource(label),
                        selected = day in weekdays,
                        onClick = {
                            weekdays = if (day in weekdays) weekdays - day else weekdays + day
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.live_tv_record_rules_early),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                    NuvioInputField(
                        value = earlyText,
                        onValueChange = { value ->
                            earlyText = value.filter { it.isDigit() }.take(3)
                        },
                        placeholder = "0",
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.live_tv_record_rules_late),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                    NuvioInputField(
                        value = lateText,
                        onValueChange = { value ->
                            lateText = value.filter { it.isDigit() }.take(3)
                        },
                        placeholder = "0",
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.live_tv_record_rules_only_new),
                        style = MaterialTheme.typography.bodyLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(
                            Res.string.live_tv_record_rules_only_new_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                Switch(checked = onlyNew, onCheckedChange = { onlyNew = it })
            }
            NuvioInputField(
                value = maxText,
                onValueChange = { value ->
                    maxText = value.filter { it.isDigit() }.take(4)
                },
                placeholder = stringResource(Res.string.live_tv_record_rules_max),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_record_rules_enabled),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = dismiss) {
                    Text(stringResource(Res.string.live_tv_organize_cancel))
                }
                TextButton(
                    enabled = programTitle.isNotBlank() &&
                        (anyChannel || selectedChannel != null || existing?.isAnyChannel == false),
                    onClick = {
                        val nowMillis = Clock.System.now().toEpochMilliseconds()
                        val channel = if (anyChannel) null else selectedChannel
                        LiveTvRecordingRulesRepository.upsertRule(
                            LiveTvRecordingRule(
                                id = existing?.id
                                    ?: "rule:${liveTvStableHash("$programTitle|$nowMillis")}",
                                programTitle = programTitle.trim(),
                                match = match,
                                channelKeys = channel
                                    ?.let { liveTvChannelOrganizerKeys(it) }
                                    ?: existing?.channelKeys?.takeIf { !anyChannel }
                                    ?: emptySet(),
                                channelName = channel?.name
                                    ?: existing?.channelName?.takeIf { !anyChannel }
                                    ?: "",
                                weekdays = weekdays,
                                startEarlyMinutes = earlyText.toIntOrNull()
                                    ?.coerceIn(0, 120) ?: 0,
                                endLateMinutes = lateText.toIntOrNull()
                                    ?.coerceIn(0, 180) ?: 0,
                                onlyNewEpisodes = onlyNew,
                                maxRecordings = maxText.toIntOrNull()
                                    ?.takeIf { it > 0 },
                                recordedCount = existing?.recordedCount ?: 0,
                                isEnabled = enabled,
                                createdAtMillis = existing?.createdAtMillis ?: nowMillis,
                            ),
                        )
                        dismiss()
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_organize_save))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
