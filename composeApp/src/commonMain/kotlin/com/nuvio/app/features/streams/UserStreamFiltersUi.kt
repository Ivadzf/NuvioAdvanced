package com.nuvio.app.features.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.backdropControlColor
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusRing
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_delete
import nuvio.composeapp.generated.resources.action_edit
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.streams_quick_filters_edit
import nuvio.composeapp.generated.resources.user_filters_add_badge
import nuvio.composeapp.generated.resources.user_filters_add_quick
import nuvio.composeapp.generated.resources.user_filters_badges_section
import nuvio.composeapp.generated.resources.user_filters_color_invalid
import nuvio.composeapp.generated.resources.user_filters_color_label
import nuvio.composeapp.generated.resources.user_filters_edit_badge_title
import nuvio.composeapp.generated.resources.user_filters_edit_quick_title
import nuvio.composeapp.generated.resources.user_filters_editor_title
import nuvio.composeapp.generated.resources.user_filters_empty_badges
import nuvio.composeapp.generated.resources.user_filters_empty_quick
import nuvio.composeapp.generated.resources.user_filters_name_label
import nuvio.composeapp.generated.resources.user_filters_pattern_hint
import nuvio.composeapp.generated.resources.user_filters_pattern_label
import nuvio.composeapp.generated.resources.user_filters_quick_section
import nuvio.composeapp.generated.resources.user_filters_regex_invalid
import org.jetbrains.compose.resources.stringResource

/**
 * Pilulas de quick filter acima da lista de fontes: tocar aplica, tocar de
 * novo limpa. A ultima pilula abre o editor (adicionar/editar/apagar).
 */
@Composable
internal fun QuickFilterPillsRow(
    filters: List<UserQuickFilter>,
    counts: Map<String, Int>,
    activeFilterId: String?,
    onToggleFilter: (UserQuickFilter) -> Unit,
    onEditClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        filters.forEach { filter ->
            val count = counts[filter.id] ?: 0
            QuickFilterPill(
                label = "${filter.name} · $count",
                isSelected = filter.id == activeFilterId,
                onClick = { onToggleFilter(filter) },
                onLongClick = onEditClick,
            )
        }
        if (filters.isEmpty()) {
            QuickFilterPill(
                label = stringResource(Res.string.user_filters_add_quick),
                icon = Icons.Rounded.Add,
                isSelected = false,
                onClick = onEditClick,
                onLongClick = null,
            )
        } else {
            QuickFilterPill(
                label = null,
                icon = Icons.Rounded.Tune,
                contentDescription = stringResource(Res.string.streams_quick_filters_edit),
                isSelected = false,
                onClick = onEditClick,
                onLongClick = null,
            )
        }
    }
}

@Composable
private fun QuickFilterPill(
    label: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    icon: ImageVector? = null,
    contentDescription: String? = null,
) {
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        backdropControlColor(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
    }
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(shape)
            .ambientLiquidGlass(
                shape = shape,
                tint = if (isSelected) containerColor else StreamGlassTint,
                fallback = containerColor,
                blurRadius = 14.dp,
                refractionHeight = 8.dp,
                staticFromBackdrop = true,
            )
            .tvFocusRing(shape = shape, focusedScale = 1.02f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        letterSpacing = 0.1.sp,
                    ),
                    color = contentColor,
                    maxLines = 1,
                )
            }
        }
    }
}

internal enum class UserFilterEditorSection {
    QUICK_FILTERS,
    BADGES,
}

private sealed interface UserFilterEditorTarget {
    data object List : UserFilterEditorTarget
    data class Quick(val existing: UserQuickFilter?) : UserFilterEditorTarget
    data class Badge(val existing: UserStreamBadge?) : UserFilterEditorTarget
}

