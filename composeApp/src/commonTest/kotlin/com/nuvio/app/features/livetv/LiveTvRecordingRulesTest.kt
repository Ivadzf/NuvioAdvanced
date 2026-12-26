package com.nuvio.app.features.livetv

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvRecordingRulesTest {

    // 2026-12-28 e segunda-feira; 12:00 UTC.
    private val mondayNoonUtc = 1_798_459_200_000L
    private val hour = 3_600_000L

    private fun channel(id: String, name: String) = LiveTvChannel(
        id = id,
        name = name,
        streamUrl = "https://cdn.example/$id.ts",
    )

    private fun program(
        title: String,
        start: Long,
        description: String? = null,
    ) = LiveTvEpgProgram(
        title = title,
        startMillis = start,
        endMillis = start + hour,
        description = description,
    )

    @Test
    fun weekdayIsIsoInGivenZone() {
        assertEquals(1, liveTvIsoWeekday(mondayNoonUtc, TimeZone.UTC))
        assertEquals(2, liveTvIsoWeekday(mondayNoonUtc + 24 * hour, TimeZone.UTC))
        assertEquals(7, liveTvIsoWeekday(mondayNoonUtc - 24 * hour, TimeZone.UTC))
    }

    @Test
    fun titleMatchExactAndContainsNormalized() {
        val contains = LiveTvRecordingRule(
            id = "r1",
            programTitle = "jornal nacional",
            match = LiveTvRecordingRuleMatch.Contains,
        )
        assertTrue(liveTvRecordingTitleMatches(contains, "Jornal Nacional: Edição"))
        val exact = contains.copy(match = LiveTvRecordingRuleMatch.Exact)
        assertFalse(liveTvRecordingTitleMatches(exact, "Jornal Nacional: Edição"))
        assertTrue(liveTvRecordingTitleMatches(exact, "Jornal Nacional"))
    }

    @Test
    fun onlyNewNeedsExplicitMarker() {
        assertTrue(
            liveTvProgramIsMarkedNew(
                program("Serie X", mondayNoonUtc, description = "Episódio novo da temporada"),
            ),
        )
        assertFalse(liveTvProgramIsMarkedNew(program("Serie X", mondayNoonUtc)))
        assertFalse(
            liveTvProgramIsMarkedNew(
                program("Serie X (reprise)", mondayNoonUtc, description = "estreia"),
            ),
        )
    }

    @Test
    fun occurrencesRespectChannelDaysPaddingAndCap() {
        val globo = channel("xtream:1", "Globo")
        val band = channel("xtream:2", "Band")
        val epg = mapOf(
            globo.id to listOf(
                program("Novela", mondayNoonUtc),
                program("Novela", mondayNoonUtc + 24 * hour),
            ),
            band.id to listOf(program("Novela", mondayNoonUtc)),
        )
        val rule = LiveTvRecordingRule(
            id = "r2",
            programTitle = "Novela",
            channelKeys = liveTvChannelOrganizerKeys(globo),
            channelName = "Globo",
            weekdays = setOf(1),
            startEarlyMinutes = 5,
            endLateMinutes = 10,
        )
        val occurrences = liveTvRecordingOccurrences(
            rule, listOf(globo, band), epg, TimeZone.UTC,
        )
        assertEquals(1, occurrences.size)
        assertEquals(mondayNoonUtc - 5 * 60_000L, occurrences.single().recordStartMillis)
        assertEquals(
            mondayNoonUtc + hour + 10 * 60_000L,
            occurrences.single().recordUntilMillis,
        )
        // Teto atingido: nenhuma ocorrencia nova.
        val exhausted = rule.copy(maxRecordings = 2, recordedCount = 2)
        assertTrue(
            liveTvRecordingOccurrences(exhausted, listOf(globo, band), epg, TimeZone.UTC)
                .isEmpty(),
        )
        // Regra desligada idem.
        assertTrue(
            liveTvRecordingOccurrences(
                rule.copy(isEnabled = false), listOf(globo, band), epg, TimeZone.UTC,
            ).isEmpty(),
        )
    }

    @Test
    fun anyChannelDedupesSameProgramSameTime() {
        val globo = channel("xtream:1", "Globo")
        val band = channel("xtream:2", "Band")
        val epg = mapOf(
            globo.id to listOf(program("Futebol", mondayNoonUtc)),
            band.id to listOf(
                program("Futebol", mondayNoonUtc),
                program("Futebol", mondayNoonUtc + 3 * hour),
            ),
        )
        val rule = LiveTvRecordingRule(id = "r3", programTitle = "Futebol")
        val occurrences = liveTvRecordingOccurrences(
            rule, listOf(globo, band), epg, TimeZone.UTC,
        )
        assertEquals(2, occurrences.size)
        assertEquals(mondayNoonUtc, occurrences[0].program.startMillis)
        assertEquals(mondayNoonUtc + 3 * hour, occurrences[1].program.startMillis)
    }

    @Test
    fun nextOccurrenceSkipsFiredAndPast() {
        val globo = channel("xtream:1", "Globo")
        val epg = mapOf(
            globo.id to listOf(
                program("Novela", mondayNoonUtc - 2 * hour),
                program("Novela", mondayNoonUtc + hour),
            ),
        )
        val rule = LiveTvRecordingRule(
            id = "r4",
            programTitle = "Novela",
            channelKeys = liveTvChannelOrganizerKeys(globo),
        )
        val next = liveTvNextRecordingOccurrence(
            rule = rule,
            channels = listOf(globo),
            epgPrograms = epg,
            firedKeys = emptySet(),
            nowMillis = mondayNoonUtc,
            timeZone = TimeZone.UTC,
        )
        assertEquals(mondayNoonUtc + hour, next?.program?.startMillis)
        val fired = setOf(next!!.key(anyChannel = false))
        assertEquals(
            null,
            liveTvNextRecordingOccurrence(
                rule, listOf(globo), epg, fired, mondayNoonUtc, TimeZone.UTC,
            ),
        )
    }

    @Test
    fun rulesBlobRoundTrip() {
        val rule = LiveTvRecordingRule(
            id = "r5",
            programTitle = "Jornal | Nacional",
            match = LiveTvRecordingRuleMatch.Exact,
            channelKeys = setOf("xtream:1", "url:abc"),
            channelName = "Globo",
            weekdays = setOf(1, 3, 5),
            startEarlyMinutes = 2,
            endLateMinutes = 15,
            onlyNewEpisodes = true,
            maxRecordings = 10,
            recordedCount = 3,
            isEnabled = false,
            createdAtMillis = mondayNoonUtc,
        )
        val notices = listOf(
            LiveTvRecordingRuleNoticeEntry(
                code = LiveTvRecordingRuleNotice.MISSED_WINDOW,
                programTitle = "Jornal",
                channelName = "Globo",
                atMillis = mondayNoonUtc,
            ),
        )
        val decoded = decodeLiveTvRecordingRules(
            encodeLiveTvRecordingRules(listOf(rule), setOf("r5|xtream:1|123"), notices),
        )
        assertEquals(listOf(rule), decoded.rules)
        assertEquals(setOf("r5|xtream:1|123"), decoded.firedKeys)
        assertEquals(notices, decoded.notices)
        assertEquals(
            LiveTvRecordingRulesBlob(),
            decodeLiveTvRecordingRules("lixo"),
        )
    }
}
