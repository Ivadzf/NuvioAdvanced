package com.nuvio.app.features.livetv

import com.nuvio.app.features.player.liveZapOrder
import com.nuvio.app.features.player.liveZapTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvProgramSearchTest {
    private val now = 1_000_000_000_000L
    private val hour = 60L * 60L * 1000L

    private fun channel(id: String, name: String, group: String? = null) =
        LiveTvChannel(id = id, name = name, streamUrl = "http://a/$id", group = group)

    private fun program(title: String, startOffsetHours: Long, durationHours: Long = 1) =
        LiveTvEpgProgram(
            title = title,
            startMillis = now + startOffsetHours * hour,
            endMillis = now + (startOffsetHours + durationHours) * hour,
        )

    private fun index(): LiveTvProgramSearchIndex {
        val globo = channel("1", "Globo RJ")
        val sbt = channel("2", "SBT")
        val semGrade = channel("3", "Sem Grade")
        return LiveTvProgramSearchIndex.build(
            channels = listOf(globo, sbt, semGrade),
            epgPrograms = mapOf(
                "1" to listOf(
                    program("Jornal Nacional", -1, 2),
                    program("Futebol: Flamengo x Vasco", 3),
                    program("Jornal da Globo", 26),
                ),
                "2" to listOf(
                    program("Jornal do SBT", 1),
                    program("Programa Antigo", -5),
                ),
            ),
            nowMillis = now,
        )
    }

    @Test
    fun findsCurrentAndFutureShowingsButNotPastOnes() {
        val results = index().search("jornal", now)
        assertEquals(
            listOf("Jornal Nacional", "Jornal do SBT", "Jornal da Globo"),
            results.map { it.program.title },
        )
        assertTrue(index().search("antigo", now).isEmpty())
    }

    @Test
    fun accentAndTypoTolerant() {
        assertEquals(1, index().search("futeból", now).size)
        assertEquals(1, index().search("futbol", now).size)
        assertEquals(1, index().search("flamngo", now).size)
        assertEquals(1, index().search("jornal nacionl", now).size)
    }

    @Test
    fun allQueryTokensMustMatch() {
        assertTrue(index().search("jornal flamengo", now).isEmpty())
        assertEquals(1, index().search("flamengo vasco", now).size)
    }

    @Test
    fun shortQueryAndLimit() {
        assertTrue(index().search("j", now).isEmpty())
        assertEquals(2, index().search("jornal", now, limit = 2).size)
    }

    @Test
    fun reminderRoundTripAndTrigger() {
        val reminder = LiveTvProgramReminder(
            channelId = "canal|1",
            channelName = "Globo\nRJ",
            programTitle = "Futebol: A \\ B",
            startMillis = now + 2 * hour,
            endMillis = now + 4 * hour,
        )
        val decoded = decodeLiveTvReminders(encodeLiveTvReminders(listOf(reminder)))
        assertEquals(listOf(reminder), decoded)
        assertEquals(now + 2 * hour - LIVE_TV_REMINDER_LEAD_MILLIS, reminder.triggerMillis(now))
        // Faltando menos de 5 min, dispara quase ja, nunca no passado.
        assertEquals(now + 1_000L, reminder.copy(startMillis = now + 60_000L).triggerMillis(now))
    }

    @Test
    fun zapFollowsCapturedOrderAndWraps() {
        val channels = listOf(
            channel("1", "Band", "Aberta"),
            channel("2", "Globo", "Aberta"),
            channel("3", "SBT", "Aberta"),
            channel("4", "ESPN", "Esporte"),
        )
        val order = liveZapOrder(channels, "2", listOf("3", "2", "1"))
        assertEquals(listOf("3", "2", "1"), order.map { it.id })
        assertEquals("1", liveZapTarget(order, "2", 1)?.id)
        assertEquals("3", liveZapTarget(order, "2", -1)?.id)
        assertEquals("3", liveZapTarget(order, "1", 1)?.id)
    }

    @Test
    fun zapFallsBackToGroupSortedByName() {
        val channels = listOf(
            channel("1", "SBT", "Aberta"),
            channel("2", "Band", "Aberta"),
            channel("3", "ESPN", "Esporte"),
        )
        val order = liveZapOrder(channels, "1", emptyList())
        assertEquals(listOf("2", "1"), order.map { it.id })
        assertNull(liveZapTarget(listOf(channels[0]), "1", 1))
    }
}
