package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.LiveTvSportsSession
import com.nuvio.app.features.livetv.LiveTvSportsSessions
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_sports_replay_failed
import org.jetbrains.compose.resources.getString

// Ponte player <-> sessao do SportsHub (10134): a sessao foi registrada
// sob o id que o player conhece (canal casado ou meta do addon). Zap
// pra canal fora do jogo desliga a sessao: ela so vale enquanto o
// canal ativo e um dos casados (ou a fonte e de addon/video do jogo).

internal val PlayerScreenRuntime.sportsSession: LiveTvSportsSession?
    get() {
        val session = LiveTvSportsSessions.find(parentMetaId)
            ?: LiveTvSportsSessions.find(activeVideoId)
            ?: return null
        return session.takeIf {
            !isLiveTvPlayback ||
                activeVideoId == parentMetaId ||
                activeVideoId in it.channelIds ||
                activeSportsChannelId != null
        }
    }

/** Video id que o painel de fontes usa (canal do jogo nao tem meta). */
internal val PlayerScreenRuntime.sourcesVideoId: String?
    get() = activeVideoId ?: parentMetaId.takeIf { sportsSession?.hasSources == true }

/** Tocando canal ao vivo do jogo (mesmo entrando pelo addon). */
internal val PlayerScreenRuntime.isLiveSource: Boolean
    get() = isLiveTvPlayback || activeSportsChannelId != null

internal fun PlayerScreenRuntime.sourceSwitchPositionMs(stream: StreamItem): Long? {
    val reachedMs = reachedPositionMs()
    val session = sportsSession ?: return reachedMs
    return session.positionAfterSwitch(
        fromHighlights = session.isHighlights(
            url = activeSourceUrl,
            addonId = activeProviderAddonId,
            title = activeStreamTitle,
            subtitle = activeStreamSubtitle,
        ),
        toHighlights = session.isHighlights(
            url = stream.playableDirectUrl.orEmpty(),
            addonId = stream.addonId,
            title = stream.streamLabel,
            subtitle = stream.streamSubtitle,
        ),
        reachedMs = reachedMs,
    )
}

/** Link da lista envelheceu: refez a lista e toca a mesma stream nova. */
internal fun PlayerScreenRuntime.renewSportsLinkForPlayer(
    stream: StreamItem,
    onRenewed: (StreamItem) -> Unit,
): Boolean {
    val session = sportsSession?.takeIf { it.needsNewLink(stream) } ?: return false
    scope.launch {
        val renewed = session.withNewLink(stream)
        if (renewed == null) {
            NuvioToastController.show(getString(Res.string.live_tv_sports_replay_failed))
        } else {
            onRenewed(renewed)
        }
    }
    return true
}
