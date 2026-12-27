package com.nuvio.app.features.party.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.nuvio.app.core.build.AppFeaturePolicy

/**
 * Contexto da aplicação para o motor de voz/FGS, preenchido na abertura
 * do app (nunca em inicializador estático com objeto de plataforma).
 */
internal object AndroidVoiceContext {
    @Volatile
    var appContext: Context? = null
        private set

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }
}

internal actual val partyVoiceAvailable: Boolean = true

internal actual fun createVoiceRoomEngine(
    transport: SignalingTransport,
    selfMemberId: String,
    isMember: (String) -> Boolean,
): VoiceRoomEngine? {
    val context = AndroidVoiceContext.appContext ?: return null
    return WebRtcMeshVoiceEngine(
        context = context,
        transport = transport,
        selfMemberId = selfMemberId,
        isMember = isMember,
    )
}

@Composable
internal actual fun rememberPartyVoicePermissionRequester(
    onResult: (Boolean) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val latestResult = rememberUpdatedState(onResult)
    SideEffect {
        AndroidVoiceContext.initialize(context)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        latestResult.value(granted)
    }
    return {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            latestResult.value(true)
        } else {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

internal actual fun partyVoiceForegroundStart(listenOnly: Boolean) {
    if (!AppFeaturePolicy.partyVoiceForegroundServiceEnabled) return
    val context = AndroidVoiceContext.appContext ?: return
    PartyVoiceService.start(context, listenOnly)
}

internal actual fun partyVoiceForegroundStop() {
    val context = AndroidVoiceContext.appContext ?: return
    PartyVoiceService.stop(context)
}
