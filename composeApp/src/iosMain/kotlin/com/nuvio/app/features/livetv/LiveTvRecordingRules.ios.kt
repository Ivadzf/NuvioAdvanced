package com.nuvio.app.features.livetv

// Regras de gravacao no iOS: gravar canal nao existe na plataforma
// hoje (a transferencia responde "nao disponivel no iOS"), entao nao
// ha alarme p/ agendar. As regras ficam salvas e a lista mostra o
// limite; nada dispara em silencio.
internal actual object LiveTvRecordingRulePlatform {
    actual fun scheduleNext(triggerMillis: Long?): Boolean = false
}
