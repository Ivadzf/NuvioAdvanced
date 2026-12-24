package com.nuvio.app.core.logging

/**
 * Redacao central do log do app.
 *
 * Todo texto que entra no [InAppLogger] passa por aqui antes de ir pra
 * memoria ou pro arquivo, entao um chamador descuidado nao vaza segredo
 * no log que a pessoa copia e compartilha. Regra fixa: nunca IP, token,
 * chave (TMDB/tracker), URL de playlist com credencial, MAC, conta/e-mail.
 *
 * O que sobra e o que diagnostica: esquema + host (sem IP), caminho sem
 * credencial, nome do addon, codigo de erro, stack trace.
 */
internal object InAppLogRedaction {

    private const val REDACTED = "<redacted>"

    // URL completa em qualquer lugar da mensagem.
    private val urlRegex = Regex("""https?://[^\s"'<>\[\](){}]+""", RegexOption.IGNORE_CASE)

    // chave=valor / chave: valor com nome sensivel.
    private val sensitivePairRegex = Regex(
        """(?i)\b(api[_-]?key|access[_-]?token|refresh[_-]?token|id[_-]?token|token|password|passwd|pwd|secret|client[_-]?secret|authorization|cookie|session|username|user[_-]?name|mac[_-]?address|mac|account|email|e-mail)\b(\s*[:=]\s*)("[^"]*"|'[^']*'|[^\s,;&\]]+)""",
    )

    private val bearerRegex = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._\-+/=]+""")

    // JWT (tres blocos base64url) e chaves conhecidas por prefixo.
    private val jwtRegex = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}\b""")
    private val knownKeyRegex = Regex(
        """\b(sb_publishable|sb_secret|sk|ghp|gho|github_pat|xox[baprs])[-_][A-Za-z0-9_\-]{8,}\b""",
    )

    private val macRegex = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
    private val emailRegex = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val ipv4Regex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val uuidRegex = Regex(
        """\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""",
    )

    // Host que codifica IP (sslip.io / nip.io): 109-111-47-75.sslip.io
    private val ipHostRegex = Regex(
        """(?i)\b(?:\d{1,3}[-.]){3}\d{1,3}\.(?:sslip\.io|nip\.io)\b""",
    )

    fun redact(text: String): String {
        var result = urlRegex.replace(text) { match -> redactUrl(match.value) }
        // Bearer/Basic antes do par chave=valor: senao "Authorization:"
        // consumiria so a palavra Bearer e o token escapava.
        result = bearerRegex.replace(result) { match -> "${match.groupValues[1]} $REDACTED" }
        result = sensitivePairRegex.replace(result) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }
        result = jwtRegex.replace(result, REDACTED)
        result = knownKeyRegex.replace(result, REDACTED)
        result = macRegex.replace(result, REDACTED)
        result = emailRegex.replace(result, REDACTED)
        result = ipHostRegex.replace(result, "<ip-host>")
        result = ipv4Regex.replace(result, "<ip>")
        result = uuidRegex.replace(result, "<id>")
        return result
    }

    /**
     * URL segura p/ log: esquema + host (IP vira <ip>) + caminho sem
     * credencial. Query e fragmento sempre fora; userinfo sempre fora;
     * caminho Xtream (/live/usuario/senha/...) tem usuario e senha
     * mascarados; segmento longo que parece token tambem.
     */
    fun redactUrl(url: String?, maxLength: Int = 180): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return "<empty>"

        val withoutQuery = raw.substringBefore('?').substringBefore('#')
        val schemeSeparator = withoutQuery.indexOf("://")
        val cleaned = if (schemeSeparator >= 0) {
            val scheme = withoutQuery.take(schemeSeparator)
            val rest = withoutQuery.drop(schemeSeparator + 3)
            val slashIndex = rest.indexOf('/')
            val authority = if (slashIndex >= 0) rest.take(slashIndex) else rest
            val path = if (slashIndex >= 0) rest.drop(slashIndex) else ""
            val hostPort = authority.substringAfter('@')
            val host = hostPort.substringBefore(':')
            val port = hostPort.substringAfter(':', "")
            val safeHost = when {
                ipv4Regex.matches(host) -> "<ip>"
                ipHostRegex.matches(host) -> "<ip-host>"
                else -> host
            }
            buildString {
                append(scheme)
                append("://")
                append(safeHost)
                if (port.isNotEmpty() && port.all { it.isDigit() }) {
                    append(':')
                    append(port)
                }
                append(redactPath(path))
            }
        } else {
            // Sem esquema (caminho solto, magnet etc.): so o comeco, sem query.
            val head = withoutQuery.substringBefore('&')
            if (head.startsWith("magnet:", ignoreCase = true)) {
                "magnet:$REDACTED"
            } else {
                redactPath(head)
            }
        }
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength) + "…"
    }

    private fun redactPath(path: String): String {
        if (path.isEmpty()) return path
        val segments = path.split('/')
        val redacted = segments.mapIndexed { index, segment ->
            when {
                segment.isEmpty() -> segment
                // Xtream: /live|movie|series/<usuario>/<senha>/...
                index in 2..3 && segments.getOrNull(1)?.lowercase() in XTREAM_KINDS -> REDACTED
                looksLikeToken(segment) -> REDACTED
                else -> segment
            }
        }
        return redacted.joinToString("/")
    }

    private fun looksLikeToken(segment: String): Boolean {
        val value = segment.substringBefore('.')
        if (value.length < 24) return false
        // Hex longo ou base64url longo sem separador de palavra.
        val hexLike = value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val base64Like = value.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
            value.any { it.isDigit() } && value.any { it.isLetter() }
        return hexLike || base64Like
    }

    private val XTREAM_KINDS = setOf("live", "movie", "series")
}
