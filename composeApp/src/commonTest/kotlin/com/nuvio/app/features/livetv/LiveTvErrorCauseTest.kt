package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.AddonHttpException
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveTvErrorCauseTest {

    @Test
    fun httpStatusNamesTheCause() {
        assertEquals(
            LiveTvErrorCause.AuthRefused,
            liveTvErrorCause(AddonHttpException(403, "failed")),
        )
        assertEquals(
            LiveTvErrorCause.NotFound,
            liveTvErrorCause(AddonHttpException(404, "failed")),
        )
        assertEquals(
            LiveTvErrorCause.ServerError,
            liveTvErrorCause(AddonHttpException(502, "failed")),
        )
        assertEquals(
            LiveTvErrorCause.Http(429),
            liveTvErrorCause(AddonHttpException(429, "failed")),
        )
    }

    @Test
    fun networkFailuresNameTheCause() {
        assertEquals(
            LiveTvErrorCause.Timeout,
            liveTvErrorCause(RuntimeException("Socket timeout")),
        )
        assertEquals(
            LiveTvErrorCause.NoConnection,
            liveTvErrorCause(RuntimeException("Unable to resolve host")),
        )
        assertEquals(
            LiveTvErrorCause.Unknown,
            liveTvErrorCause(RuntimeException("boom")),
        )
    }
}
