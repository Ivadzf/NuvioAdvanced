package com.nuvio.app.features.tmdb

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.tmdb_key_notice_body
import nuvio.composeapp.generated.resources.tmdb_key_notice_dismiss
import nuvio.composeapp.generated.resources.tmdb_key_notice_open_settings
import nuvio.composeapp.generated.resources.tmdb_key_notice_title
import org.jetbrains.compose.resources.stringResource

/**
 * Aviso de primeira vez da chave TMDB, hospedado na aba inicial: aparece uma
 * vez só (por perfil) p/ quem ainda não tem chave. Dispensar — inclusive
 * voltar/fechar fora — ou ir pras configurações marca como visto p/ sempre.
 * Só dispara com a aba inicial ativa, p/ não pipocar sobre outra tela.
 */
@Composable
internal fun TmdbKeyNoticeHost(
    onOpenTmdbSettings: (() -> Unit)?,
) {
    if (onOpenTmdbSettings == null) return
    val screenActive = LocalScreenActive.current
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(screenActive) {
        if (screenActive && TmdbSettingsRepository.shouldShowKeyNotice()) {
            visible = true
        }
    }
    if (!visible) return

    val tokens = MaterialTheme.nuvio
    fun dismiss() {
        TmdbSettingsRepository.markKeyNoticeSeen()
        visible = false
    }

    DialogSurface(
        onDismissRequest = ::dismiss,
        title = stringResource(Res.string.tmdb_key_notice_title),
    ) {
        Text(
            text = stringResource(Res.string.tmdb_key_notice_body),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.tmdb_key_notice_dismiss),
                onClick = ::dismiss,
            )
            DialogButton(
                text = stringResource(Res.string.tmdb_key_notice_open_settings),
                onClick = {
                    dismiss()
                    onOpenTmdbSettings()
                },
                style = DialogButtonStyle.Primary,
            )
        }
    }
}
