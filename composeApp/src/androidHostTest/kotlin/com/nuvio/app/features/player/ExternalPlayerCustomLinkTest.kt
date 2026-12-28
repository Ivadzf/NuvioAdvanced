package com.nuvio.app.features.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExternalPlayerCustomLinkTest {
    @Test
    fun urlAndTitleAreReplacedUrlEncoded() {
        val link = expandExternalPlayerCustomLink(
            template = "myplayer://play?url={url}&title={title}",
            sourceUrl = "https://example.com/a b.mkv?token=1&x=2",
            title = "Cidade de Deus",
        )

        assertEquals(
            "myplayer://play?url=https%3A%2F%2Fexample.com%2Fa%20b.mkv%3Ftoken%3D1%26x%3D2" +
                "&title=Cidade%20de%20Deus",
            link,
        )
    }

    @Test
    fun invalidTemplatesReturnNullInsteadOfBreaking() {
        val url = "https://example.com/video.mkv"
        assertNull(expandExternalPlayerCustomLink(null, url, "Title"))
        assertNull(expandExternalPlayerCustomLink("", url, "Title"))
        assertNull(expandExternalPlayerCustomLink("myplayer://play?title={title}", url, "Title"))
        assertNull(expandExternalPlayerCustomLink("play?url={url}", url, "Title"))
        assertNull(expandExternalPlayerCustomLink("myplayer://play?url={url}", "", "Title"))
    }
}
