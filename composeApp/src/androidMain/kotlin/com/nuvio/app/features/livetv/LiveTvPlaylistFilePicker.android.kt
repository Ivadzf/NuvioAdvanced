package com.nuvio.app.features.livetv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Contexto p/ reler o arquivo SAF fora da tela de configuracoes
 * (refresh do guia, Sob demanda, alarme de gravacao). Inicializado
 * na abertura (elo protegido) e no wake do receiver de regras.
 */
internal object LiveTvPlaylistFilePlatform {
    @Volatile
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    internal fun context(): Context? = appContext
}

@Composable
internal actual fun rememberLiveTvPlaylistFilePicker(
    onPlaylistLoaded: (fileName: String?, content: String, reference: String?) -> Unit,
    onError: (String) -> Unit,
): LiveTvPlaylistFilePicker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Permissao persistente: sem ela o URI morre com o processo e
        // atualizar relendo o arquivo seria impossivel.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        LiveTvPlaylistFilePlatform.initialize(context)
        scope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    uri.displayName(context) to readPlaylistUri(context, uri)
                }
            }
            loaded.fold(
                onSuccess = { (fileName, content) ->
                    onPlaylistLoaded(fileName, content, uri.toString())
                },
                onFailure = { error ->
                    onError(error.message ?: "Failed to read M3U file.")
                },
            )
        }
    }

    return remember(launcher) {
        LiveTvPlaylistFilePicker(canPickFiles = true) {
            launcher.launch(
                arrayOf(
                    "application/x-mpegurl",
                    "application/vnd.apple.mpegurl",
                    "audio/mpegurl",
                    "audio/x-mpegurl",
                    "text/plain",
                    "application/octet-stream",
                ),
            )
        }
    }
}

internal actual fun readLiveTvLocalPlaylistFile(reference: String): String {
    val context = LiveTvPlaylistFilePlatform.context()
        ?: throw LiveTvLocalPlaylistFileMissingException()
    val uri = runCatching { Uri.parse(reference) }.getOrNull()
        ?: throw LiveTvLocalPlaylistFileMissingException()
    return try {
        readPlaylistUri(context, uri)
    } catch (error: LiveTvLocalPlaylistFileMissingException) {
        throw error
    } catch (error: Throwable) {
        // FileNotFound/Security (arquivo apagado, permissao revogada,
        // cartao removido): um so erro claro p/ quem chamou.
        throw LiveTvLocalPlaylistFileMissingException()
    }
}

private fun readPlaylistUri(context: Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw LiveTvLocalPlaylistFileMissingException()
    val bytes = input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            if (output.size() > LIVE_TV_LOCAL_PLAYLIST_MAX_BYTES) {
                throw LiveTvLocalPlaylistFileMissingException()
            }
        }
        output.toByteArray()
    }
    return bytes.decodeToString().removePrefix("\uFEFF")
}

private fun Uri.displayName(context: Context): String? {
    val cursor = runCatching {
        context.contentResolver.query(this, null, null, null, null)
    }.getOrNull() ?: return lastPathSegment
    return cursor.use {
        val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIndex >= 0 && it.moveToFirst()) it.getString(nameIndex) else lastPathSegment
    }
}
