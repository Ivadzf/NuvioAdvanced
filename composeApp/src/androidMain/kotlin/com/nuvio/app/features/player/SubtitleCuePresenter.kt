@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.media3.common.text.Cue

/**
 * Converte cues do ExoPlayer em blocos do overlay estilizado, devolvendo o
 * que sobra pra SubtitleView (bitmap, quando o overlay está em uso).
 *
 * A segunda legenda usa [forceTop] + [alwaysStyled]: sempre no topo pelo
 * overlay (mesmo estilo/fonte da principal), sem depender do estilo pedir
 * overlay, e bitmap é descartado (retorna vazio — nada vai pra
 * SubtitleView principal).
 */
internal class SubtitleCuePresenter(
    private val style: () -> SubtitleStyleState,
    private val forceTop: Boolean = false,
    private val alwaysStyled: Boolean = false,
    // Só a legenda principal traduz; a segunda fica no idioma dela.
    private val translatePrimary: Boolean = false,
) {
    var cues by mutableStateOf(StyledSubtitleCues())
        private set
    private var lastCues = emptyList<Cue>()
    private var canStyle = true

    /**
     * Geração da cue exibida: sobe a cada [present] (cue nova, seek,
     * troca de faixa/título). A tradução assíncrona captura a geração
     * do pedido e só re-renderiza se ela ainda for a da tela — cue que
     * já saiu nunca volta por cima da atual, e cue futura nunca entra
     * antes da hora. Pausar não sobe a geração: a mesma cue continua
     * na tela e recebe a tradução quando ela volta.
     */
    private var cueGeneration = 0L

    /**
     * Segurada da cue esperando tradução: geração que está esperando
     * e geração cujo teto já estourou (original liberado). O timer
     * só libera a mesma geração — cue nova tem a própria espera e
     * nunca herda o estouro da anterior.
     */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var holdStartedGeneration = -1L
    private var holdExpiredGeneration = -1L

    fun present(cues: List<Cue>, canStyle: Boolean = this.canStyle): List<Cue> {
        cueGeneration += 1L
        this.lastCues = cues
        this.canStyle = canStyle
        return refresh()
    }

    /** Refresh vindo de tradução pronta: só se a cue ainda é a mesma. */
    private fun refreshIfCueCurrent(expectedCueGeneration: Long) {
        if (expectedCueGeneration != cueGeneration) return
        refresh()
    }

    fun refresh(): List<Cue> {
        val translateActive = translatePrimary &&
            SubtitleTranslateRepository.current().enabled
        if (!canStyle || (!alwaysStyled && !translateActive && !style().usesStyledOverlay)) {
            cues = StyledSubtitleCues()
            return if (alwaysStyled) emptyList() else lastCues
        }
        cues = styledSubtitleCues(
            lastCues.filter { !it.text.isNullOrBlank() }.map { cue ->
                StyledSubtitleBlock(
                    text = cue.translatedAnnotatedString(translateActive),
                    vertical = if (forceTop) {
                        SubtitleVerticalPosition.TOP
                    } else {
                        cue.verticalPosition()
                    },
                    horizontal = cue.horizontalPosition(),
                )
            },
        )
        return if (alwaysStyled) emptyList() else lastCues.filter { it.text == null }
    }

    /**
     * Texto da cue com tradução ligada: só a traduzida aparece. Em
     * voo, a cue fica segurada (vazia) até a tradução voltar ou o
     * teto [SUBTITLE_TRANSLATE_HOLD_MS] estourar — aí o original
     * entra, e se a tradução chegar depois ela troca na mesma cue.
     * Indisponível (sem consentimento/modelo baixando/mesmo idioma)
     * mostra o original na hora, sem segurar. Bitmap (text == null)
     * nunca passa por aqui.
     */
    private fun Cue.translatedAnnotatedString(translateActive: Boolean): AnnotatedString {
        val raw = text?.toString().orEmpty()
        if (!translateActive || raw.isBlank()) {
            return text?.toSubtitleAnnotatedString() ?: AnnotatedString("")
        }
        val expectedCueGeneration = cueGeneration
        return when (
            val result = SubtitleTranslatorFacade.translateAsync(raw) {
                refreshIfCueCurrent(expectedCueGeneration)
            }
        ) {
            is SubtitleTranslationResult.Ready -> AnnotatedString(result.text)
            SubtitleTranslationResult.Unavailable ->
                text?.toSubtitleAnnotatedString() ?: AnnotatedString("")
            SubtitleTranslationResult.Pending -> {
                if (holdExpiredGeneration == expectedCueGeneration) {
                    text?.toSubtitleAnnotatedString() ?: AnnotatedString("")
                } else {
                    scheduleHoldExpiry(expectedCueGeneration)
                    AnnotatedString("")
                }
            }
        }
    }

    /** Um timer por geração segurada; estourar libera o original dela. */
    private fun scheduleHoldExpiry(generation: Long) {
        if (holdStartedGeneration == generation) return
        holdStartedGeneration = generation
        mainHandler.postDelayed(
            {
                if (generation == cueGeneration &&
                    holdExpiredGeneration != generation
                ) {
                    holdExpiredGeneration = generation
                    refresh()
                }
            },
            SUBTITLE_TRANSLATE_HOLD_MS,
        )
    }
}

private fun Cue.verticalPosition(): SubtitleVerticalPosition = when {
    line == Cue.DIMEN_UNSET -> SubtitleVerticalPosition.BOTTOM
    lineType == Cue.LINE_TYPE_NUMBER ->
        if (line >= 0f) SubtitleVerticalPosition.TOP else SubtitleVerticalPosition.BOTTOM
    lineType != Cue.LINE_TYPE_FRACTION -> SubtitleVerticalPosition.BOTTOM
    line < 1f / 3f -> SubtitleVerticalPosition.TOP
    line <= 2f / 3f -> SubtitleVerticalPosition.MIDDLE
    else -> SubtitleVerticalPosition.BOTTOM
}

private fun Cue.horizontalPosition(): SubtitleHorizontalPosition = when {
    position == Cue.DIMEN_UNSET -> SubtitleHorizontalPosition.CENTER
    position < 1f / 3f -> SubtitleHorizontalPosition.START
    position > 2f / 3f -> SubtitleHorizontalPosition.END
    else -> SubtitleHorizontalPosition.CENTER
}

private fun CharSequence.toSubtitleAnnotatedString(): AnnotatedString {
    val spanned = this as? Spanned ?: return AnnotatedString(toString())
    return buildAnnotatedString {
        append(spanned.toString())
        spanned.getSpans(0, spanned.length, Any::class.java).forEach { span ->
            val spanStyle = when {
                span is UnderlineSpan -> SpanStyle(textDecoration = TextDecoration.Underline)
                span is ForegroundColorSpan -> SpanStyle(color = Color(span.foregroundColor))
                span is StyleSpan && span.style == Typeface.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                span is StyleSpan && span.style == Typeface.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                span is StyleSpan && span.style == Typeface.BOLD_ITALIC ->
                    SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                else -> null
            } ?: return@forEach
            addStyle(spanStyle, spanned.getSpanStart(span), spanned.getSpanEnd(span))
        }
    }
}
