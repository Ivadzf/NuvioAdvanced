package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerSleepTimerTest {
    @Test
    fun minuteOptionsAreTheOfferedOnes() {
        assertEquals(listOf(15, 30, 45, 60), PlayerSleepTimerMinuteOptions)
    }

    @Test
    fun endOfItemFiresOnlyForTheArmedTitleAtItsEnd() {
        val key = sleepTimerItemKey("tt1:2:5", "tt1", 2, 5)
        assertTrue(
            shouldFireSleepTimerAtEnd(
                endOfItemArmed = true,
                armedItemKey = key,
                currentItemKey = key,
                isEnded = true,
                isLiveTvPlayback = false,
            ),
        )
        // Outro episodio (troca manual) nao dispara.
        assertFalse(
            shouldFireSleepTimerAtEnd(
                endOfItemArmed = true,
                armedItemKey = key,
                currentItemKey = sleepTimerItemKey("tt1:2:6", "tt1", 2, 6),
                isEnded = true,
                isLiveTvPlayback = false,
            ),
        )
        // Antes do fim nao dispara.
        assertFalse(
            shouldFireSleepTimerAtEnd(
                endOfItemArmed = true,
                armedItemKey = key,
                currentItemKey = key,
                isEnded = false,
                isLiveTvPlayback = false,
            ),
        )
        // TV ao vivo nao tem fim de titulo.
        assertFalse(
            shouldFireSleepTimerAtEnd(
                endOfItemArmed = true,
                armedItemKey = key,
                currentItemKey = key,
                isEnded = true,
                isLiveTvPlayback = true,
            ),
        )
        // Sem armar nao dispara.
        assertFalse(
            shouldFireSleepTimerAtEnd(
                endOfItemArmed = false,
                armedItemKey = null,
                currentItemKey = key,
                isEnded = true,
                isLiveTvPlayback = false,
            ),
        )
    }
}
