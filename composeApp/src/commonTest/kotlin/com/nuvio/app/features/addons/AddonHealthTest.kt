package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddonHealthTest {
    private fun facet(
        kind: AddonHealthKind,
        outcome: AddonHealthOutcome,
        key: String = "",
        httpCode: Int? = null,
        checkedAtMs: Long = 1_000L,
    ) = AddonHealthFacet(
        kind = kind,
        key = key,
        outcome = outcome,
        httpCode = httpCode,
        checkedAtMs = checkedAtMs,
    )

    @Test
    fun backoffGrowsAndCapsAtOneHour() {
        assertEquals(2L * 60_000L, addonHealthBackoffMs(1))
        assertEquals(5L * 60_000L, addonHealthBackoffMs(2))
        assertEquals(15L * 60_000L, addonHealthBackoffMs(3))
        assertEquals(30L * 60_000L, addonHealthBackoffMs(4))
        assertEquals(60L * 60_000L, addonHealthBackoffMs(5))
        assertEquals(60L * 60_000L, addonHealthBackoffMs(50))
    }

    @Test
    fun overallStatusPicksWorstFacet() {
        val manifestDown = AddonHealthState(
            manifestUrl = "https://a.example/manifest.json",
            facets = listOf(
                facet(AddonHealthKind.STREAM, AddonHealthOutcome.OK),
                facet(AddonHealthKind.CATALOG, AddonHealthOutcome.HTTP_ERROR, key = "tv/x", httpCode = 404),
                facet(AddonHealthKind.MANIFEST, AddonHealthOutcome.HTTP_ERROR, httpCode = 504),
            ),
        )
        assertEquals(AddonHealthStatus.MANIFEST_ERROR, manifestDown.overallStatus())

        val catalogDown = manifestDown.copy(
            facets = manifestDown.facets.filterNot { it.kind == AddonHealthKind.MANIFEST } +
                facet(AddonHealthKind.MANIFEST, AddonHealthOutcome.OK),
        )
        assertEquals(AddonHealthStatus.CATALOG_ERROR, catalogDown.overallStatus())
        assertEquals(404, catalogDown.primaryFacet()?.httpCode)

        val noStream = AddonHealthState(
            manifestUrl = "https://a.example/manifest.json",
            facets = listOf(
                facet(AddonHealthKind.MANIFEST, AddonHealthOutcome.OK),
                facet(AddonHealthKind.STREAM, AddonHealthOutcome.NO_STREAM),
            ),
        )
        assertEquals(AddonHealthStatus.NO_STREAM, noStream.overallStatus())

        val slow = AddonHealthState(
            manifestUrl = "https://a.example/manifest.json",
            facets = listOf(facet(AddonHealthKind.CATALOG, AddonHealthOutcome.SLOW, key = "movie/x")),
        )
        assertEquals(AddonHealthStatus.SLOW, slow.overallStatus())

        assertEquals(
            AddonHealthStatus.UNKNOWN,
            AddonHealthState(manifestUrl = "https://a.example/manifest.json").overallStatus(),
        )
    }

    @Test
    fun withFacetReplacesSameKindAndKeyOnly() {
        val state = AddonHealthState(
            manifestUrl = "https://a.example/manifest.json",
            facets = listOf(
                facet(AddonHealthKind.CATALOG, AddonHealthOutcome.HTTP_ERROR, key = "tv/x", httpCode = 404),
                facet(AddonHealthKind.CATALOG, AddonHealthOutcome.OK, key = "movie/y"),
            ),
        ).withFacet(facet(AddonHealthKind.CATALOG, AddonHealthOutcome.OK, key = "tv/x"))

        assertEquals(2, state.facets.size)
        assertEquals(AddonHealthStatus.OK, state.overallStatus())
    }

    @Test
    fun httpCodeComesFromTypedExceptionOrLocalizedMessage() {
        assertEquals(504, addonHealthHttpCode(AddonHttpException(504, "whatever")))
        assertEquals(404, addonHealthHttpCode(IllegalStateException("Request failed with HTTP 404")))
        assertNull(addonHealthHttpCode(IllegalStateException("sem codigo")))
    }

    @Test
    fun failureOutcomeClassifiesHttpInvalidAndUnreachable() {
        assertEquals(
            AddonHealthOutcome.HTTP_ERROR,
            addonHealthFailureOutcome(AddonHttpException(500, "x"), 500),
        )
        assertEquals(
            AddonHealthOutcome.INVALID,
            addonHealthFailureOutcome(IllegalArgumentException("missing field"), null),
        )
        assertEquals(
            AddonHealthOutcome.UNREACHABLE,
            addonHealthFailureOutcome(RuntimeException("timeout"), null),
        )
    }

    @Test
    fun catalogFailureBacksOffUntilWindowOrManualClear() {
        val manifestUrl = "https://health-test-${hashCode()}.example/manifest.json"
        var now = 1_000_000L
        val previousNowProvider = AddonHealthRepository.nowProvider
        AddonHealthRepository.nowProvider = { now }
        try {
            val key = addonHealthCatalogKey("tv", "meufutebol_channels")
            AddonHealthRepository.recordFailure(
                manifestUrl = manifestUrl,
                kind = AddonHealthKind.CATALOG,
                key = key,
                error = AddonHttpException(404, "Request failed with HTTP 404"),
                detail = "Meu Futebol",
            )
            assertFalse(
                AddonHealthRepository.shouldAttempt(manifestUrl, AddonHealthKind.CATALOG, key),
            )
            // Stream nunca e barrado; outro catalogo tambem nao.
            assertTrue(
                AddonHealthRepository.shouldAttempt(manifestUrl, AddonHealthKind.STREAM),
            )
            assertTrue(
                AddonHealthRepository.shouldAttempt(
                    manifestUrl,
                    AddonHealthKind.CATALOG,
                    addonHealthCatalogKey("movie", "top"),
                ),
            )

            // Segunda falha seguida alonga a janela.
            now += addonHealthBackoffMs(1)
            assertTrue(
                AddonHealthRepository.shouldAttempt(manifestUrl, AddonHealthKind.CATALOG, key),
            )
            AddonHealthRepository.recordFailure(
                manifestUrl = manifestUrl,
                kind = AddonHealthKind.CATALOG,
                key = key,
                error = AddonHttpException(404, "Request failed with HTTP 404"),
                detail = "Meu Futebol",
            )
            val facet = AddonHealthRepository.stateFor(manifestUrl)
                ?.facet(AddonHealthKind.CATALOG, key)
            assertEquals(2, facet?.consecutiveFailures)
            assertEquals(now + addonHealthBackoffMs(2), facet?.nextRetryAtMs)

            // Acao manual zera a janela sem apagar o historico.
            AddonHealthRepository.clearBackoff(manifestUrl)
            assertTrue(
                AddonHealthRepository.shouldAttempt(manifestUrl, AddonHealthKind.CATALOG, key),
            )
            assertEquals(
                AddonHealthStatus.CATALOG_ERROR,
                AddonHealthRepository.stateFor(manifestUrl)?.overallStatus(),
            )

            // Sucesso limpa o erro.
            AddonHealthRepository.recordSuccess(
                manifestUrl = manifestUrl,
                kind = AddonHealthKind.CATALOG,
                key = key,
                responseMs = 120L,
            )
            assertEquals(
                AddonHealthStatus.OK,
                AddonHealthRepository.stateFor(manifestUrl)?.overallStatus(),
            )
        } finally {
            AddonHealthRepository.nowProvider = previousNowProvider
            AddonHealthRepository.remove(manifestUrl)
        }
    }

    @Test
    fun slowSuccessIsMarkedSlow() {
        val manifestUrl = "https://health-slow-${hashCode()}.example/manifest.json"
        try {
            AddonHealthRepository.recordSuccess(
                manifestUrl = manifestUrl,
                kind = AddonHealthKind.MANIFEST,
                responseMs = ADDON_HEALTH_SLOW_MS + 1L,
            )
            assertEquals(
                AddonHealthStatus.SLOW,
                AddonHealthRepository.stateFor(manifestUrl)?.overallStatus(),
            )
        } finally {
            AddonHealthRepository.remove(manifestUrl)
        }
    }
}
