package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.player_video_color_blind_deuteranomalia
import nuvio.composeapp.generated.resources.player_video_color_blind_deuteranomalia_description
import nuvio.composeapp.generated.resources.player_video_color_blind_explanation
import nuvio.composeapp.generated.resources.player_video_color_blind_off
import nuvio.composeapp.generated.resources.player_video_color_blind_off_description
import nuvio.composeapp.generated.resources.player_video_color_blind_protanomalia
import nuvio.composeapp.generated.resources.player_video_color_blind_protanomalia_description
import nuvio.composeapp.generated.resources.player_video_color_blind_section
import nuvio.composeapp.generated.resources.player_video_color_blind_tritanomalia
import nuvio.composeapp.generated.resources.player_video_color_blind_tritanomalia_description
import nuvio.composeapp.generated.resources.player_video_color_hue
import nuvio.composeapp.generated.resources.player_video_color_limit_cast
import nuvio.composeapp.generated.resources.player_video_color_limit_tunneling
import nuvio.composeapp.generated.resources.player_video_color_limit_unsupported
import nuvio.composeapp.generated.resources.player_video_color_preset_bw
import nuvio.composeapp.generated.resources.player_video_color_preset_bw_description
import nuvio.composeapp.generated.resources.player_video_color_preset_cinema
import nuvio.composeapp.generated.resources.player_video_color_preset_cinema_description
import nuvio.composeapp.generated.resources.player_video_color_preset_custom
import nuvio.composeapp.generated.resources.player_video_color_preset_custom_description
import nuvio.composeapp.generated.resources.player_video_color_preset_default
import nuvio.composeapp.generated.resources.player_video_color_preset_default_description
import nuvio.composeapp.generated.resources.player_video_color_preset_vivid
import nuvio.composeapp.generated.resources.player_video_color_preset_vivid_description
import nuvio.composeapp.generated.resources.player_video_color_presets
import nuvio.composeapp.generated.resources.player_video_color_reset
import nuvio.composeapp.generated.resources.player_video_color_reset_description
import nuvio.composeapp.generated.resources.player_video_color_subtitle
import nuvio.composeapp.generated.resources.player_video_color_title
import nuvio.composeapp.generated.resources.player_video_settings_brightness
import nuvio.composeapp.generated.resources.player_video_settings_contrast
import nuvio.composeapp.generated.resources.player_video_settings_saturation
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Painel "Cor do vídeo": mesmo painel lateral dos outros ajustes do player
 * (Anime4K/fontes), respeitando tema e escala da interface. Os limites de
 * cada motor aparecem como aviso, sem fingir que o ajuste se aplica.
 */
