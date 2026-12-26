package com.nuvio.app.core.logging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InAppLogRedactionTest {

    @Test
    fun xtreamCredentialsAndQueryNeverSurvive() {
        val line = InAppLogger.redact(
            "GET http://painel.exemplo.com:8080/live/usuarioSecreto/senhaSecreta/123.ts?token=abc123",
        )
        assertFalse(line.contains("usuarioSecreto"), line)
        assertFalse(line.contains("senhaSecreta"), line)
        assertFalse(line.contains("abc123"), line)
        assertTrue(line.contains("painel.exemplo.com:8080"), line)
    }

    @Test
    fun ipAndIpHostAreMasked() {
        val line = InAppLogger.redact(
            "manifest https://109-111-47-75.sslip.io/manifest.json host 192.168.0.10",
        )
        assertFalse(line.contains("109-111-47-75"), line)
        assertFalse(line.contains("192.168.0.10"), line)
        assertTrue(line.contains("/manifest.json"), line)
    }

    @Test
    fun keysTokensMacAndEmailAreMasked() {
        val line = InAppLogger.redact(
            "api_key=chaveTMDB123 Authorization: Bearer tokenSecreto " +
                "mac=AA:BB:CC:DD:EE:FF conta pessoa@exemplo.com " +
                "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.assinaturaSecreta",
        )
        assertFalse(line.contains("chaveTMDB123"), line)
        assertFalse(line.contains("tokenSecreto"), line)
        assertFalse(line.contains("AA:BB:CC:DD:EE:FF"), line)
        assertFalse(line.contains("pessoa@exemplo.com"), line)
        assertFalse(line.contains("assinaturaSecreta"), line)
    }

    @Test
    fun addonUrlKeepsHostAndPathWithoutQuery() {
        val url = InAppLogger.redactUrl(
            "https://addon.exemplo.com/stream/movie/tt123.json?apikey=segredo",
        )
        assertTrue(url.contains("addon.exemplo.com/stream/movie/tt123.json"), url)
        assertFalse(url.contains("segredo"), url)
    }

    @Test
    fun userinfoIsRemoved() {
        val url = InAppLogger.redactUrl("https://usuario:senha@addon.exemplo.com/manifest.json")
        assertFalse(url.contains("usuario"), url)
        assertFalse(url.contains("senha"), url)
    }

    // Exemplos sinteticos equivalentes aos do log real: config de addon
    // embutida no caminho nao pode sobreviver, host e endpoint ficam.
    @Test
    fun addonConfigSegmentBeforeManifestIsRedacted() {
        val line = InAppLogger.redact(
            "refresh success name=TMDB url=https://tmdb.elfhosted.com/" +
                "eyJ0bWRiQXBpS2V5IjoiY2hhdmVTaW50ZXRpY2ExMjM0NTY3ODkwIn0%3D/manifest.json",
        )
        assertFalse(line.contains("eyJ0bWRiQXBpS2V5"), line)
        assertFalse(line.contains("Y2hhdmVTaW50ZXRpY2E"), line)
        assertTrue(line.contains("tmdb.elfhosted.com/<redacted>/manifest.json"), line)
        assertTrue(line.contains("name=TMDB"), line)
    }

    @Test
    fun base64UrlConfigAndShortCodePathAreRedacted() {
        val subtitles = InAppLogger.redactUrl(
            "https://opensubtitlesv3-pro.exemplo.com/" +
                "QWxhZGRpbjpvcGVuIHNlc2FtZQ1234567890abcdEF/manifest.json",
        )
        assertFalse(subtitles.contains("QWxhZGRpbjpvcGVu"), subtitles)
        assertTrue(
            subtitles.contains("opensubtitlesv3-pro.exemplo.com/<redacted>/manifest.json"),
            subtitles,
        )

        val shortCode = InAppLogger.redactUrl(
            "https://addon.fastcine.exemplo.cc/c/Ab3dEf7h/manifest.json",
        )
        assertFalse(shortCode.contains("Ab3dEf7h"), shortCode)
        assertTrue(shortCode.contains("/c/<redacted>/manifest.json"), shortCode)

        val shortCodeStream = InAppLogger.redactUrl(
            "https://addon.exemplo.cc/c/Ab3dEf7h/stream/movie/tt0111161.json",
        )
        assertFalse(shortCodeStream.contains("Ab3dEf7h"), shortCodeStream)
        assertTrue(
            shortCodeStream.contains("/c/<redacted>/stream/movie/tt0111161.json"),
            shortCodeStream,
        )
    }

    @Test
    fun configBeforeStreamResourceIsRedactedButReadablePathStays() {
        val configured = InAppLogger.redactUrl(
            "https://addon.exemplo.com/eyJjb25maWciOiJzZWdyZWRvMTIzNDU2Nzg5MCJ9" +
                "/stream/movie/tt0111161.json",
        )
        assertFalse(configured.contains("eyJjb25maWci"), configured)
        assertTrue(configured.contains("/<redacted>/stream/movie/tt0111161.json"), configured)

        val readable = InAppLogger.redactUrl(
            "https://addon.exemplo.com/catalog/movie/top/genre=Action.json",
        )
        assertTrue(readable.contains("/catalog/movie/top/genre=Action.json"), readable)

        val benign = InAppLogger.redactUrl("https://addon.exemplo.com/stremio/manifest.json")
        assertTrue(benign.contains("/stremio/manifest.json"), benign)
    }

    @Test
    fun bareHostConfigUserinfoAndQueryAreRedacted() {
        val bare = InAppLogger.redact(
            "manifest tmdb.elfhosted.com/eyJzZWdyZWRvIjoiYWJjMTIzNDU2Nzg5MCJ9/manifest.json",
        )
        assertFalse(bare.contains("eyJzZWdyZWRv"), bare)
        assertTrue(bare.contains("tmdb.elfhosted.com/<redacted>/manifest.json"), bare)

        val rtsp = InAppLogger.redact("rtsp://usuario:senha@camera.exemplo.com/live/canal1")
        assertFalse(rtsp.contains("usuario"), rtsp)
        assertFalse(rtsp.contains("senha"), rtsp)
        assertTrue(rtsp.contains("camera.exemplo.com"), rtsp)

        val query = InAppLogger.redactUrl(
            "https://addon.exemplo.com/manifest.json?config=segredo123&token=abc",
        )
        assertFalse(query.contains("segredo123"), query)
        assertTrue(query.endsWith("/manifest.json"), query)

        val pair = InAppLogger.redact("config=abc123segredo outro=valor")
        assertFalse(pair.contains("abc123segredo"), pair)
    }

    @Test
    fun xtreamSeriesSslipIpv6AndStandaloneBlobAreRedacted() {
        val xtream = InAppLogger.redact(
            "http://painel.exemplo.com/series/usuarioX/senhaY/42.mp4",
        )
        assertFalse(xtream.contains("usuarioX"), xtream)
        assertFalse(xtream.contains("senhaY"), xtream)

        val sslip = InAppLogger.redact("109-111-47-75.sslip.io/manifest.json")
        assertFalse(sslip.contains("109-111-47-75"), sslip)
        assertTrue(sslip.contains("/manifest.json"), sslip)

        val ipv6 = InAppLogger.redact("GET https://[2001:db8::1]:8080/manifest.json")
        assertFalse(ipv6.contains("2001"), ipv6)
        assertTrue(ipv6.contains("/manifest.json"), ipv6)

        val blob = InAppLogger.redact(
            "config solta aB3dEf7hIjKlMnOpQrStUvWxYz0123456789AbCdEfGhIjKl fim",
        )
        assertFalse(blob.contains("aB3dEf7hIjKl"), blob)
    }

    // Chave de debrid no meio do caminho do link do addon (padrao da
    // PR #558 do Enhanced): nao e config base64 nem query, e mesmo
    // curta nao pode sobreviver; host e resto do caminho ficam.
    @Test
    fun debridKeyInMiddleOfAddonPathIsRedacted() {
        val key = "MADEUPKEY1234"

        val beforeManifest = InAppLogger.redactUrl(
            "https://addon.exemplo.com/sort=quality|torbox=$key/manifest.json",
        )
        assertFalse(beforeManifest.contains(key), beforeManifest)
        assertTrue(beforeManifest.contains("addon.exemplo.com"), beforeManifest)
        assertTrue(beforeManifest.contains("/manifest.json"), beforeManifest)

        val encodedPipe = InAppLogger.redact(
            "GET https://addon.exemplo.com/sort=quality%7Crealdebrid=$key/manifest.json falhou",
        )
        assertFalse(encodedPipe.contains(key), encodedPipe)
        assertTrue(encodedPipe.contains("/manifest.json"), encodedPipe)

        // No meio do caminho, fora de endpoint: so o valor sensivel sai,
        // o par benigno e o arquivo continuam legiveis.
        val middle = InAppLogger.redactUrl(
            "https://addon.exemplo.com/sort=quality|torbox=$key/file.mkv",
        )
        assertFalse(middle.contains(key), middle)
        assertTrue(middle.contains("sort=quality|torbox=<redacted>/file.mkv"), middle)

        val encodedMiddle = InAppLogger.redactUrl(
            "https://addon.exemplo.com/sort=quality%7Cdebridkey=$key/file.mkv",
        )
        assertFalse(encodedMiddle.contains(key), encodedMiddle)
        assertTrue(encodedMiddle.contains("sort=quality"), encodedMiddle)
        assertTrue(encodedMiddle.contains("/file.mkv"), encodedMiddle)

        // Valor opaco de nome qualquer no mesmo segmento tambem sai.
        val mixed = InAppLogger.redactUrl(
            "https://addon.exemplo.com/sort=quality|foo=aB3dEf7hIjKlMnOp|torbox=$key/file.mkv",
        )
        assertFalse(mixed.contains("aB3dEf7hIjKlMnOp"), mixed)
        assertFalse(mixed.contains(key), mixed)
        assertTrue(mixed.contains("sort=quality"), mixed)

        // Chave curta nomeada nao escapa pelo tamanho.
        val shortKey = InAppLogger.redactUrl("https://addon.exemplo.com/torbox=abc/file.mkv")
        assertFalse(shortKey.contains("torbox=abc"), shortKey)
        assertTrue(shortKey.contains("torbox=<redacted>/file.mkv"), shortKey)

        // /resolve/<debrid>/<chave>/... e /<debrid>/<chave>/...
        val resolve = InAppLogger.redactUrl(
            "https://addon.exemplo.com/resolve/realdebrid/$key/arquivo.mkv",
        )
        assertFalse(resolve.contains(key), resolve)
        assertTrue(resolve.contains("/resolve/realdebrid/<redacted>/arquivo.mkv"), resolve)

        val direct = InAppLogger.redact(
            "falha https://addon.exemplo.com/torbox/$key/stream/movie/tt0111161.json",
        )
        assertFalse(direct.contains(key), direct)
        assertTrue(direct.contains("/stream/movie/tt0111161.json"), direct)
    }

    @Test
    fun debridAndSuffixedKeyPairsOutsideUrlAreRedacted() {
        val line = InAppLogger.redact(
            "torbox=chaveSecreta1 debridkey=chaveSecreta2 tmdb_key=chaveSecreta3 " +
                "senha=segredo4 sort=quality",
        )
        assertFalse(line.contains("chaveSecreta1"), line)
        assertFalse(line.contains("chaveSecreta2"), line)
        assertFalse(line.contains("chaveSecreta3"), line)
        assertFalse(line.contains("segredo4"), line)
        assertTrue(line.contains("sort=quality"), line)
    }

    @Test
    fun uuidAndLongConfigInMiddleOfPathAreRedacted() {
        val uuid = "01234567-89ab-cdef-0123-456789abcdef"
        val withUuid = InAppLogger.redactUrl(
            "https://addon.exemplo.com/stremio/$uuid/manifest.json",
        )
        assertFalse(withUuid.contains(uuid), withUuid)
        assertTrue(withUuid.contains("/manifest.json"), withUuid)

        val longConfig = "aB3_".repeat(20)
        val withConfig = InAppLogger.redactUrl(
            "https://addon.exemplo.com/$longConfig/file.mkv",
        )
        assertFalse(withConfig.contains("aB3_aB3_"), withConfig)
        assertTrue(withConfig.contains("/<redacted>/file.mkv"), withConfig)

        // Redacao antes do corte de tamanho: uuid na fronteira dos
        // 180 chars nao fica metade visivel.
        val longUrl = "https://addon.exemplo.com/" + "a/".repeat(72) + "$uuid/manifest.json"
        val cut = InAppLogger.redactUrl(longUrl)
        assertFalse(cut.contains("01234567"), cut)
        assertTrue(cut.contains("…"), cut)
    }

    @Test
    fun userinfoWithAtSignInPasswordIsRemoved() {
        val url = InAppLogger.redactUrl(
            "https://usuario:senh@secreta@addon.exemplo.com/manifest.json",
        )
        assertFalse(url.contains("usuario"), url)
        assertFalse(url.contains("secreta"), url)
        assertTrue(url.contains("addon.exemplo.com/manifest.json"), url)
    }

    @Test
    fun normalUrlWithoutSecretStaysIntact() {
        val url = "https://addon.exemplo.com/stream/movie/tt0133093/The.Matrix.1999.1080p.mkv"
        assertEquals(url, InAppLogger.redactUrl(url))

        val line = InAppLogger.redact("restored sort=quality genre=Action")
        assertEquals("restored sort=quality genre=Action", line)
    }
}
