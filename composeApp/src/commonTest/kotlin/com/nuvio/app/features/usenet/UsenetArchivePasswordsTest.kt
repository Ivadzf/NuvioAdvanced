package com.nuvio.app.features.usenet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Typed archive passwords: NZB injection, remembered keys, and the engine's failure wording. */
class UsenetArchivePasswordsTest {
    private val indexer = UsenetIndexer(id = "idx-a", name = "A", apiUrl = "https://a.test", apiKey = "aaaaaaaa1111")
    private val config = UsenetSourceConfiguration(indexers = listOf(indexer))

    @Test
    fun passwordGoesIntoAnExistingHead() {
        val nzb = """<?xml version="1.0" encoding="UTF-8"?>
            <nzb xmlns="http://www.newzbin.com/DTD/2003/nzb"><head><meta type="title">Movie</meta></head>
            <file subject="movie.mkv"></file></nzb>"""
        val injected = injectNzbPassword(nzb, "secret")
        assertTrue("""<head><meta type="password">secret</meta><meta type="title">Movie</meta></head>""" in injected)
    }

    @Test
    fun headIsCreatedAfterTheNzbTagKeepingDeclarationAndDoctype() {
        val nzb = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE nzb PUBLIC "-//newzBin//DTD NZB 1.1//EN" "http://www.newzbin.com/DTD/nzb/nzb-1.1.dtd">
            <nzb xmlns="http://www.newzbin.com/DTD/2003/nzb"><file subject="movie.mkv"></file></nzb>"""
        val injected = injectNzbPassword(nzb, "secret")
        assertTrue(injected.startsWith("""<?xml version="1.0" encoding="UTF-8"?>"""))
        assertTrue("""<!DOCTYPE nzb PUBLIC "-//newzBin//DTD NZB 1.1//EN" "http://www.newzbin.com/DTD/nzb/nzb-1.1.dtd">""" in injected)
        assertTrue(
            """<nzb xmlns="http://www.newzbin.com/DTD/2003/nzb"><head><meta type="password">secret</meta></head><file""" in injected,
        )
    }

    @Test
    fun anExistingPasswordMetaIsReplacedWhateverItsQuoting() {
        val single = """<nzb><head><meta type='password'>old</meta></head><file/></nzb>"""
        assertEquals(
            """<nzb><head><meta type="password">new</meta></head><file/></nzb>""",
            injectNzbPassword(single, "new"),
        )
        val selfClosing = """<nzb><head><meta type = "password" /></head><file/></nzb>"""
        assertEquals(
            """<nzb><head><meta type="password">new</meta></head><file/></nzb>""",
            injectNzbPassword(selfClosing, "new"),
        )
        val selfClosingHead = """<nzb><head/><file/></nzb>"""
        assertEquals(
            """<nzb><head><meta type="password">new</meta></head><file/></nzb>""",
            injectNzbPassword(selfClosingHead, "new"),
        )
    }

    @Test
    fun thePasswordIsEscapedAsXmlText() {
        val injected = injectNzbPassword("<nzb><file/></nzb>", """a&b<c>d"e'f é😀""")
        assertTrue(
            """<meta type="password">a&amp;b&lt;c&gt;d&quot;e&apos;f &#233;&#128512;</meta>""" in injected,
        )
    }

    @Test
    fun somethingThatIsNotAnNzbIsRefused() {
        assertFailsWith<IllegalArgumentException> { injectNzbPassword("<html><body>login</body></html>", "secret") }
        assertFailsWith<IllegalArgumentException> { injectNzbPassword("", "secret") }
    }

    @Test
    fun latin1BytesSurviveInjectionByteForByte() {
        val bytes = byteArrayOf(0x3C, 0x6E, 0x7A, 0x62, 0x3E, 0xE9.toByte(), 0x3C, 0x2F, 0x6E, 0x7A, 0x62, 0x3E)
        val injected = injectNzbPassword(bytes.toLatin1Text(), "secret").toLatin1Bytes()
        assertTrue(injected.toList().contains(0xE9.toByte()))
        assertEquals(bytes.size + "<head><meta type=\"password\">secret</meta></head>".length, injected.size)
    }

    @Test
    fun rememberedPasswordsAreFoundByNzbOrByTitle() {
        val link = "https://a.test/getnzb/abc.nzb?r=aaaaaaaa1111"
        val keys = archivePasswordKeys(link, "Movie.2024.1080p.WEB-DL-GRP", config)
        assertEquals(2, keys.size)
        assertTrue(keys.none { "aaaaaaaa1111" in it || "Movie" in it })
        val remembered = withRememberedArchivePassword(emptyMap(), keys, "secret")
        // The same NZB under another title, and the same title from another indexer, both find it.
        assertEquals("secret", rememberedArchivePassword(remembered, archivePasswordKeys(link, "Other.Name", config)))
        assertEquals(
            "secret",
            rememberedArchivePassword(
                remembered,
                archivePasswordKeys("https://b.test/get/9", "movie 2024 1080p web dl grp", config),
            ),
        )
        assertNull(rememberedArchivePassword(remembered, archivePasswordKeys("https://b.test/get/9", "Other", config)))
    }

    @Test
    fun rememberingCapsTheMapEvictingTheOldest() {
        var passwords = emptyMap<String, String>()
        for (index in 0 until MAX_ARCHIVE_PASSWORD_ENTRIES + 10) {
            passwords = withRememberedArchivePassword(passwords, listOf("key-$index"), "pw-$index")
        }
        assertEquals(MAX_ARCHIVE_PASSWORD_ENTRIES, passwords.size)
        assertNull(passwords["key-9"])
        assertEquals("pw-10", passwords["key-10"])
        // Remembering again moves an entry to the newest end instead of duplicating it.
        passwords = withRememberedArchivePassword(passwords, listOf("key-10"), "new")
        assertEquals(MAX_ARCHIVE_PASSWORD_ENTRIES, passwords.size)
        assertEquals("new", passwords["key-10"])
        assertEquals("key-10", passwords.keys.last())
    }

    @Test
    fun titlesCompareWithoutCasePunctuationOrAccents() {
        assertEquals(
            normalizedReleaseTitle("Amélie.2001.1080p.BluRay-GRP"),
            normalizedReleaseTitle("amelie 2001 1080p bluray grp"),
        )
        assertNull(normalizedReleaseTitle("   "))
        assertNull(normalizedReleaseTitle(null))
    }

    @Test
    fun enginePasswordFailuresAreToldApart() {
        assertEquals(
            UsenetPasswordFailure.MISSING,
            usenetPasswordFailure("encrypted RAR needs a password, but the NZB has none"),
        )
        assertEquals(
            UsenetPasswordFailure.MISSING,
            usenetPasswordFailure("encrypted 7z needs a password, but the NZB has none"),
        )
        assertEquals(
            UsenetPasswordFailure.WRONG,
            usenetPasswordFailure("the NZB password does not open this RAR archive"),
        )
        assertEquals(
            UsenetPasswordFailure.WRONG,
            usenetPasswordFailure("the NZB password does not open this 7z archive"),
        )
        assertTrue(isUsenetPasswordFailure("encrypted RAR needs a password, but the NZB has none"))
        // An unsupported encryption method and a provider login are not password prompts.
        assertNull(usenetPasswordFailure("this RAR encryption method is not supported"))
        assertNull(usenetPasswordFailure("provider authentication failed"))
        assertNull(usenetPasswordFailure(null))
    }

    @Test
    fun theCacheScopeChangesWithThePassword() {
        val first = archivePasswordCacheScope("https://a.test/getnzb/abc.nzb", "one")
        assertEquals(first, archivePasswordCacheScope("https://a.test/getnzb/abc.nzb", "one"))
        assertFalse(first == archivePasswordCacheScope("https://a.test/getnzb/abc.nzb", "two"))
        assertTrue(first.startsWith("pw-"))
        assertFalse("one" in first)
    }

    @Test
    fun rememberedPasswordsNeverReachToStringAndAreValidated() {
        val withPassword = config.copy(archivePasswords = mapOf("key" to "secretpw"))
        assertFalse("secretpw" in withPassword.toString())
        withPassword.validate()
        assertFailsWith<IllegalArgumentException> {
            config.copy(archivePasswords = mapOf("key" to "x".repeat(MAX_ARCHIVE_PASSWORD_LENGTH + 1))).validate()
        }
        assertFailsWith<IllegalArgumentException> {
            config.copy(
                archivePasswords = (0..MAX_ARCHIVE_PASSWORD_ENTRIES).associate { "key-$it" to "pw" },
            ).validate()
        }
    }
}
