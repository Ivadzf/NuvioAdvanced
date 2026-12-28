package com.nuvio.app.features.player

import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.external_player_custom_link
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

private data class IosExternalPlayerSpec(
    val id: String,
    val name: String,
    val scheme: String,
    val buildUrl: (ExternalPlayerPlaybackRequest) -> String,
)

private val iosExternalPlayerSpecs = listOf(
    IosExternalPlayerSpec(
        id = "infuse",
        name = "Infuse",
        scheme = "infuse",
        buildUrl = infusePlaybackCallbacks::prepare,
    ),
    IosExternalPlayerSpec(
        id = "vlc",
        name = "VLC",
        scheme = "vlc-x-callback",
        buildUrl = { request ->
            buildString {
                append("vlc-x-callback://x-callback-url/stream?url=")
                append(request.sourceUrl.percentEncodeForUrl())
                request.subtitles?.firstOrNull()?.let { subtitle ->
                    append("&sub=")
                    append(subtitle.url.percentEncodeForUrl())
                }
            }
        },
    ),
    IosExternalPlayerSpec(
        id = "outplayer",
        name = "Outplayer",
        scheme = "outplayer",
        buildUrl = { request ->
            buildString {
                append("outplayer://x-callback-url/play?url=")
                append(request.sourceUrl.percentEncodeForUrl())
                append("&filename=")
                append(request.buildPlayerTitle(includeEpisodeTitle = true).percentEncodeForUrl())
            }
        },
    ),
    IosExternalPlayerSpec(
        id = "vidhub",
        name = "VidHub",
        scheme = "open-vidhub",
        buildUrl = { request ->
            "open-vidhub://x-callback-url/open?url=${request.sourceUrl.percentEncodeForUrl()}"
        },
    ),
)

internal actual object ExternalPlayerPlatform {
    actual fun defaultPlayerId(): String? = null

    actual fun availablePlayers(): List<ExternalPlayerApp> {
        val detected = iosExternalPlayerSpecs.filter { spec -> spec.isDetected() }
        val customLink = ExternalPlayerApp(
            EXTERNAL_PLAYER_CUSTOM_LINK_ID,
            runBlocking { getString(Res.string.external_player_custom_link) },
        )
        return detected.ifEmpty { iosExternalPlayerSpecs }
            .map { spec -> ExternalPlayerApp(spec.id, spec.name) } + customLink
    }

    actual fun open(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
        customLinkTemplate: String?,
    ): ExternalPlayerOpenResult {
        if (playerId == EXTERNAL_PLAYER_CUSTOM_LINK_ID) {
            val url = customLinkUrl(request, customLinkTemplate)
                ?: return ExternalPlayerOpenResult.NotConfigured
            UIApplication.sharedApplication.openURL(
                url = url,
                options = emptyMap<Any?, Any>(),
                completionHandler = {},
            )
            return ExternalPlayerOpenResult.Opened
        }
        if (playerId.isNullOrBlank()) return ExternalPlayerOpenResult.NotConfigured
        val spec = iosExternalPlayerSpecs.firstOrNull { it.id == playerId }
            ?: return ExternalPlayerOpenResult.NotConfigured
        if (!spec.isDetected() && canProbeAnyPlayer()) {
            return ExternalPlayerOpenResult.NoPlayerAvailable
        }
        val url = NSURL.URLWithString(spec.buildUrl(request))
            ?: return ExternalPlayerOpenResult.Failed
        UIApplication.sharedApplication.openURL(
            url = url,
            options = emptyMap<Any?, Any>(),
            completionHandler = { opened ->
                if (!opened) infusePlaybackCallbacks.cancelLaunch(url.absoluteString.orEmpty())
            },
        )
        return ExternalPlayerOpenResult.Opened
    }

    actual fun buildIntent(
        request: ExternalPlayerPlaybackRequest,
        playerId: String?,
        customLinkTemplate: String?,
    ): ExternalPlayerIntentResult {
        if (playerId == EXTERNAL_PLAYER_CUSTOM_LINK_ID) {
            // An invalid template has no normal player to fall back to on iOS:
            // report not configured instead of opening anything.
            val url = customLinkUrl(request, customLinkTemplate)
                ?: return ExternalPlayerIntentResult.NotConfigured
            return ExternalPlayerIntentResult.Success(url)
        }
        if (playerId.isNullOrBlank()) return ExternalPlayerIntentResult.NotConfigured
        val spec = iosExternalPlayerSpecs.firstOrNull { it.id == playerId }
            ?: return ExternalPlayerIntentResult.NotConfigured
        if (!spec.isDetected() && canProbeAnyPlayer()) {
            return ExternalPlayerIntentResult.Failed
        }
        val url = NSURL.URLWithString(spec.buildUrl(request))
            ?: return ExternalPlayerIntentResult.Failed
        return ExternalPlayerIntentResult.Success(url)
    }
}

private fun customLinkUrl(
    request: ExternalPlayerPlaybackRequest,
    customLinkTemplate: String?,
): NSURL? = expandExternalPlayerCustomLink(
    template = customLinkTemplate,
    sourceUrl = request.sourceUrl,
    title = request.buildPlayerTitle(includeEpisodeTitle = true),
)?.let { NSURL.URLWithString(it) }

private fun IosExternalPlayerSpec.isDetected(): Boolean =
    UIApplication.sharedApplication.canOpenURL(schemeProbeUrl())

private fun canProbeAnyPlayer(): Boolean = iosExternalPlayerSpecs.any { it.isDetected() }

private fun IosExternalPlayerSpec.schemeProbeUrl(): NSURL =
    NSURL.URLWithString("$scheme://") ?: NSURL.URLWithString("nuvio://")!!

