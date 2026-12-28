package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.AddonHttpException
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_error_cause_auth
import nuvio.composeapp.generated.resources.live_tv_error_cause_http
import nuvio.composeapp.generated.resources.live_tv_error_cause_invalid
import nuvio.composeapp.generated.resources.live_tv_error_cause_no_connection
import nuvio.composeapp.generated.resources.live_tv_error_cause_not_found
import nuvio.composeapp.generated.resources.live_tv_error_cause_server
import nuvio.composeapp.generated.resources.live_tv_error_cause_timeout
import nuvio.composeapp.generated.resources.live_tv_error_cause_unknown
import nuvio.composeapp.generated.resources.live_tv_error_source_cause
import org.jetbrains.compose.resources.getString

/**
 * Causa nomeada de falha de TV ao vivo (playlist/Xtream/Stalker/EPG):
 * o erro na tela diz o motivo provavel, nao so "nao carregou".
 * So a causa entra na tela — nunca URL, usuario ou senha da lista.
 */
internal sealed interface LiveTvErrorCause {
    data object AuthRefused : LiveTvErrorCause
    data object NotFound : LiveTvErrorCause
    data object ServerError : LiveTvErrorCause
    data class Http(val statusCode: Int) : LiveTvErrorCause
    data object Timeout : LiveTvErrorCause
    data object NoConnection : LiveTvErrorCause
    data object InvalidContent : LiveTvErrorCause
    data object Unknown : LiveTvErrorCause
}

internal fun liveTvErrorCause(error: Throwable): LiveTvErrorCause {
    (error as? AddonHttpException)?.let { http ->
        return when (http.statusCode) {
            401, 403 -> LiveTvErrorCause.AuthRefused
            404, 410 -> LiveTvErrorCause.NotFound
            in 500..599 -> LiveTvErrorCause.ServerError
            else -> LiveTvErrorCause.Http(http.statusCode)
        }
    }
    val name = error::class.simpleName.orEmpty().lowercase()
    val message = error.message.orEmpty().lowercase()
    val text = "$name $message"
    return when {
        "timeout" in text || "timed out" in text -> LiveTvErrorCause.Timeout
        "unknownhost" in name || "no address associated" in text ||
            "unable to resolve host" in text || "connectexception" in name ||
            "connection refused" in text || "network is unreachable" in text ||
            "failed to connect" in text -> LiveTvErrorCause.NoConnection
        "401" in message || "403" in message || "unauthorized" in text ||
            "forbidden" in text -> LiveTvErrorCause.AuthRefused
        "404" in message || "not found" in text -> LiveTvErrorCause.NotFound
        "empty response" in text || "resposta vazia" in text ||
            "serialization" in name || "json" in name ||
            "illegalstate" in name -> LiveTvErrorCause.InvalidContent
        else -> LiveTvErrorCause.Unknown
    }
}

internal suspend fun liveTvErrorCauseLabel(cause: LiveTvErrorCause): String =
    when (cause) {
        LiveTvErrorCause.AuthRefused -> getString(Res.string.live_tv_error_cause_auth)
        LiveTvErrorCause.NotFound -> getString(Res.string.live_tv_error_cause_not_found)
        LiveTvErrorCause.ServerError -> getString(Res.string.live_tv_error_cause_server)
        is LiveTvErrorCause.Http -> getString(Res.string.live_tv_error_cause_http, cause.statusCode)
        LiveTvErrorCause.Timeout -> getString(Res.string.live_tv_error_cause_timeout)
        LiveTvErrorCause.NoConnection -> getString(Res.string.live_tv_error_cause_no_connection)
        LiveTvErrorCause.InvalidContent -> getString(Res.string.live_tv_error_cause_invalid)
        LiveTvErrorCause.Unknown -> getString(Res.string.live_tv_error_cause_unknown)
    }

/** "Nome da fonte: causa" por fonte que falhou, uma por linha. */
internal suspend fun liveTvFailedSourcesText(
    failed: List<Pair<String, LiveTvErrorCause>>,
): String {
    val lines = mutableListOf<String>()
    for ((name, cause) in failed) {
        lines += getString(
            Res.string.live_tv_error_source_cause,
            name,
            liveTvErrorCauseLabel(cause),
        )
    }
    return lines.joinToString("\n")
}
