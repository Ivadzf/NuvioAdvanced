package com.nuvio.app.features.player

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerDlnaTest {

    private val description = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <URLBase>http://192.168.0.20:7676/</URLBase>
          <device>
            <friendlyName>Sala &amp; TV</friendlyName>
            <manufacturer>Samsung</manufacturer>
            <modelName>UE55</modelName>
            <UDN>uuid:tv-1</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                <controlURL>/rc/control</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>avt/control</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun descriptionParsesNameAndControlUrls() {
        val device = parseDlnaDescription("http://192.168.0.20:7676/desc.xml", description)
        assertNotNull(device)
        assertEquals("Sala & TV", device.name)
        assertEquals("UE55", device.model)
        assertEquals("uuid:tv-1", device.udn)
        assertEquals("http://192.168.0.20:7676/avt/control", device.avTransportControlUrl)
        assertEquals("http://192.168.0.20:7676/rc/control", device.renderingControlUrl)
    }

    @Test
    fun descriptionWithoutAvTransportIsNotARenderer() {
        val xml = description.replace("AVTransport", "ContentDirectory")
        assertNull(parseDlnaDescription("http://192.168.0.20/desc.xml", xml))
    }

    @Test
    fun timeFormattingRoundTrips() {
        assertEquals("1:02:03", dlnaHms(3_723_000L))
        assertEquals(3_723_000L, dlnaParseTimeMs("1:02:03"))
        assertEquals(0L, dlnaParseTimeMs("NOT_IMPLEMENTED"))
        assertEquals(0L, dlnaParseTimeMs(null))
    }

    @Test
    fun didlEscapesUrlAndTitle() {
        val didl = dlnaDidl("https://cdn.example.com/a?x=1&y=2", "Filme <Teste>", "video/mp4")
        assertTrue(didl.contains("x=1&amp;y=2"))
        assertTrue(didl.contains("Filme &lt;Teste&gt;"))
        assertTrue(didl.contains("http-get:*:video/mp4:*"))
    }

    @Test
    fun mimeFallsBackByExtension() {
        assertEquals("application/vnd.apple.mpegurl", dlnaMimeType("https://x/live.m3u8", null))
        assertEquals("video/x-matroska", dlnaMimeType("https://x/movie.mkv", " "))
        assertEquals("video/mp4", dlnaMimeType("https://x/movie", null))
        assertEquals("video/webm", dlnaMimeType("https://x/movie.mkv", "video/webm"))
    }
}
