package com.nuvio.app.features.livetv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_delete_cancel
import nuvio.composeapp.generated.resources.live_tv_delete_category_message
import nuvio.composeapp.generated.resources.live_tv_delete_category_title
import nuvio.composeapp.generated.resources.live_tv_delete_confirm
import nuvio.composeapp.generated.resources.live_tv_organize_cancel
import nuvio.composeapp.generated.resources.live_tv_organize_categories
import nuvio.composeapp.generated.resources.live_tv_organize_categories_empty
import nuvio.composeapp.generated.resources.live_tv_organize_category
import nuvio.composeapp.generated.resources.live_tv_organize_category_create
import nuvio.composeapp.generated.resources.live_tv_organize_category_delete
import nuvio.composeapp.generated.resources.live_tv_organize_category_delete_note
import nuvio.composeapp.generated.resources.live_tv_organize_category_name
import nuvio.composeapp.generated.resources.live_tv_organize_category_new
import nuvio.composeapp.generated.resources.live_tv_organize_category_none
import nuvio.composeapp.generated.resources.live_tv_organize_category_rename
import nuvio.composeapp.generated.resources.live_tv_organize_channel_title
import nuvio.composeapp.generated.resources.live_tv_organize_hide
import nuvio.composeapp.generated.resources.live_tv_organize_hide_note
import nuvio.composeapp.generated.resources.live_tv_organize_number
import nuvio.composeapp.generated.resources.live_tv_organize_number_clear
import nuvio.composeapp.generated.resources.live_tv_organize_number_hint
import nuvio.composeapp.generated.resources.live_tv_organize_save
import nuvio.composeapp.generated.resources.live_tv_sound_audio
import nuvio.composeapp.generated.resources.live_tv_sound_audio_clear
import nuvio.composeapp.generated.resources.live_tv_sound_audio_none
import nuvio.composeapp.generated.resources.live_tv_sound_audio_saved
import nuvio.composeapp.generated.resources.live_tv_sound_title
import nuvio.composeapp.generated.resources.live_tv_sound_volume
import nuvio.composeapp.generated.resources.live_tv_sound_volume_current
import nuvio.composeapp.generated.resources.live_tv_sound_volume_note
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