@Composable
internal fun PlayerVideoColorPanel(
    visible: Boolean,
    settings: VideoColorSettings,
    onSettingsChanged: (VideoColorSettings) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** False quando o motor atual não aplica o ajuste (ex.: iOS por enquanto). */
    supported: Boolean = true,
    /** ExoPlayer com tunneling: o vídeo não passa pelo efeito de cor. */
    tunnelingBlocksAdjustment: Boolean = false,
    /** Transmitindo pra TV: o ajuste local não vai junto. */
    casting: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    PlayerSidePanel(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.player_video_color_title),
                    color = tokens.colors.textPrimary,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                BoxCloseButton(onDismiss)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.player_video_color_subtitle),
                color = tokens.colors.textSecondary,
                fontSize = 13.sp,
            )

            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .alpha(if (supported) 1f else tokens.opacity.disabled),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!supported) {
                    VideoColorNotice(stringResource(Res.string.player_video_color_limit_unsupported))
                }
                if (tunnelingBlocksAdjustment) {
                    VideoColorNotice(stringResource(Res.string.player_video_color_limit_tunneling))
                }
                if (casting) {
                    VideoColorNotice(stringResource(Res.string.player_video_color_limit_cast))
                }

                VideoColorSlider(
                    title = stringResource(Res.string.player_video_settings_brightness),
                    value = settings.brightness,
                    valueLabel = formatVideoColorValue(settings.brightness),
                    valueRange = VideoColorSettings.BRIGHTNESS_RANGE,
                    steps = 99,
                    enabled = supported,
                    onValueChange = { onSettingsChanged(settings.withSlider(brightness = it)) },
                )
                VideoColorSlider(
                    title = stringResource(Res.string.player_video_settings_contrast),
                    value = settings.contrast,
                    valueLabel = formatVideoColorValue(settings.contrast),
                    valueRange = VideoColorSettings.CONTRAST_RANGE,
                    steps = 199,
                    enabled = supported,
                    onValueChange = { onSettingsChanged(settings.withSlider(contrast = it)) },
                )
                VideoColorSlider(
                    title = stringResource(Res.string.player_video_settings_saturation),
                    value = settings.saturation,
                    valueLabel = formatVideoColorValue(settings.saturation),
                    valueRange = VideoColorSettings.SATURATION_RANGE,
                    steps = 199,
                    enabled = supported,
                    onValueChange = { onSettingsChanged(settings.withSlider(saturation = it)) },
                )
                VideoColorSlider(
                    title = stringResource(Res.string.player_video_color_hue),
                    value = settings.hueDegrees,
                    valueLabel = "${settings.hueDegrees.roundToInt()}°",
                    valueRange = VideoColorSettings.HUE_RANGE,
                    steps = 359,
                    enabled = supported,
                    onValueChange = { onSettingsChanged(settings.withSlider(hueDegrees = it)) },
                )

                VideoColorOptionRow(
                    title = stringResource(Res.string.player_video_color_reset),
                    description = stringResource(Res.string.player_video_color_reset_description),
                    selected = false,
                    enabled = supported && !settings.isDefault,
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = { onSettingsChanged(VideoColorSettings.Default) },
                )

                VideoColorSectionLabel(stringResource(Res.string.player_video_color_presets))
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VideoColorPreset.entries.forEach { preset ->
                        // Personalizado só aparece quando é o estado atual.
                        if (preset == VideoColorPreset.Custom && settings.preset != preset) {
                            return@forEach
                        }
                        VideoColorOptionRow(
                            title = presetLabel(preset),
                            description = presetDescription(preset),
                            selected = settings.preset == preset,
                            enabled = supported && preset != VideoColorPreset.Custom,
                            selectable = true,
                            onClick = { onSettingsChanged(settings.withPreset(preset)) },
                        )
                    }
                }

                VideoColorSectionLabel(stringResource(Res.string.player_video_color_blind_section))
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VideoColorBlindMode.entries.forEach { mode ->
                        VideoColorOptionRow(
                            title = colorBlindLabel(mode),
                            description = colorBlindDescription(mode),
                            selected = settings.colorBlindMode == mode,
                            enabled = supported,
                            selectable = true,
                            onClick = { onSettingsChanged(settings.copy(colorBlindMode = mode)) },
                        )
                    }
                }
                Text(
                    text = stringResource(Res.string.player_video_color_blind_explanation),
                    color = tokens.colors.textSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun BoxCloseButton(onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(20.dp))
            .clickable(onClick = onDismiss),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(Res.string.action_close),
            tint = tokens.colors.textPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun VideoColorNotice(text: String) {
    val tokens = MaterialTheme.nuvio
    Text(
        text = text,
        color = tokens.colors.textPrimary,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.colors.accent.copy(alpha = 0.14f))
            .border(1.dp, tokens.colors.accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun VideoColorSectionLabel(text: String) {
    val tokens = MaterialTheme.nuvio
    Text(
        text = text,
        color = tokens.colors.accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun VideoColorSlider(
    title: String,
    value: Float,
    valueLabel: String,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(tokens.colors.surfaceCard)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueLabel,
                color = tokens.colors.textSecondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
        )
    }
}

@Composable
private fun VideoColorOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    selectable: Boolean = false,
    trailingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(14.dp)
    val interaction = if (selectable) {
        Modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick,
        )
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled || selected) 1f else tokens.opacity.disabled)
            .clip(shape)
            .background(
                if (selected) tokens.colors.accent.copy(alpha = 0.16f) else tokens.colors.surfaceCard,
            )
            .border(
                width = 1.dp,
                color = if (selected) tokens.colors.accent else Color.Transparent,
                shape = shape,
            )
            .then(interaction)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                color = tokens.colors.textSecondary,
                fontSize = 13.sp,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = tokens.colors.accent,
                modifier = Modifier.size(22.dp),
            )
        } else {
            trailingIcon?.invoke()
        }
    }
}

@Composable
private fun presetLabel(preset: VideoColorPreset): String = stringResource(
    when (preset) {
        VideoColorPreset.Default -> Res.string.player_video_color_preset_default
        VideoColorPreset.Vivid -> Res.string.player_video_color_preset_vivid
        VideoColorPreset.Cinema -> Res.string.player_video_color_preset_cinema
        VideoColorPreset.BlackAndWhite -> Res.string.player_video_color_preset_bw
        VideoColorPreset.Custom -> Res.string.player_video_color_preset_custom
    },
)

@Composable
private fun presetDescription(preset: VideoColorPreset): String = stringResource(
    when (preset) {
        VideoColorPreset.Default -> Res.string.player_video_color_preset_default_description
        VideoColorPreset.Vivid -> Res.string.player_video_color_preset_vivid_description
        VideoColorPreset.Cinema -> Res.string.player_video_color_preset_cinema_description
        VideoColorPreset.BlackAndWhite -> Res.string.player_video_color_preset_bw_description
        VideoColorPreset.Custom -> Res.string.player_video_color_preset_custom_description
    },
)

@Composable
private fun colorBlindLabel(mode: VideoColorBlindMode): String = stringResource(
    when (mode) {
        VideoColorBlindMode.Off -> Res.string.player_video_color_blind_off
        VideoColorBlindMode.Deuteranomalia -> Res.string.player_video_color_blind_deuteranomalia
        VideoColorBlindMode.Protanomalia -> Res.string.player_video_color_blind_protanomalia
        VideoColorBlindMode.Tritanomalia -> Res.string.player_video_color_blind_tritanomalia
    },
)

@Composable
private fun colorBlindDescription(mode: VideoColorBlindMode): String = stringResource(
    when (mode) {
        VideoColorBlindMode.Off -> Res.string.player_video_color_blind_off_description
        VideoColorBlindMode.Deuteranomalia -> Res.string.player_video_color_blind_deuteranomalia_description
        VideoColorBlindMode.Protanomalia -> Res.string.player_video_color_blind_protanomalia_description
        VideoColorBlindMode.Tritanomalia -> Res.string.player_video_color_blind_tritanomalia_description
    },
)

/** "0,00" / "1,00" no padrão dos prints, sem depender de locale no common. */
internal fun formatVideoColorValue(value: Float): String {
    val hundredths = (value * 100f).roundToInt()
    val sign = if (hundredths < 0) "-" else ""
    val absolute = if (hundredths < 0) -hundredths else hundredths
    val fraction = (absolute % 100).toString().padStart(2, '0')
    return "$sign${absolute / 100},$fraction"
}
