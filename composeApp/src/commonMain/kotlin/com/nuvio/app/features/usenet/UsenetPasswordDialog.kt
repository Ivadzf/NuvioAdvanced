package com.nuvio.app.features.usenet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusRing
import com.nuvio.app.features.settings.SettingsSecretTextField
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.usenet_cancel
import nuvio.composeapp.generated.resources.usenet_password_body
import nuvio.composeapp.generated.resources.usenet_password_label
import nuvio.composeapp.generated.resources.usenet_password_missing
import nuvio.composeapp.generated.resources.usenet_password_open
import nuvio.composeapp.generated.resources.usenet_password_remember
import nuvio.composeapp.generated.resources.usenet_password_remembered_wrong
import nuvio.composeapp.generated.resources.usenet_password_title
import nuvio.composeapp.generated.resources.usenet_password_try_without
import nuvio.composeapp.generated.resources.usenet_password_wrong
import org.jetbrains.compose.resources.stringResource

/**
 * The archive password dialog, mounted once at the app root: a manual Usenet open that needs a
 * password asks here, wherever it was picked from, including inside the player.
 */
@Composable
internal fun UsenetPasswordPromptHost() {
    val request by UsenetPlayback.passwordRequests.collectAsStateWithLifecycle()
    request?.let { current ->
        key(current.id) { UsenetPasswordDialog(current) }
    }
}

@Composable
private fun UsenetPasswordDialog(request: UsenetPasswordRequest) {
    val tokens = MaterialTheme.nuvio
    var password by remember { mutableStateOf("") }
    var rememberPassword by remember { mutableStateOf(true) }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }

    fun answer(result: UsenetPasswordAnswer) = UsenetPlayback.answerPasswordRequest(request, result)
    fun submit() {
        if (password.isNotBlank()) answer(UsenetPasswordAnswer.Entered(password, rememberPassword))
    }

    DialogSurface(
        scrollContent = false,
        onDismissRequest = { answer(UsenetPasswordAnswer.Cancelled) },
        title = stringResource(Res.string.usenet_password_title),
    ) {
        request.releaseTitle?.takeIf { it.isNotBlank() }?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(Res.string.usenet_password_body),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        val notice = when (request.notice) {
            UsenetPasswordNotice.FIRST -> null
            UsenetPasswordNotice.MISSING -> Res.string.usenet_password_missing
            UsenetPasswordNotice.WRONG -> Res.string.usenet_password_wrong
            UsenetPasswordNotice.REMEMBERED_WRONG -> Res.string.usenet_password_remembered_wrong
        }
        if (notice != null) {
            Text(
                text = stringResource(notice),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
        }
        SettingsSecretTextField(
            value = password,
            onValueChange = { password = it.take(MAX_ARCHIVE_PASSWORD_LENGTH) },
            label = stringResource(Res.string.usenet_password_label),
            modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus),
            imeAction = ImeAction.Done,
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusRing(shape = tokens.shapes.compactCard, focusedScale = 1.01f)
                .toggleable(
                    value = rememberPassword,
                    role = Role.Checkbox,
                    onValueChange = { rememberPassword = it },
                ),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = rememberPassword,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = tokens.colors.accent,
                    checkmarkColor = tokens.colors.onAccent,
                ),
            )
            Text(
                text = stringResource(Res.string.usenet_password_remember),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.usenet_cancel),
                onClick = { answer(UsenetPasswordAnswer.Cancelled) },
            )
            if (request.allowTryWithout) {
                DialogButton(
                    text = stringResource(Res.string.usenet_password_try_without),
                    onClick = { answer(UsenetPasswordAnswer.TryWithout) },
                )
            }
            DialogButton(
                text = stringResource(Res.string.usenet_password_open),
                onClick = ::submit,
                style = DialogButtonStyle.Primary,
                enabled = password.isNotBlank(),
            )
        }
    }
}
