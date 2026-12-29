package com.nuvio.app.features.usenet

/**
 * Archive passwords the user typed for passworded releases, remembered per profile inside the
 * encrypted [UsenetSourceConfiguration]: never synced, never exported, and keyed only by hashes,
 * so neither a release title nor an NZB link (which carries the indexer key) is stored with them.
 * The engine protocol has no password field; it reads `<head><meta type="password">` from the NZB,
 * so a typed password is injected into a downloaded copy of the NZB (see [injectNzbPassword]) and
 * that copy is served to the engine over loopback.
 */

/** Most remembered entries; one release takes two (its NZB and its title), oldest evicted first. */
internal const val MAX_ARCHIVE_PASSWORD_ENTRIES = 100

/** The engine ignores a longer NZB password, so a longer one is never stored or injected. */
internal const val MAX_ARCHIVE_PASSWORD_LENGTH = 1024

/** How an open failed for want of the archive password: none was given, or the given one is wrong. */
internal enum class UsenetPasswordFailure { MISSING, WRONG }

/**
 * The password failure [message] reports, by the engine's exact wording for RAR and 7z; null for
 * anything else, including an unsupported encryption method, which no password can open.
 */
internal fun usenetPasswordFailure(message: String?): UsenetPasswordFailure? {
    val text = message.orEmpty()
    return when {
        "needs a password, but the NZB has none" in text -> UsenetPasswordFailure.MISSING
        "does not open this RAR archive" in text || "does not open this 7z archive" in text ->
            UsenetPasswordFailure.WRONG
        else -> null
    }
}

internal fun isUsenetPasswordFailure(message: String?): Boolean = usenetPasswordFailure(message) != null

/**
 * A release title as remembered passwords compare it: release spelling without accents, lowercase,
 * punctuation as spaces, so the same upload from another indexer still matches.
 */
internal fun normalizedReleaseTitle(title: String?): String? =
    title?.let { NewznabProtocol.releaseSpelling(it) }
        ?.lowercase()
        ?.replace(NON_TITLE_WORD, " ")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private val NON_TITLE_WORD = Regex("[^\\p{L}\\p{N}]+")

/**
 * The keys a release's remembered password is kept under, most specific first: a hash of its NZB
 * link with the indexer keys taken out, and a hash of its normalized title. Either one finds it.
 */
internal fun archivePasswordKeys(nzbUrl: String?, title: String?, config: UsenetSourceConfiguration): List<String> =
    listOfNotNull(
        nzbUrl?.takeIf { it.isNotBlank() }?.let {
            UsenetText.sha256Hex("nzb\n" + UsenetKeptLinks.withoutApiKeys(it, config))
        },
        normalizedReleaseTitle(title)?.let { UsenetText.sha256Hex("title\n$it") },
    ).distinct()

/** The password remembered under any of [keys], most specific key first; null when none is. */
internal fun rememberedArchivePassword(passwords: Map<String, String>, keys: List<String>): String? =
    keys.firstNotNullOfOrNull { passwords[it] }

/**
 * [passwords] with [password] remembered under every key in [keys], moved to the newest end and
 * capped at [MAX_ARCHIVE_PASSWORD_ENTRIES] entries, oldest evicted first.
 */
internal fun withRememberedArchivePassword(
    passwords: Map<String, String>,
    keys: List<String>,
    password: String,
): Map<String, String> {
    val updated = LinkedHashMap(passwords)
    for (key in keys) {
        updated.remove(key)
        updated[key] = password
    }
    while (updated.size > MAX_ARCHIVE_PASSWORD_ENTRIES) updated.remove(updated.keys.first())
    return updated
}

/**
 * The engine cache scope of an NZB carrying a typed password: changing the password changes the
 * scope, so a cached copy with the old password in its index is never read for the new one. The
 * link enters only as a hash, with its indexer keys already taken out by the caller.
 */
internal fun archivePasswordCacheScope(nzbUrlWithoutKeys: String, password: String): String =
    "pw-" + UsenetText.sha256Hex(nzbUrlWithoutKeys + "\n" + UsenetText.sha256Hex(password))

/**
 * [nzb] with its head password meta set to [password], as the engine reads it: an existing password
 * meta is replaced, a head is created after the `<nzb>` tag when there is none, and the declaration
 * and doctype before it are left as they are. Throws [IllegalArgumentException] when [nzb] has no
 * `<nzb>` tag, so it is not an NZB at all. The password is written as typed; the engine trims its
 * ends, as it does a password the NZB itself carries.
 */
internal fun injectNzbPassword(nzb: String, password: String): String {
    val meta = "<meta type=\"password\">" + escapeXmlText(password) + "</meta>"
    if (PASSWORD_META.containsMatchIn(nzb)) {
        return PASSWORD_META.replace(nzb) { meta }
    }
    HEAD_OPEN.find(nzb)?.let { head ->
        return if (head.value.endsWith("/>")) {
            nzb.replaceRange(head.range, "<head>$meta</head>")
        } else {
            nzb.replaceRange(head.range.last + 1, head.range.last + 1, meta)
        }
    }
    val root = NZB_OPEN.find(nzb) ?: throw IllegalArgumentException("Not an NZB document")
    return if (root.value.endsWith("/>")) {
        val open = root.value.removeSuffix("/>").trimEnd() + ">"
        nzb.replaceRange(root.range, "$open<head>$meta</head></nzb>")
    } else {
        nzb.replaceRange(root.range.last + 1, root.range.last + 1, "<head>$meta</head>")
    }
}

private val PASSWORD_META = Regex(
    """<meta\b[^>]*\btype\s*=\s*(?:"password"|'password')[^>]*(?:/>|>.*?</meta\s*>)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val HEAD_OPEN = Regex("""<head(?:\s[^>]*)?/?>""", RegexOption.IGNORE_CASE)
private val NZB_OPEN = Regex("""<nzb(?:\s[^>]*)?/?>""", RegexOption.IGNORE_CASE)

/**
 * [value] as XML text: markup characters and everything outside printable ASCII become character
 * references, so the injected meta is plain ASCII whatever the NZB's declared encoding and the
 * engine's XML reader hands back exactly the password that was typed.
 */
private fun escapeXmlText(value: String): String = buildString {
    var index = 0
    while (index < value.length) {
        val char = value[index]
        val pair = char.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate()
        val codePoint = if (pair) {
            0x10000 + ((char.code - 0xD800) shl 10) + (value[index + 1].code - 0xDC00)
        } else {
            char.code
        }
        when {
            char == '&' -> append("&amp;")
            char == '<' -> append("&lt;")
            char == '>' -> append("&gt;")
            char == '"' -> append("&quot;")
            char == '\'' -> append("&apos;")
            codePoint in 0x20..0x7E -> append(char)
            else -> append("&#").append(codePoint).append(';')
        }
        index += if (pair) 2 else 1
    }
}

/**
 * Bytes as text one byte per character, and back: an NZB in any declared encoding survives the
 * password injection byte for byte, since the injected meta is plain ASCII.
 */
internal fun ByteArray.toLatin1Text(): String = buildString(size) {
    for (byte in this@toLatin1Text) append((byte.toInt() and 0xFF).toChar())
}

internal fun String.toLatin1Bytes(): ByteArray = ByteArray(length) { (this[it].code and 0xFF).toByte() }
