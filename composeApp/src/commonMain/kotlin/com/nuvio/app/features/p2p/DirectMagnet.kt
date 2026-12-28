package com.nuvio.app.features.p2p

/**
 * Magnet colado pelo usuario (ou aberto de outro app): so o hash, o nome
 * de exibicao e os trackers declarados no proprio link. Nada e buscado
 * fora daqui; quem toca e o motor P2P local ou o TorrServer do usuario,
 * pelo mesmo caminho das fontes torrent dos addons.
 */
data class DirectMagnet(
    val infoHash: String,
    val displayName: String? = null,
    val trackers: List<String> = emptyList(),
) {
    /** Titulo p/ o player: nome do magnet limpo, senao um rotulo curto. */
    val title: String
        get() = displayName
            ?.replace('.', ' ')
            ?.replace('_', ' ')
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf(String::isNotBlank)
            ?: "Magnet ${infoHash.take(8)}"
}

/**
 * Aceita `magnet:?xt=urn:btih:...` (hex ou base32, v1 e v2 via
 * `urn:btmh:1220...`), `urn:btih:...` solto e hash puro colado
 * (40/64 hex ou 32 base32). Qualquer outra coisa devolve null.
 */
fun parseDirectMagnet(input: String): DirectMagnet? {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return null

    if (!trimmed.startsWith("magnet:", ignoreCase = true)) {
        val bare = trimmed
            .removePrefix("urn:btih:")
            .removePrefix("urn:btmh:1220")
            .trim()
        val hash = normalizeMagnetHash(bare) ?: return null
        return DirectMagnet(infoHash = hash)
    }

    val query = trimmed.substringAfter('?', missingDelimiterValue = "")
    if (query.isBlank()) return null
    var infoHash: String? = null
    var displayName: String? = null
    val trackers = mutableListOf<String>()
    for (pair in query.split('&')) {
        if (pair.isBlank()) continue
        val key = pair.substringBefore('=').trim().lowercase()
        val rawValue = pair.substringAfter('=', missingDelimiterValue = "")
        when (key) {
            "xt" -> {
                val topic = percentDecode(rawValue).trim()
                val candidate = when {
                    topic.startsWith("urn:btih:", ignoreCase = true) ->
                        topic.substring("urn:btih:".length)
                    topic.startsWith("urn:btmh:1220", ignoreCase = true) ->
                        topic.substring("urn:btmh:1220".length)
                    else -> null
                }
                if (candidate != null && infoHash == null) {
                    infoHash = normalizeMagnetHash(candidate.trim())
                }
            }
            "dn" -> if (displayName == null) {
                displayName = percentDecode(rawValue.replace('+', ' '))
                    .trim()
                    .takeIf(String::isNotBlank)
            }
            "tr" -> percentDecode(rawValue).trim()
                .takeIf(String::isNotBlank)
                ?.let(trackers::add)
        }
    }
    val hash = infoHash ?: return null
    return DirectMagnet(
        infoHash = hash,
        displayName = displayName,
        trackers = trackers.distinct(),
    )
}

/** Extrai o primeiro magnet de um texto compartilhado, se houver. */
fun extractDirectMagnetFromText(text: String): DirectMagnet? {
    val start = text.indexOf("magnet:?", ignoreCase = true)
    if (start < 0) return parseDirectMagnet(text)
    val candidate = text.substring(start).takeWhile { !it.isWhitespace() }
    return parseDirectMagnet(candidate.trimEnd('.', ',', ')', ']', '"', '\''))
}

private fun normalizeMagnetHash(raw: String): String? {
    val value = raw.trim().lowercase()
    return when {
        (value.length == 40 || value.length == 64) &&
            value.all { it in '0'..'9' || it in 'a'..'f' } -> value
        value.length == 32 -> decodeBase32InfoHash(value)
        else -> null
    }
}

private fun decodeBase32InfoHash(value: String): String? {
    val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
    val bytes = ByteArray(20)
    var buffer = 0
    var bits = 0
    var index = 0
    for (char in value) {
        val digit = alphabet.indexOf(char)
        if (digit < 0) return null
        buffer = (buffer shl 5) or digit
        bits += 5
        if (bits >= 8) {
            bits -= 8
            if (index >= bytes.size) return null
            bytes[index++] = ((buffer ushr bits) and 0xff).toByte()
        }
    }
    if (index != bytes.size) return null
    return bytes.joinToString("") { byte ->
        val unsigned = byte.toInt() and 0xff
        unsigned.toString(16).padStart(2, '0')
    }
}

private fun percentDecode(value: String): String {
    if ('%' !in value) return value
    val bytes = mutableListOf<Byte>()
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '%' && index + 2 < value.length) {
            val hex = value.substring(index + 1, index + 3)
            val decoded = hex.toIntOrNull(16)
            if (decoded != null) {
                bytes.add(decoded.toByte())
                index += 3
                continue
            }
        }
        char.toString().encodeToByteArray().forEach(bytes::add)
        index++
    }
    return bytes.toByteArray().decodeToString()
}
