package com.nuvio.app.features.privatehome

import androidx.compose.runtime.Composable
import com.nuvio.app.features.profiles.PinEntryDialog
import com.nuvio.app.features.profiles.PinVerifyResult
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.private_home_pin_enter_title
import nuvio.composeapp.generated.resources.private_home_pin_wait
import nuvio.composeapp.generated.resources.private_home_pin_wrong
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Dialogo de PIN da home privada (mesmo componente do perfil e do modo
 * infantil). [unlockSession] falso so autoriza a acao (guardar titulo)
 * sem destravar a sessao. Erro/espera reusam a escala do modo infantil.
 */
@Composable
internal fun PrivateHomePinDialog(
    unlockSession: Boolean = true,
    onDismiss: () -> Unit,
    onVerified: () -> Unit,
) {
    val wrongMessage = stringResource(Res.string.private_home_pin_wrong)
    PinEntryDialog(
        profileName = stringResource(Res.string.private_home_pin_enter_title),
        onVerify = { pin ->
            when (PrivateHomeRepository.verifyPin(pin, unlockSession = unlockSession)) {
                PrivatePinResult.UNLOCKED -> PinVerifyResult(unlocked = true)
                PrivatePinResult.WAIT -> PinVerifyResult(
                    unlocked = false,
                    retryAfterSeconds = PrivateHomeRepository.pinWaitRemainingSeconds(),
                    message = getString(
                        Res.string.private_home_pin_wait,
                        PrivateHomeRepository.pinWaitRemainingSeconds(),
                    ),
                )
                PrivatePinResult.WRONG_PIN, PrivatePinResult.NO_PIN ->
                    PinVerifyResult(unlocked = false, message = wrongMessage)
            }
        },
        onDismiss = onDismiss,
        onVerified = { onVerified() },
    )
}
