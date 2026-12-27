package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleTtsTextTest {

    @Test
    fun stripsAssAndHtmlTags() {
        assertEquals(
            "Olá, mundo!",
            cleanSubtitleTtsText("{\\an8}<i>Olá, mundo!</i>"),
        )
    }

    @Test
    fun stripsSdhAndSpeakerName() {
        assertEquals(
            "Vamos embora agora.",
            cleanSubtitleTtsText("[porta bate]\nJOÃO: Vamos embora agora."),
        )
        assertEquals(
            "Não acredito.",
            cleanSubtitleTtsText("- (sussurrando) Não acredito."),
        )
    }

    @Test
    fun keepsDialogueWithColon() {
        assertEquals(
            "Ele disse: vem cá.",
            cleanSubtitleTtsText("Ele disse: vem cá."),
        )
    }

    @Test
    fun emptyWhenOnlyMarkup() {
        assertEquals("", cleanSubtitleTtsText("[música]"))
        assertEquals("", cleanSubtitleTtsText("{\\pos(10,10)}"))
        assertEquals("", cleanSubtitleTtsText("   "))
    }

    @Test
    fun joinsLines() {
        assertEquals(
            "Primeira linha segunda linha",
            cleanSubtitleTtsText("Primeira linha\\Nsegunda linha"),
        )
    }
}
