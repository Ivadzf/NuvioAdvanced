package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserStreamFiltersTest {
    @Test
    fun `words pattern needs every word ignoring case`() {
        val matcher = UserPatternMatcher.compile("1080p Dublado")!!
        assertTrue(matcher.matches("filme 1080p dual dublado"))
        assertFalse(matcher.matches("filme 1080p legendado"))
    }

    @Test
    fun `slash pattern is regex ignoring case`() {
        val matcher = UserPatternMatcher.compile("/1080p|2160p/")!!
        assertTrue(matcher.matches("filme 2160P hdr"))
        assertFalse(matcher.matches("filme 720p"))
    }

    @Test
    fun `invalid regex falls back to plain words`() {
        assertTrue(isInvalidUserRegexPattern("/1080p[/"))
        val matcher = UserPatternMatcher.compile("/1080p[/")!!
        assertTrue(matcher.matches("filme 1080p hdr"))
        assertFalse(matcher.matches("filme 720p"))
    }

    @Test
    fun `blank pattern compiles to null`() {
        assertNull(UserPatternMatcher.compile("  "))
        assertNull(UserPatternMatcher.compile("//"))
    }

    @Test
    fun `normalized drops blanks dedupes and fixes color`() {
        val filters = UserStreamFilters(
            quickFilters = listOf(
                UserQuickFilter(id = "a", name = " 4K ", pattern = " 2160p "),
                UserQuickFilter(id = "a", name = "dup", pattern = "1080p"),
                UserQuickFilter(id = "b", name = "", pattern = "720p"),
            ),
            badges = listOf(
                UserStreamBadge(id = "x", name = "PT", pattern = "dublado", colorHex = "46a758"),
                UserStreamBadge(id = "y", name = "Bad", pattern = "x", colorHex = "nope"),
            ),
        ).normalized()
        assertEquals(listOf("a"), filters.quickFilters.map { it.id })
        assertEquals("4K", filters.quickFilters.single().name)
        assertEquals("#46A758", filters.badges[0].colorHex)
        assertEquals(USER_STREAM_BADGE_DEFAULT_COLOR, filters.badges[1].colorHex)
    }

    @Test
    fun `user badges compile alongside imported packs`() {
        val rules = StreamBadgeRules(
            userBadges = listOf(
                UserStreamBadge(id = "u1", name = "Dublado", pattern = "dublado", colorHex = "#FFC53D"),
            ),
        )
        val compiled = StreamBadgeMatcher.compile(rules)
        assertEquals(1, compiled.size)
        assertEquals("Dublado", compiled.single().name)
        assertEquals(USER_BADGE_LABEL_STYLE, compiled.single().badge.tagStyle)
        assertEquals("#FFC53D", compiled.single().badge.tagColor)
        assertEquals("#000000", compiled.single().badge.textColor)
        assertTrue(compiled.single().regex.containsMatchIn("Filme DUBLADO 1080p"))
        assertFalse(compiled.single().regex.containsMatchIn("Filme Legendado"))
    }

    @Test
    fun `stream matches quick filter pattern over search fields`() {
        val stream = StreamItem(
            name = "King Cine 1080p Dublado",
            addonName = "Addon",
            addonId = "addon",
        )
        assertTrue(stream.matchesUserPattern("1080p dublado"))
        assertTrue(stream.matchesUserPattern("/1080p|2160p/"))
        assertFalse(stream.matchesUserPattern("2160p"))
    }
}
