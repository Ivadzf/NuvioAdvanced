package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.formatHexColor
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.parseHexColor
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.custom_theme_hex_error
import nuvio.composeapp.generated.resources.custom_theme_only_when_selected
import nuvio.composeapp.generated.resources.custom_theme_role_accent
import nuvio.composeapp.generated.resources.custom_theme_role_accent_secondary
import nuvio.composeapp.generated.resources.custom_theme_role_background
import nuvio.composeapp.generated.resources.custom_theme_role_background_elevated
import nuvio.composeapp.generated.resources.custom_theme_role_cards
import nuvio.composeapp.generated.resources.custom_theme_role_text_primary
import nuvio.composeapp.generated.resources.custom_theme_role_text_secondary
import nuvio.composeapp.generated.resources.custom_theme_section_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val CustomThemeRoleLabels = listOf(
    Res.string.custom_theme_role_accent,
    Res.string.custom_theme_role_accent_secondary,
    Res.string.custom_theme_role_background,
    Res.string.custom_theme_role_background_elevated,
    Res.string.custom_theme_role_cards,
    Res.string.custom_theme_role_text_primary,
    Res.string.custom_theme_role_text_secondary,
)

/** Paleta de cores rapidas (linha de bolinhas dos prints). */
private val QuickSwatches = listOf(
    0x00C2B8, 0x9E1B1B, 0x1E88E5, 0x9B5DE5, 0x2FA36B,
    0xFB8C00, 0xEC407A, 0xFFFFFF, 0x222222, 0x000000,
)

/**
 * Editor do tema Personalizado por papel, inline na tela de Aparencia.
 * Editar salva por perfil na hora; as cores so valem com o Personalizado
 * selecionado (com ele selecionado, a troca aplica sem reiniciar).
 */
@Composable
internal fun CustomThemeRoleEditor(isTablet: Boolean) {
    val tokens = MaterialTheme.nuvio
    val colors by ThemeSettingsRepository.customPaletteColors.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12)) {
        Text(
            text = stringResource(Res.string.custom_theme_section_title),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = NuvioTokens.Radius.card),
        )
        Text(
            text = stringResource(Res.string.custom_theme_only_when_selected),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
            modifier = Modifier.padding(horizontal = NuvioTokens.Radius.card),
        )
        colors.colors.forEachIndexed { index, color ->
            CustomThemeRoleCard(
                index = index,
                labelRes = CustomThemeRoleLabels[index],
                color = color,
                isTablet = isTablet,
                onColorChanged = { ThemeSettingsRepository.setCustomPaletteColor(index, it) },
            )
        }
    }
}

@Composable
private fun CustomThemeRoleCard(
    index: Int,
    labelRes: StringResource,
    color: Int,
    isTablet: Boolean,
    onColorChanged: (Int) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.xl)
    var hexCode by remember(index) { mutableStateOf(formatHexColor(color)) }
    // Bolinha tocada (ou troca de perfil) atualiza o campo; digitar hex
    // valido atualiza a cor sem o campo ser sobrescrito no meio da digitacao.
    LaunchedEffect(color) {
        if (parseHexColor(hexCode) != color) hexCode = formatHexColor(color)
    }
    val validHex = parseHexColor(hexCode) != null
    val label = stringResource(labelRes)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.colors.surfaceCard)
            .border(tokens.borders.hairline, tokens.colors.borderSubtle, shape)
            .padding(
                horizontal = if (isTablet) NuvioTokens.Space.s20 else NuvioTokens.Space.s16,
                vertical = NuvioTokens.Space.s16,
            ),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s14),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(color or 0xFF000000.toInt()))
                    .border(tokens.borders.hairline, tokens.colors.borderDefault, CircleShape),
            )
            Spacer(Modifier.width(NuvioTokens.Space.s12))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            NuvioInputField(
                value = hexCode,
                onValueChange = { value ->
                    hexCode = value
                    parseHexColor(value)?.let(onColorChanged)
                },
                placeholder = "#00C2B8",
                modifier = Modifier
                    .width(132.dp)
                    .semantics { contentDescription = label },
            )
        }
        if (!validHex) {
            Text(
                text = stringResource(Res.string.custom_theme_hex_error),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            QuickSwatches.forEach { swatch ->
                val isCurrent = swatch == color
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(swatch or 0xFF000000.toInt()))
                        .border(
                            width = if (isCurrent) tokens.borders.medium else tokens.borders.hairline,
                            color = if (isCurrent) tokens.colors.accent else tokens.colors.borderDefault,
                            shape = CircleShape,
                        )
                        .selectable(
                            selected = isCurrent,
                            role = Role.RadioButton,
                            onClick = { onColorChanged(swatch) },
                        )
                        .semantics { contentDescription = formatHexColor(swatch) },
                )
            }
        }
    }
}
