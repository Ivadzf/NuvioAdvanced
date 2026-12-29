package com.nuvio.app.features.player

/**
 * Porta única de tradução da legenda principal pros motores: online
 * só com motor ONLINE e consentimento online explícito; qualquer
 * outro caso (motor ML Kit, ou online sem consentir) vai pro ML Kit,
 * que por sua vez só traduz com o download consentido. Os dois
 * motores têm o mesmo contrato: tradução pronta do cache ou null
 * com [onTranslated] na thread principal quando voltar.
 */
internal object SubtitleTranslatorFacade {
    fun translateAsync(rawText: String, onTranslated: () -> Unit): String? {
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
