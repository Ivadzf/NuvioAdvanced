package com.nuvio.app.core.logging

/**
 * Redacao central do log do app.
 *
 * Todo texto que entra no [InAppLogger] passa por aqui antes de ir pra
 * memoria ou pro arquivo, entao um chamador descuidado nao vaza segredo
 * no log que a pessoa copia e compartilha. Regra fixa: nunca IP, token,
 * chave (TMDB/tracker), URL de playlist com credencial, MAC, conta/e-mail
 * nem config de addon embutida no caminho da URL (o padrao
 * host/<config base64>/manifest.json e host/c/<codigo>/manifest.json:
 * a config carrega chave/conta do addon e nao pode ir pro log), nem
 * chave de debrid no meio do caminho (sort=quality|torbox=<chave>,
 * /resolve/realdebrid/<chave>/...).
 *
 * O que sobra e o que diagnostica: esquema + host (sem IP), nome do
 * addon (campo separado na linha), caminho sem credencial/config
 * (stream/movie/tt....json, manifest.json), codigo de erro, stack trace.
 */
internal object InAppLogRedaction {

    private const val REDACTED = "<redacted>"

    // URL completa em qualquer lugar da mensagem, qualquer esquema
    // (http, rtsp, rtmp...): userinfo e query saem em redactUrl.
    private val urlRegex = Regex(
        """\b[a-zA-Z][a-zA-Z0-9+.-]*://(?:\[[^\]]+\]|[^\s"'<>\[\](){}])+""",
    )

    // Host solto com caminho, sem esquema: tmdb.exemplo.com/<config>/manifest.json
    private val bareHostPathRegex = Regex(
        """\b(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?::\d{2,5})?/[^\s"'<>\[\](){}]+""",
    )

    // chave=valor / chave: valor com nome sensivel.
    private val sensitivePairRegex = Regex(
        """(?i)\b(api[_-]?key|access[_-]?token|refresh[_-]?token|id[_-]?token|token|password|passwd|pwd|senha|secret|client[_-]?secret|private[_-]?key|authorization|cookie|session|username|user[_-]?name|usuario|mac[_-]?address|mac|account|email|e-mail|config|configure|cfg|credential|credentials|debrid[_-]?key|passkey|signature|torbox|realdebrid|alldebrid|premiumize|debridlink|offcloud|putio|easydebrid|[a-z0-9]+[_-](?:key|token|secret))\b(\s*[:=]\s*)("[^"]*"|'[^']*'|[^\s,;&\]|/<>]+)""",
    )

