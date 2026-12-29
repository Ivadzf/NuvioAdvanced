package com.nuvio.app.features.player

/**
 * Resultado de um pedido de tradução da cue atual.
 *
 * [Ready] é a tradução pronta (cache). [Pending] é tradução em voo:
 * quem apresenta segura a cue (nada na tela) até o callback ou o
 * teto [SUBTITLE_TRANSLATE_HOLD_MS] — o original nunca aparece antes
 * da traduzida (pedido do Davi). [Unavailable] é quando não vai
 * traduzir (sem consentimento, mesmo idioma, modelo ainda baixando,
 * breaker sem reserva): o original entra na hora, sem segurar.
 */
internal sealed interface SubtitleTranslationResult {
    data class Ready(val text: String) : SubtitleTranslationResult
    data object Pending : SubtitleTranslationResult
    data object Unavailable : SubtitleTranslationResult
}

/**
 * Teto da espera pela tradução com a cue segurada. Passou disso sem
 * voltar (rede lenta, motor travado), o original aparece — melhor a
 * fala no idioma original do que tela sem legenda; se a tradução
 * chegar depois, ela troca na mesma cue, sem mexer na sincronia.
 */
internal const val SUBTITLE_TRANSLATE_HOLD_MS = 1_200L

/**
 * Porta única de tradução da legenda principal pros motores: online
 * só com motor ONLINE e consentimento online explícito; qualquer
 * outro caso (motor ML Kit, ou online sem consentir) vai pro ML Kit,
 * que por sua vez só traduz com o download consentido. Os dois
 * motores têm o mesmo contrato: [SubtitleTranslationResult] agora e
 * [onTranslated] na thread principal quando a tradução voltar.
 */
internal object SubtitleTranslatorFacade {
    fun translateAsync(
        rawText: String,
        onTranslated: () -> Unit,
    ): SubtitleTranslationResult {
        val settings = SubtitleTranslateRepository.current()
        return if (settings.enabled &&
            settings.engine == SubtitleTranslateEngine.ONLINE &&
            settings.onlineConsented
        ) {
            OnlineSubtitleTranslator.translateAsync(rawText, onTranslated)
        } else {
            MlKitSubtitleTranslator.translateAsync(rawText, onTranslated)
        }
    }
}
