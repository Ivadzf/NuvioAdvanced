package com.nuvio.app.features.trailer

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardTrailerPreviewTest {

    private fun canStart(
        enabled: Boolean = true,
        onWifi: Boolean = true,
        trailerModeInApp: Boolean = true,
        heroTrailerSupported: Boolean = true,
        miniPlayerActive: Boolean = false,
    ): Boolean = cardPreviewCanStart(
        enabled = enabled,
        onWifi = onWifi,
        trailerModeInApp = trailerModeInApp,
        heroTrailerSupported = heroTrailerSupported,
        miniPlayerActive = miniPlayerActive,
    )

    @Test
    fun startsOnWifiWhenEnabled() {
        assertTrue(canStart())
    }

    @Test
    fun neverStartsOnMobileData() {
        assertFalse(canStart(onWifi = false))
    }

    @Test
    fun neverStartsWhenTurnedOffForTheProfile() {
        assertFalse(canStart(enabled = false))
    }

    @Test
    fun neverStartsWithoutInAppTrailerPlayback() {
        assertFalse(canStart(trailerModeInApp = false))
        assertFalse(canStart(heroTrailerSupported = false))
    }

    @Test
    fun neverStartsOverTheMiniPlayer() {
        assertFalse(canStart(miniPlayerActive = true))
    }

    @Test
    fun onlyOnePreviewIsClaimedAtATime() {
        CardPreviewCoordinator.claim("movie:1")
        CardPreviewCoordinator.claim("movie:2")
        assertTrue(CardPreviewCoordinator.activeKey.value == "movie:2")
        // Releasing a stale claim must not clear the current preview.
        CardPreviewCoordinator.release("movie:1")
        assertTrue(CardPreviewCoordinator.activeKey.value == "movie:2")
        CardPreviewCoordinator.release("movie:2")
        assertTrue(CardPreviewCoordinator.activeKey.value == null)
    }

    @Test
    fun menuRequestIsConsumedOnceByTheMatchingCard() {
        CardPreviewCoordinator.requestPreview("movie:1")
        // A duplicate card of another title must not steal the request,
        // and the matching card consumes it exactly once.
        assertFalse(CardPreviewCoordinator.consumeRequest("movie:2"))
        assertTrue(CardPreviewCoordinator.consumeRequest("movie:1"))
        assertFalse(CardPreviewCoordinator.consumeRequest("movie:1"))
        assertTrue(CardPreviewCoordinator.requestedKey.value == null)
    }
}