/**
 * Editor de quick filters e selos do usuario (adicionar/editar/apagar).
 * Usado na tela de fontes e em Configuracoes > Fontes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UserStreamFiltersEditorDialog(
    onDismiss: () -> Unit,
    initialSection: UserFilterEditorSection = UserFilterEditorSection.QUICK_FILTERS,
) {
    val settings by remember {
        StreamBadgeSettingsRepository.ensureLoaded()
        StreamBadgeSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val userFilters = settings.userFilters
    var target by remember { mutableStateOf<UserFilterEditorTarget>(UserFilterEditorTarget.List) }

    DialogSurface(
        scrollContent = false,
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.user_filters_editor_title),
    ) {
        when (val currentTarget = target) {
            UserFilterEditorTarget.List -> UserFilterEditorList(
                userFilters = userFilters,
                badgesFirst = initialSection == UserFilterEditorSection.BADGES,
                onAddQuick = { target = UserFilterEditorTarget.Quick(existing = null) },
                onEditQuick = { filter -> target = UserFilterEditorTarget.Quick(existing = filter) },
                onDeleteQuick = { filter -> StreamBadgeSettingsRepository.deleteUserQuickFilter(filter.id) },
                onAddBadge = { target = UserFilterEditorTarget.Badge(existing = null) },
                onEditBadge = { badge -> target = UserFilterEditorTarget.Badge(existing = badge) },
                onDeleteBadge = { badge -> StreamBadgeSettingsRepository.deleteUserStreamBadge(badge.id) },
                onClose = onDismiss,
            )
            is UserFilterEditorTarget.Quick -> UserQuickFilterForm(
                existing = currentTarget.existing,
                onCancel = { target = UserFilterEditorTarget.List },
                onSave = { filter ->
                    StreamBadgeSettingsRepository.upsertUserQuickFilter(filter)
                    target = UserFilterEditorTarget.List
                },
                onDelete = currentTarget.existing?.let { existing ->
                    {
                        StreamBadgeSettingsRepository.deleteUserQuickFilter(existing.id)
                        target = UserFilterEditorTarget.List
                    }
                },
            )
            is UserFilterEditorTarget.Badge -> UserStreamBadgeForm(
                existing = currentTarget.existing,
                onCancel = { target = UserFilterEditorTarget.List },
                onSave = { badge ->
                    StreamBadgeSettingsRepository.upsertUserStreamBadge(badge)
                    target = UserFilterEditorTarget.List
                },
                onDelete = currentTarget.existing?.let { existing ->
                    {
                        StreamBadgeSettingsRepository.deleteUserStreamBadge(existing.id)
                        target = UserFilterEditorTarget.List
                    }
                },
            )
        }
    }
}

@Composable
private fun UserFilterEditorList(
    userFilters: UserStreamFilters,
    badgesFirst: Boolean,
    onAddQuick: () -> Unit,
    onEditQuick: (UserQuickFilter) -> Unit,
    onDeleteQuick: (UserQuickFilter) -> Unit,
    onAddBadge: () -> Unit,
    onEditBadge: (UserStreamBadge) -> Unit,
    onDeleteBadge: (UserStreamBadge) -> Unit,
    onClose: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
    ) {
        if (badgesFirst) {
            userBadgeEditorSection(userFilters, onAddBadge, onEditBadge, onDeleteBadge)
            userQuickFilterEditorSection(userFilters, onAddQuick, onEditQuick, onDeleteQuick)
        } else {
            userQuickFilterEditorSection(userFilters, onAddQuick, onEditQuick, onDeleteQuick)
            userBadgeEditorSection(userFilters, onAddBadge, onEditBadge, onDeleteBadge)
        }
    }
    DialogButtons {
        DialogButton(
            text = stringResource(Res.string.action_cancel),
            onClick = onClose,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.userQuickFilterEditorSection(
    userFilters: UserStreamFilters,
    onAddQuick: () -> Unit,
    onEditQuick: (UserQuickFilter) -> Unit,
    onDeleteQuick: (UserQuickFilter) -> Unit,
) {
    item(key = "quick_header") {
        UserFilterSectionHeader(
            title = stringResource(Res.string.user_filters_quick_section),
            addLabel = stringResource(Res.string.user_filters_add_quick),
            addEnabled = userFilters.quickFilters.size < USER_QUICK_FILTER_LIMIT,
            onAdd = onAddQuick,
        )
    }
    if (userFilters.quickFilters.isEmpty()) {
        item(key = "quick_empty") {
            Text(
                text = stringResource(Res.string.user_filters_empty_quick),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
        }
    }
    items(items = userFilters.quickFilters, key = { filter -> "qf-${filter.id}" }) { filter ->
        UserFilterEditorRow(
            title = filter.name,
            subtitle = filter.pattern,
            badge = null,
            onEdit = { onEditQuick(filter) },
            onDelete = { onDeleteQuick(filter) },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.userBadgeEditorSection(
    userFilters: UserStreamFilters,
    onAddBadge: () -> Unit,
    onEditBadge: (UserStreamBadge) -> Unit,
    onDeleteBadge: (UserStreamBadge) -> Unit,
) {
    item(key = "badge_header") {
        UserFilterSectionHeader(
            title = stringResource(Res.string.user_filters_badges_section),
            addLabel = stringResource(Res.string.user_filters_add_badge),
            addEnabled = userFilters.badges.size < USER_STREAM_BADGE_LIMIT,
            onAdd = onAddBadge,
        )
    }
    if (userFilters.badges.isEmpty()) {
        item(key = "badge_empty") {
            Text(
                text = stringResource(Res.string.user_filters_empty_badges),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
        }
    }
    items(items = userFilters.badges, key = { badge -> "ub-${badge.id}" }) { badge ->
        UserFilterEditorRow(
            title = badge.name,
            subtitle = badge.pattern,
            badge = badge,
            onEdit = { onEditBadge(badge) },
            onDelete = { onDeleteBadge(badge) },
        )
    }
}

@Composable
private fun UserFilterSectionHeader(
    title: String,
    addLabel: String,
    addEnabled: Boolean,
    onAdd: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = addEnabled, onClick = onAdd) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(tokens.icons.sm),
            )
            Spacer(modifier = Modifier.width(NuvioTokens.Space.s4))
            Text(text = addLabel, maxLines = 1)
        }
    }
}

@Composable
private fun UserFilterEditorRow(
    title: String,
    subtitle: String,
    badge: UserStreamBadge?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = tokens.shapes.compactCard,
        color = tokens.colors.surfaceCard,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onEdit)
                .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s10),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (badge != null) {
                    StreamLabelBadge(badge = badge.toPreviewStreamBadge())
                    Spacer(modifier = Modifier.height(4.dp))
                } else {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(Res.string.action_edit),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(Res.string.action_delete),
                )
            }
        }
    }
}

private fun UserStreamBadge.toPreviewStreamBadge(): StreamBadge = StreamBadge(
    name = name.ifBlank { "Badge" },
    tagColor = normalizeUserBadgeColorHex(colorHex) ?: USER_STREAM_BADGE_DEFAULT_COLOR,
    tagStyle = USER_BADGE_LABEL_STYLE,
    textColor = contrastingUserBadgeTextColor(colorHex),
)

@OptIn(ExperimentalUuidApi::class)
@Composable
private fun UserQuickFilterForm(
    existing: UserQuickFilter?,
    onCancel: () -> Unit,
    onSave: (UserQuickFilter) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val tokens = MaterialTheme.nuvio
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var pattern by rememberSaveable(existing?.id) { mutableStateOf(existing?.pattern.orEmpty()) }
    val canSave = name.isNotBlank() && pattern.isNotBlank()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
    ) {
        Text(
            text = stringResource(
                if (existing == null) Res.string.user_filters_add_quick
                else Res.string.user_filters_edit_quick_title,
            ),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        UserFilterTextField(
            value = name,
            onValueChange = { name = it },
            label = stringResource(Res.string.user_filters_name_label),
        )
        UserFilterTextField(
            value = pattern,
            onValueChange = { pattern = it },
            label = stringResource(Res.string.user_filters_pattern_label),
        )
        UserPatternHint(pattern = pattern)
        UserFilterFormButtons(
            canSave = canSave,
            onCancel = onCancel,
            onSave = {
                onSave(
                    UserQuickFilter(
                        id = existing?.id?.takeIf { it.isNotBlank() } ?: Uuid.random().toString(),
                        name = name.trim(),
                        pattern = pattern.trim(),
                    ),
                )
            },
            onDelete = onDelete,
        )
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
private fun UserStreamBadgeForm(
    existing: UserStreamBadge?,
    onCancel: () -> Unit,
    onSave: (UserStreamBadge) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val tokens = MaterialTheme.nuvio
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var pattern by rememberSaveable(existing?.id) { mutableStateOf(existing?.pattern.orEmpty()) }
    var colorHex by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.colorHex ?: USER_STREAM_BADGE_DEFAULT_COLOR)
    }
    val normalizedColor = normalizeUserBadgeColorHex(colorHex)
    val canSave = name.isNotBlank() && pattern.isNotBlank() && normalizedColor != null

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
        ) {
            Text(
                text = stringResource(
                    if (existing == null) Res.string.user_filters_add_badge
                    else Res.string.user_filters_edit_badge_title,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            StreamLabelBadge(
                badge = UserStreamBadge(name = name, pattern = pattern, colorHex = colorHex)
                    .toPreviewStreamBadge(),
            )
        }
        UserFilterTextField(
            value = name,
            onValueChange = { name = it },
            label = stringResource(Res.string.user_filters_name_label),
        )
        UserFilterTextField(
            value = pattern,
            onValueChange = { pattern = it },
            label = stringResource(Res.string.user_filters_pattern_label),
        )
        UserPatternHint(pattern = pattern)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            USER_BADGE_COLOR_PRESETS.forEach { preset ->
                val isSelected = normalizedColor == preset
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(userBadgePresetColor(preset))
                        .then(
                            if (isSelected) {
                                Modifier.border(2.dp, tokens.colors.textPrimary, CircleShape)
                            } else {
                                Modifier
                            },
                        )
                        .tvFocusRing(shape = CircleShape, focusedScale = 1.08f)
                        .clickable { colorHex = preset },
                )
            }
        }
        UserFilterTextField(
            value = colorHex,
            onValueChange = { colorHex = it },
            label = stringResource(Res.string.user_filters_color_label),
        )
        if (normalizedColor == null) {
            Text(
                text = stringResource(Res.string.user_filters_color_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }
        UserFilterFormButtons(
            canSave = canSave,
            onCancel = onCancel,
            onSave = {
                onSave(
                    UserStreamBadge(
                        id = existing?.id?.takeIf { it.isNotBlank() } ?: Uuid.random().toString(),
                        name = name.trim(),
                        pattern = pattern.trim(),
                        colorHex = normalizedColor ?: USER_STREAM_BADGE_DEFAULT_COLOR,
                    ),
                )
            },
            onDelete = onDelete,
        )
    }
}

private val USER_BADGE_COLOR_PRESETS = listOf(
    "#5B8DEF", "#E5484D", "#F76B15", "#FFC53D",
    "#46A758", "#12A594", "#8E4EC6", "#E93D82",
)

private fun userBadgePresetColor(hex: String): Color {
    val value = hex.removePrefix("#").toLongOrNull(16) ?: return Color.Gray
    return Color(0xFF000000L or value)
}

@Composable
private fun UserPatternHint(pattern: String) {
    val tokens = MaterialTheme.nuvio
    Text(
        text = stringResource(Res.string.user_filters_pattern_hint),
        style = MaterialTheme.typography.bodySmall,
        color = tokens.colors.textMuted,
    )
    if (isInvalidUserRegexPattern(pattern)) {
        Text(
            text = stringResource(Res.string.user_filters_regex_invalid),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.danger,
        )
    }
}

@Composable
private fun UserFilterTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    val tokens = MaterialTheme.nuvio
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = tokens.colors.borderFocus.copy(alpha = tokens.opacity.strong),
            unfocusedBorderColor = tokens.colors.borderDefault.copy(alpha = tokens.opacity.medium),
            focusedContainerColor = tokens.colors.surface,
            unfocusedContainerColor = tokens.colors.surface,
        ),
    )
}

@Composable
private fun UserFilterFormButtons(
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    DialogButtons {
        if (onDelete != null) {
            DialogButton(
                text = stringResource(Res.string.action_delete),
                onClick = onDelete,
                style = DialogButtonStyle.Destructive,
            )
        }
        DialogButton(
            text = stringResource(Res.string.action_cancel),
            onClick = onCancel,
        )
        DialogButton(
            text = stringResource(Res.string.action_save),
            onClick = onSave,
            enabled = canSave,
            style = DialogButtonStyle.Primary,
        )
    }
}
