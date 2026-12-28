package com.nuvio.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nuvio.app.features.p2p.extractDirectMagnetFromText
import com.nuvio.app.features.settings.AppIconPlatform

class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val link = resolveIncomingLink(intent)
        startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = AppIconPlatform.currentLauncherComponent(this@LinkActivity)
                if (link != null) {
                    putExtra(EXTRA_LINK, link)
                }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
        )
        finish()
    }

    /**
     * Link direto (nuvio://, stremio://, magnet:) ou texto compartilhado
     * com um magnet dentro — nesse caso so o magnet segue p/ o app, o
     * resto do texto nao. Sem link nenhum (widget vazio) abre o app.
     */
    private fun resolveIncomingLink(intent: Intent?): String? {
        intent?.dataString?.takeIf(String::isNotBlank)?.let { return it }
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?.takeIf(String::isNotBlank)
            ?: return null
        val magnet = extractDirectMagnetFromText(sharedText) ?: return null
        return buildString {
            append("magnet:?xt=urn:")
            if (magnet.infoHash.length == 64) {
                append("btmh:1220")
            } else {
                append("btih:")
            }
            append(magnet.infoHash)
            magnet.displayName?.let { name ->
                append("&dn=")
                append(name.replace(" ", "%20"))
            }
            magnet.trackers.forEach { tracker ->
                append("&tr=")
                append(tracker.replace(":", "%3A").replace("/", "%2F"))
            }
        }
    }

    companion object {
        const val EXTRA_LINK = "link"
    }
}