// Folha do organizador (Frente 4) + som do canal (Frente 6): segurar
// o canal ou tocar nele no modo organizar abre aqui. Tudo grava na
// hora, por perfil; fechar nao desfaz.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvChannelOrganizerSheet(
    channel: LiveTvChannel,
    organizer: LiveTvChannelOrganizerState,
    soundState: LiveTvChannelSoundState,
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
    val entry = organizer.entryFor(channel)
    val sound = soundState.entryFor(channel)
    var numberText by remember(channel.id, entry?.number) {
        mutableStateOf(entry?.number?.toString().orEmpty())
    }
    var newCategoryText by remember(channel.id) { mutableStateOf("") }
    var showNewCategory by remember(channel.id) { mutableStateOf(false) }
    var volumeDraft by remember(channel.id, sound?.volumePercent) {
        mutableStateOf(sound?.volumePercent?.toFloat())
    }

    NuvioModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(Res.string.live_tv_organize_channel_title),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textMuted,
            )
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.live_tv_organize_hide),
                        style = MaterialTheme.typography.bodyLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(Res.string.live_tv_organize_hide_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                Switch(
                    checked = entry?.isHidden == true,
                    onCheckedChange = { hidden ->
                        LiveTvRepository.setChannelHidden(channel, hidden)
                    },
                )
            }

            NuvioBottomSheetDivider()

            Text(
                text = stringResource(Res.string.live_tv_organize_number),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(Res.string.live_tv_organize_number_hint),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NuvioInputField(
                    value = numberText,
                    onValueChange = { value ->
                        numberText = value.filter { it.isDigit() }.take(6)
                    },
                    placeholder = stringResource(Res.string.live_tv_organize_number),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        LiveTvRepository.setChannelNumber(
                            channel,
                            numberText.toIntOrNull()?.takeIf { it > 0 },
                        )
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_organize_save))
                }
                TextButton(
                    onClick = {
                        numberText = ""
                        LiveTvRepository.setChannelNumber(channel, null)
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_organize_number_clear))
                }
            }

            NuvioBottomSheetDivider()

            Text(
                text = stringResource(Res.string.live_tv_organize_category),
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
                    label = stringResource(Res.string.live_tv_organize_category_none),
                    selected = entry?.categoryId == null,
                    onClick = { LiveTvRepository.setChannelCustomCategory(channel, null) },
                )
                organizer.categories.forEach { category ->
                    LiveTvPanelFilterChip(
                        label = category.name,
                        selected = entry?.categoryId == category.id,
                        onClick = {
                            LiveTvRepository.setChannelCustomCategory(channel, category.id)
                        },
                    )
                }
                LiveTvPanelFilterChip(
                    label = stringResource(Res.string.live_tv_organize_category_new),
                    selected = showNewCategory,
                    onClick = { showNewCategory = !showNewCategory },
                )
            }
            if (showNewCategory) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NuvioInputField(
                        value = newCategoryText,
                        onValueChange = { newCategoryText = it },
                        placeholder = stringResource(
                            Res.string.live_tv_organize_category_name,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            val created = LiveTvRepository.createCustomCategory(newCategoryText)
                            if (created != null) {
                                LiveTvRepository.setChannelCustomCategory(channel, created.id)
                                newCategoryText = ""
                                showNewCategory = false
                            }
                        },
                    ) {
                        Text(stringResource(Res.string.live_tv_organize_category_create))
                    }
                }
            }

            NuvioBottomSheetDivider()

            Text(
                text = stringResource(Res.string.live_tv_sound_title),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            val volumeLabel = volumeDraft?.let { draft ->
                stringResource(
                    Res.string.live_tv_sound_volume,
                    "${draft.roundToInt()}%",
                )
            } ?: stringResource(Res.string.live_tv_sound_volume_current)
            Text(
                text = volumeLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
            )
            Slider(
                value = volumeDraft ?: 100f,
                onValueChange = { value -> volumeDraft = value },
                onValueChangeFinished = {
                    LiveTvRepository.setChannelVolumePercent(
                        channel,
                        volumeDraft?.roundToInt(),
                    )
                },
                valueRange = 0f..200f,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_sound_volume_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        volumeDraft = null
                        LiveTvRepository.setChannelVolumePercent(channel, null)
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_sound_volume_current))
                }
            }
            Text(
                text = stringResource(Res.string.live_tv_sound_audio),
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            val savedAudio = listOfNotNull(sound?.audioLabel, sound?.audioLanguage)
                .joinToString(separator = " · ")
                .takeIf(String::isNotBlank)
            if (savedAudio == null) {
                Text(
                    text = stringResource(Res.string.live_tv_sound_audio_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(
                            Res.string.live_tv_sound_audio_saved,
                            savedAudio,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { LiveTvRepository.clearChannelAudioPreference(channel) },
                    ) {
                        Text(stringResource(Res.string.live_tv_sound_audio_clear))
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvCustomCategoriesSheet(
    organizer: LiveTvChannelOrganizerState,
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
    var newCategoryText by remember { mutableStateOf("") }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var pendingDeleteCategory by remember { mutableStateOf<LiveTvCustomCategory?>(null) }

    NuvioModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(Res.string.live_tv_organize_categories),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            if (organizer.categories.isEmpty()) {
                Text(
                    text = stringResource(Res.string.live_tv_organize_categories_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textMuted,
                )
            }
            organizer.categories.forEach { category ->
                val channelCount = organizer.entries.count { it.categoryId == category.id }
                if (renamingId == category.id) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NuvioInputField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            placeholder = stringResource(
                                Res.string.live_tv_organize_category_name,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                LiveTvRepository.renameCustomCategory(category.id, renameText)
                                renamingId = null
                            },
                        ) {
                            Text(stringResource(Res.string.live_tv_organize_save))
                        }
                        TextButton(onClick = { renamingId = null }) {
                            Text(stringResource(Res.string.live_tv_organize_cancel))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = category.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = channelCount.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        }
                        TextButton(
                            onClick = {
                                renamingId = category.id
                                renameText = category.name
                            },
                        ) {
                            Text(stringResource(Res.string.live_tv_organize_category_rename))
                        }
                        TextButton(
                            onClick = { pendingDeleteCategory = category },
                        ) {
                            Text(stringResource(Res.string.live_tv_organize_category_delete))
                        }
                    }
                }
            }
            if (organizer.categories.isNotEmpty()) {
                Text(
                    text = stringResource(Res.string.live_tv_organize_category_delete_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
            }
            NuvioBottomSheetDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NuvioInputField(
                    value = newCategoryText,
                    onValueChange = { newCategoryText = it },
                    placeholder = stringResource(Res.string.live_tv_organize_category_name),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        if (LiveTvRepository.createCustomCategory(newCategoryText) != null) {
                            newCategoryText = ""
                        }
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_organize_category_create))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    // Apagar categoria propria e destrutivo: confirma nomeando a lista.
    val categoryToDelete = pendingDeleteCategory
    if (categoryToDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteCategory = null },
            title = { Text(stringResource(Res.string.live_tv_delete_category_title)) },
            text = {
                Text(
                    stringResource(
                        Res.string.live_tv_delete_category_message,
                        categoryToDelete.name,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteCategory = null
                        LiveTvRepository.deleteCustomCategory(categoryToDelete.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(Res.string.live_tv_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCategory = null }) {
                    Text(stringResource(Res.string.live_tv_delete_cancel))
                }
            },
        )
    }
}
