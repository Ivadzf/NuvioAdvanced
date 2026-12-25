package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvFdWatchTest {
    @Test
    fun `line reports count baseline delta and whole minutes`() {
        assertEquals(
            "fdCount=410 baseline=380 delta=30 elapsedMin=25",
            mpvFdWatchLine(fdCount = 410, baselineFdCount = 380, elapsedMs = 25 * 60_000L + 59_999L),
        )
    }

    @Test
    fun `flat or shrinking counts are not alarming`() {
        assertFalse(mpvFdWatchIsAlarming(fdCount = 380, baselineFdCount = 380))
        assertFalse(mpvFdWatchIsAlarming(fdCount = 300, baselineFdCount = 380))
        assertFalse(mpvFdWatchIsAlarming(fdCount = 380 + MPV_FD_WATCH_ALARM_DELTA - 1, baselineFdCount = 380))
    }

    @Test
    fun `growth at the alarm delta is alarming`() {
        assertTrue(mpvFdWatchIsAlarming(fdCount = 380 + MPV_FD_WATCH_ALARM_DELTA, baselineFdCount = 380))
        // The #2730 leak grew ~24 fds/s: one minute of it already crosses the alarm.
        assertTrue(mpvFdWatchIsAlarming(fdCount = 380 + 24 * 60, baselineFdCount = 380))
    }
}