    private val bearerRegex = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._\-+/=]+""")

    // JWT (tres blocos base64url) e chaves conhecidas por prefixo.
    private val jwtRegex = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}\b""")
    private val knownKeyRegex = Regex(
        """\b(sb_publishable|sb_secret|sk|ghp|gho|github_pat|xox[baprs])[-_][A-Za-z0-9_\-]{8,}\b""",
    )

    // Blob opaco solto na mensagem (config base64 colada sem URL).
    private val longBlobRegex = Regex("""\b[A-Za-z0-9+/=_-]{40,}\b""")

    private val macRegex = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
    private val emailRegex = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val ipv4Regex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val ipv6Regex = Regex(
        """\b(?:[0-9a-fA-F]{1,4}:){4,7}[0-9a-fA-F]{1,4}\b|\b[0-9a-fA-F]{0,4}::[0-9a-fA-F:]+\b""",
    )
    private val uuidRegex = Regex(
        """\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""",
    )

    // Host que codifica IP (sslip.io / nip.io / xip.io): 109-111-47-75.sslip.io
    private val ipHostRegex = Regex(
        """(?i)\b(?:\d{1,3}[-.]){3}\d{1,3}\.(?:sslip|nip|xip)\.io\b""",
    )

    fun redact(text: String): String {
        var result = urlRegex.replace(text) { match -> redactUrl(match.value) }
        result = bareHostPathRegex.replace(result) { match -> redactBareHostPath(match.value) }
        // Bearer/Basic antes do par chave=valor: senao "Authorization:"
        // consumiria so a palavra Bearer e o token escapava.
        result = bearerRegex.replace(result) { match -> "${match.groupValues[1]} $REDACTED" }
        result = sensitivePairRegex.replace(result) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }
        result = jwtRegex.replace(result, REDACTED)
        result = knownKeyRegex.replace(result, REDACTED)
        result = longBlobRegex.replace(result) { match ->
            if (looksLikeOpaqueBlob(match.value)) REDACTED else match.value
        }
        result = macRegex.replace(result, REDACTED)
        result = emailRegex.replace(result, REDACTED)
        result = ipHostRegex.replace(result, "<ip-host>")
        result = ipv6Regex.replace(result, "<ip>")
        result = ipv4Regex.replace(result, "<ip>")
        result = uuidRegex.replace(result, "<id>")
        return result
    }

    /**
     * URL segura p/ log: esquema + host (IP vira <ip>, host que codifica
     * IP vira <ip-host>) + caminho sem credencial nem config. Query e
     * fragmento sempre fora; userinfo sempre fora; caminho Xtream
     * (/live/usuario/senha/...) tem usuario e senha mascarados; segmento
     * de config/token no caminho (longo, base64, urlencoded ou codigo
     * curto depois de /c/, /config/ etc., ou logo antes de
     * manifest.json/stream/catalog/meta/subtitles) vira <redacted>,
     * mantendo host e o resto do caminho legiveis.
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
            val hostPort = authority.substringAfterLast('@')
            val (host, port) = splitHostPort(hostPort)
            buildString {
                append(scheme)
                append("://")
                append(safeHost(host))
                if (port.isNotEmpty() && port.all { it.isDigit() }) {
                    append(':')
                    append(port)
                }
                append(redactPath(path))
            }
        } else {
            // Sem esquema: magnet/acestream e afins nao mostram nada;
            // host solto com caminho mantem o host e redige o caminho;
            // caminho solto passa pela mesma redacao de segmentos.
            val head = withoutQuery.substringBefore('&')
            val schemeColon = head.indexOf(':')
            when {
                head.startsWith("magnet:", ignoreCase = true) -> "magnet:$REDACTED"
                schemeColon > 0 && head.take(schemeColon).all {
                    it.isLetterOrDigit() || it == '+' || it == '-' || it == '.'
                } && !head.take(schemeColon).contains('.') ->
                    head.take(schemeColon) + ":$REDACTED"
                '/' in head && '.' in head.substringBefore('/') ->
                    redactBareHostPath(head)
                else -> redactPath(head)
            }
        }
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength) + "…"
    }

    /** Host sem esquema + caminho: mascara IP/sslip e redige o caminho. */
    private fun redactBareHostPath(value: String): String {
        val withoutQuery = value.substringBefore('?').substringBefore('#')
        val slashIndex = withoutQuery.indexOf('/')
        if (slashIndex < 0) return withoutQuery
        val authority = withoutQuery.take(slashIndex)
        val path = withoutQuery.drop(slashIndex)
        val hostPort = authority.substringAfterLast('@')
        val (host, port) = splitHostPort(hostPort)
        return buildString {
            append(safeHost(host))
            if (port.isNotEmpty() && port.all { it.isDigit() }) {
                append(':')
                append(port)
            }
            append(redactPath(path))
        }
    }

    private fun splitHostPort(hostPort: String): Pair<String, String> {
        if (hostPort.startsWith("[")) {
            // IPv6 literal: [::1]:8080
            val close = hostPort.indexOf(']')
            if (close > 0) {
                val host = hostPort.substring(1, close)
                val port = hostPort.drop(close + 1).removePrefix(":")
                return host to port
            }
        }
        return hostPort.substringBefore(':') to hostPort.substringAfter(':', "")
    }

    private fun safeHost(host: String): String = when {
        host.isEmpty() -> host
        ipv4Regex.matches(host) -> "<ip>"
        ':' in host -> "<ip>"
        ipHostRegex.matches(host) -> "<ip-host>"
        else -> host
    }

    private fun redactPath(path: String): String {
        if (path.isEmpty()) return path
        val segments = path.split('/')
        val redacted = segments.mapIndexed { index, segment ->
            // Par nomeado no meio do caminho (sort=quality|torbox=KEY):
            // so o valor sensivel sai, o resto do segmento fica legivel.
            // Antes de manifest/stream o segmento inteiro continua saindo
            // como config (isConfigBeforeEndpoint), sem afrouxar.
            val namedPairs = redactSensitiveNamedPairs(segment)
            when {
                segment.isEmpty() || segment == REDACTED -> segment
                // Xtream: /live|movie|series|timeshift/<usuario>/<senha>/...
                isXtreamCredential(index, segments) -> REDACTED
                // Codigo curto depois de prefixo conhecido: /c/<codigo>/,
                // /config/<...>/, /token/<...>/ (endpoint conhecido fica).
                segments.getOrNull(index - 1)?.lowercase() in SENSITIVE_PREFIXES &&
                    segment.lowercase() !in KNOWN_ENDPOINTS -> REDACTED
                // Config logo antes do endpoint do addon:
                // host/<config>/manifest.json, host/<config>/stream/...
                isConfigBeforeEndpoint(index, segment, segments) -> REDACTED
                namedPairs != null -> namedPairs
                looksLikeOpaqueSegment(segment) -> REDACTED
                else -> segment
            }
        }
        return redacted.joinToString("/")
    }

    /**
     * Segmento com pares nome=valor separados por |, & ou %7C (pipe
     * urlencoded, comum em config de addon): mascara o valor dos nomes
     * sensiveis (debrid, *key, token...) e mantem os demais pares.
     * Devolve null se nenhum nome sensivel aparece.
     */
    private fun redactSensitiveNamedPairs(segment: String): String? {
        if ('=' !in segment) return null
        val parts = mutableListOf<String>()
        val separators = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < segment.length) {
            val separator = when {
                segment[index] == '|' || segment[index] == '&' -> segment[index].toString()
                segment.startsWith("%7C", index, ignoreCase = true) -> segment.substring(index, index + 3)
                else -> null
            }
            if (separator == null) {
                index++
            } else {
                parts += segment.substring(start, index)
                separators += separator
                index += separator.length
                start = index
            }
        }
        parts += segment.substring(start)

        var changed = false
        val redactedParts = parts.map { part ->
            val equals = part.indexOf('=')
            when {
                equals <= 0 ->
                    if (looksLikeOpaqueSegment(part)) {
                        changed = true
                        REDACTED
                    } else {
                        part
                    }
                // Nome sensivel sai sempre; valor opaco de nome qualquer
                // tambem (nao afrouxar o que o segmento inteiro escondia).
                isSensitivePairName(part.substring(0, equals)) ||
                    looksLikeOpaqueSegment(part.substring(equals + 1)) -> {
                    changed = true
                    part.substring(0, equals) + "=" + REDACTED
                }
                else -> part
            }
        }
        if (!changed) return null
        return buildString {
            redactedParts.forEachIndexed { partIndex, part ->
                if (partIndex > 0) append(separators[partIndex - 1])
                append(part)
            }
        }
    }

    private fun isSensitivePairName(name: String): Boolean {
        val lower = name.lowercase()
        return lower in DEBRID_PROVIDERS ||
            lower in SENSITIVE_PAIR_KEYS ||
            lower in SENSITIVE_PREFIXES ||
            lower in setOf("passkey", "signature", "senha", "usuario", "debridkey") ||
            lower.endsWith("_key") || lower.endsWith("-key") ||
            lower.endsWith("_token") || lower.endsWith("-token") ||
            lower.endsWith("_secret") || lower.endsWith("-secret")
    }

    private fun isXtreamCredential(index: Int, segments: List<String>): Boolean {
        val kindIndex = if (segments.firstOrNull().isNullOrEmpty()) 1 else 0
        return segments.getOrNull(kindIndex)?.lowercase() in XTREAM_KINDS &&
            index in (kindIndex + 1)..(kindIndex + 2)
    }

    private fun isConfigBeforeEndpoint(
        index: Int,
        segment: String,
        segments: List<String>,
    ): Boolean {
        val lower = segment.lowercase()
        if (lower in BENIGN_PATH_WORDS || lower in KNOWN_ENDPOINTS) return false
        val next = segments.getOrNull(index + 1)?.lowercase()
        return when {
            // Antes de manifest.json qualquer segmento nao-benigno e
            // tratado como config/codigo: o host e o nome do addon (campo
            // separado na linha) continuam identificando a fonte.
            next == "manifest.json" -> segment.length >= 3
            next in RESOURCE_DIRS ->
                segment.length >= 12 ||
                    '%' in segment || '=' in segment || '+' in segment ||
                    (segment.length >= 6 && segment.any { it.isDigit() } &&
                        segment.any { it.isLetter() }) ||
                    (segment.length >= 8 && segment.any { it.isUpperCase() } &&
                        segment.any { it.isLowerCase() })
            else -> false
        }
    }

    /**
     * Segmento opaco: longo e sem cara de palavra/slug legivel. Slug
     * legivel (palavras minusculas separadas por hifen, ano, 1080p)
     * fica; base64/base64url/hex/urlencoded com estrutura sai.
     */
    private fun looksLikeOpaqueSegment(segment: String): Boolean {
        val lower = segment.lowercase()
        if (lower in BENIGN_PATH_WORDS || lower in KNOWN_ENDPOINTS) return false
        // Extra props de catalogo Stremio: genre=Action, skip=100 ficam;
        // search= e o termo buscado pela pessoa, sai.
        if (lower.startsWith("search=")) return true
        if (KNOWN_EXTRA_PROP_REGEX.matches(segment)) return false
        if (uuidRegex.matches(segment)) return true

        val extension = segment.substringAfterLast('.', "")
        val core = if (extension.lowercase() in KNOWN_EXTENSIONS) {
            segment.dropLast(extension.length + 1)
        } else {
            segment
        }
        // chave=valor no caminho com nome sensivel sai mesmo curto.
        if ('=' in core) {
            val key = core.substringBefore('=').lowercase()
            val value = core.substringAfter('=')
            if (key in SENSITIVE_PREFIXES || key in SENSITIVE_PAIR_KEYS || value.length >= 12) {
                return true
            }
        }
        if (core.length < 12) return false
        if (core.length >= 64) return true

        // Urlencoded com estrutura de JSON/config ({, ", =, /, [, ], :, ,)
        // ou muitos escapes: config, nao titulo com %20.
        val structuralEscapes = STRUCTURAL_ESCAPES.count { core.contains(it, ignoreCase = true) }
        if (structuralEscapes > 0) return true
        if (PERCENT_ESCAPE_REGEX.findAll(core).count() >= 3 && core.length >= 24) return true

        // Padding/plus de base64 padrao.
        if ('=' in core) return true
        if ('+' in core && core.any { it.isDigit() } && core.any { it.isLetter() }) return true

        // Hex longo.
        if (core.length >= 16 && core.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return true
        }

        val hasDigit = core.any { it.isDigit() }
        val hasUpper = core.any { it.isUpperCase() }
        val hasLower = core.any { it.isLowerCase() }
        val base64Charset = core.all { it.isLetterOrDigit() || it == '-' || it == '_' }
        if (base64Charset) {
            if (isReadableSlug(core)) return false
            if (core.length >= 16 && hasDigit && hasUpper && hasLower) return true
            if (core.length >= 20 && hasDigit && (hasUpper || hasLower)) return true
            if (core.length >= 32 && hasDigit && (hasUpper || hasLower)) return true
            // Token so de letras, muito longo e sem separador de palavra.
            if (core.length >= 48 && '-' !in core && '_' !in core) return true
            return false
        }

        // Com pontos (config/JWT-like), sem cara de nome de release.
        if ('.' in core && core.length >= 24 && hasDigit && (hasUpper || hasLower) &&
            RELEASE_TOKEN_REGEX.containsMatchIn(core).not()
        ) {
            return true
        }
        return false
    }

    /** Slug legivel: partes minusculas/ano/qualidade separadas por - ou _. */
    private fun isReadableSlug(core: String): Boolean {
        if ('-' !in core && '_' !in core) return false
        val parts = core.split('-', '_').filter { it.isNotEmpty() }
        if (parts.size < 2) return false
        var alphaParts = 0
        for (part in parts) {
            val readable = part.all { it.isLowerCase() } ||
                part.all { it.isDigit() } ||
                READABLE_PART_REGEX.matches(part)
            if (!readable) return false
            if (part.any { it.isLowerCase() }) alphaParts++
        }
        return alphaParts >= 1
    }

    private fun looksLikeOpaqueBlob(value: String): Boolean {
        val hasDigit = value.any { it.isDigit() }
        val hasUpper = value.any { it.isUpperCase() }
        val hasLower = value.any { it.isLowerCase() }
        if ('=' in value || '+' in value) {
            return hasDigit && (hasUpper || hasLower)
        }
        if ('/' in value) {
            // Caminho legivel longo nao e blob: base64 padrao mistura caixa.
            return hasDigit && hasUpper && hasLower
        }
        if (value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return true
        return hasDigit && hasUpper && hasLower
    }

    private val XTREAM_KINDS = setOf("live", "movie", "series", "timeshift")

    // Servicos de debrid cuja chave costuma ir no caminho do link do
    // addon: /resolve/realdebrid/<chave>/..., sort=quality|torbox=<chave>.
    private val DEBRID_PROVIDERS = setOf(
        "torbox", "realdebrid", "alldebrid", "premiumize", "debridlink",
        "offcloud", "putio", "easydebrid",
    )

    private val SENSITIVE_PREFIXES = setOf(
        "c", "config", "configure", "cfg", "token", "auth", "key", "apikey",
        "api-key", "secret", "session", "account", "user", "username",
        "password", "passwd", "pass", "private", "credential", "credentials",
        "access", "code", "invite", "share",
        // Depois de /<debrid>/ (inclusive /resolve/<debrid>/) vem a chave.
        "torbox", "realdebrid", "alldebrid", "premiumize", "debridlink",
        "offcloud", "putio", "easydebrid",
    )

    private val SENSITIVE_PAIR_KEYS = setOf(
        "token", "apikey", "api-key", "api_key", "auth", "session", "secret",
        "password", "passwd", "user", "username", "account", "code", "config",
    )

    private val KNOWN_ENDPOINTS = setOf(
        "manifest.json", "stream", "catalog", "meta", "subtitles", "subtitle",
        "live", "movie", "series", "player_api.php", "get.php", "xmltv.php",
        "index.m3u8", "playlist.m3u8", "master.m3u8",
    )

    private val RESOURCE_DIRS = setOf("stream", "catalog", "meta", "subtitles", "subtitle")

    private val BENIGN_PATH_WORDS = setOf(
        "api", "addon", "addons", "stremio", "public", "app", "web", "br",
        "en", "pt", "pt-br", "v1", "v2", "v3",
    )

    private val KNOWN_EXTENSIONS = setOf(
        "json", "m3u8", "mpd", "ts", "mp4", "mkv", "avi", "mov", "mp3", "aac",
        "srt", "vtt", "ass", "ssa", "php", "xml", "txt", "html", "htm",
    )

    private val STRUCTURAL_ESCAPES = listOf(
        "%7b", "%7d", "%22", "%3d", "%2f", "%5b", "%5d", "%3a", "%2c",
    )

    private val PERCENT_ESCAPE_REGEX = Regex("""%[0-9A-Fa-f]{2}""")
    private val KNOWN_EXTRA_PROP_REGEX = Regex(
        """(?i)(genre|skip|sort|year|type|id)=[A-Za-z0-9%._\-]{1,40}""",
    )
    private val READABLE_PART_REGEX = Regex("""(?:\d{3,4}p|s\d{1,2}e\d{1,3}|\d+[a-z]|[a-z]+\d{1,4})""")
    private val RELEASE_TOKEN_REGEX = Regex(
        """(?i)(1080p|720p|2160p|480p|web|bluray|blu-ray|x264|x265|hevc|h264|h265)""",
    )
}
