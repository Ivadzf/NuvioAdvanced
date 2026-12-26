package com.nuvio.app.features.streams

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Autoplay ciente da conexão (Frente 4, ideia do Origin/BetterStremio e do
 * Nuvio KE): teto de Mbps configurável por perfil + regras simples de
 * autoplay (só dublado, qualidade mínima/máxima; addon preferido é a
 * prioridade de addon da Frente 2, respeitada pelo comparador),
 * integradas à ordenação existente do [SmartStreamRanking.rankForAutoPlay]
 * sem duplicar ranking nem filtro.
 *
 * Regras vigentes intactas:
 * - Tudo é preferência na ordenação, nunca exclusão dura: se nenhuma fonte
 *   couber no teto (ou nas regras), a melhor que serve toca do mesmo jeito
 *   — nunca travar sem tocar. Quem chama avisa quando a escolhida passa do
 *   teto ([SmartAutoPlayRanking.capExceeded]).
 * - Áudio primeiro continua mandando no padrão; "só dublado" é opt-in e só
 *   sobe dublado/dual pra frente do resto.
 * - Qualidade só com prova: o Mbps estimado vem do tamanho declarado do
 *   arquivo dividido pela duração típica (mesma conta que o score já
 *   fazia); fonte sem tamanho conhecido não é tratada como se coubesse nem
 *   como se estourasse — fica no meio. Nenhum número inventado.
 * - Nada troca fonte sozinho no meio da reprodução: isto só ordena a
 *   escolha automática inicial, o próximo episódio e a fila de fallback
 *   em falha dura / candidata do aviso de buffering (que continua
 *   dependendo de aceite).
 */

/** Fração da velocidade medida que vira teto: margem pra oscilação. */
internal const val MEASURED_SPEED_CAP_FRACTION = 0.85

/** Validade de uma medição de teste de velocidade (diagnóstico). */
internal val SPEED_TEST_MEASUREMENT_TTL: Duration = 30.minutes

/** Validade do pico medido durante a reprodução. */
internal val PLAYBACK_MEASUREMENT_TTL: Duration = 10.minutes

/**
 * Última velocidade real medida da conexão, só em memória (medição velha
 * escolhe mal; nada persiste entre sessões).
 *
 * Duas fontes, ambas medição de verdade, nenhum número inventado:
 * - Teste de velocidade do diagnóstico (Cloudflare, até ~25 MB), rodado
 *   pela pessoa em Configurações — vale [SPEED_TEST_MEASUREMENT_TTL].
 * - Pico da taxa de download que o próprio player mediu tocando
 *   (ExoPlayer TransferListener / libmpv cache-speed, a mesma do chip de
 *   velocidade) — vale [PLAYBACK_MEASUREMENT_TTL]. É um piso provado do
 *   que a conexão sustentou até aquela fonte, não a capacidade total:
 *   fonte lenta mede baixo mesmo em internet rápida. Por isso vale o
 *   maior valor fresco entre as duas, e o teto só entra se a pessoa ligar
 *   "usar velocidade medida" no perfil.
 */
internal object ConnectionSpeedStore {
    private var speedTestMbps: Double? = null
    private var speedTestMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var playbackPeakMbps: Double? = null
    private var playbackPeakMark: TimeSource.Monotonic.ValueTimeMark? = null

    fun recordSpeedTestMbps(mbps: Double) {
        if (mbps <= 0.0 || !mbps.isFinite()) return
        speedTestMbps = mbps
        speedTestMark = TimeSource.Monotonic.markNow()
    }

    fun recordPlaybackBytesPerSecond(bytesPerSecond: Long) {
        if (bytesPerSecond <= 0L) return
        val mbps = bytesPerSecond * 8.0 / 1_000_000.0
        val peak = playbackPeakMbps
        val mark = playbackPeakMark
        val expired = mark == null || mark.elapsedNow() > PLAYBACK_MEASUREMENT_TTL
        if (expired || peak == null || mbps > peak) {
            playbackPeakMbps = mbps
            playbackPeakMark = TimeSource.Monotonic.markNow()
        }
    }

    /** Maior medição ainda fresca, ou null sem medição recente. */
    fun measuredMbps(): Double? {
        val fromTest = speedTestMbps?.takeIf {
            speedTestMark?.let { mark -> mark.elapsedNow() <= SPEED_TEST_MEASUREMENT_TTL } == true
        }
        val fromPlayback = playbackPeakMbps?.takeIf {
            playbackPeakMark?.let { mark -> mark.elapsedNow() <= PLAYBACK_MEASUREMENT_TTL } == true
        }
        return listOfNotNull(fromTest, fromPlayback).maxOrNull()
    }

    internal fun resetForTest() {
        speedTestMbps = null
        speedTestMark = null
        playbackPeakMbps = null
        playbackPeakMark = null
    }
}

/**
 * Mbps da fonte pra teto/score: bitrate medido pela sondagem precisa
 * (Frente 2) quando existe — medido manda — senão a estimativa de
 * sempre, tamanho declarado ÷ duração típica. Null sem medição e sem
 * tamanho conhecido — sem prova, sem número.
 */
internal fun estimatedStreamMbps(info: SmartStreamInfo, runtimeSeconds: Int): Double? {
    info.measuredMbps?.takeIf { it > 0.0 && it.isFinite() }?.let { return it }
    val sizeBytes = info.sizeBytes?.takeIf { it > 0L } ?: return null
    if (runtimeSeconds <= 0) return null
    return sizeBytes * 8.0 / runtimeSeconds / 1_000_000.0
}

/**
 * Teto efetivo em Mbps: o menor entre o teto configurado no perfil e a
 * velocidade medida com margem (só quando "usar velocidade medida" está
 * ligado e há medição fresca). Null = sem teto, comportamento atual.
 */
internal fun effectiveAutoPlayCapMbps(
    settings: SmartStreamSettings,
    measuredMbps: Double?,
): Double? {
    val configured = settings.autoPlayMaxMbps?.takeIf { it > 0 }?.toDouble()
    val measured = if (settings.autoPlayUseMeasuredSpeed) {
        measuredMbps?.takeIf { it > 0.0 && it.isFinite() }
            ?.let { it * MEASURED_SPEED_CAP_FRACTION }
    } else {
        null
    }
    return listOfNotNull(configured, measured).minOrNull()
}

/** Alguma regra/teto ligado? Sem nada ligado, autoplay é o de sempre. */
internal fun SmartStreamSettings.autoPlayRulesActive(measuredMbps: Double?): Boolean =
    effectiveAutoPlayCapMbps(this, measuredMbps) != null ||
        autoPlayDubbedOnly ||
        autoPlayMinLines != null ||
        autoPlayMaxLines != null

/**
 * Faixa do teto: 2 = cabe com prova (Mbps estimado ≤ teto), 1 = tamanho
 * desconhecido (nem cabe nem estoura — sem número inventado), 0 = passa
 * do teto com prova. Sem teto, todo mundo empata.
 */
internal fun autoPlayCapTier(info: SmartStreamInfo, runtimeSeconds: Int, capMbps: Double?): Int {
    if (capMbps == null) return 1
    val estimated = estimatedStreamMbps(info, runtimeSeconds) ?: return 1
    return if (estimated <= capMbps) 2 else 0
}

/** "Só dublado" ligado: dublado/dual na frente; desligado, empate. */
internal fun autoPlayDubbedTier(info: SmartStreamInfo, settings: SmartStreamSettings): Int {
    if (!settings.autoPlayDubbedOnly) return 0
    return when (info.audioKind) {
        SmartAudioKind.DUBBED, SmartAudioKind.DUAL -> 1
        SmartAudioKind.SUBTITLED, SmartAudioKind.ORIGINAL, SmartAudioKind.UNKNOWN -> 0
    }
}

/**
 * Faixa de qualidade mínima/máxima: 2 = dentro da faixa (linhas provadas
 * quando há prova, senão declaradas — mesma qualidade efetiva da
 * ordenação), 1 = qualidade desconhecida, 0 = fora da faixa. Sem faixa
 * configurada, empate.
 */
internal fun autoPlayQualityRangeTier(info: SmartStreamInfo, settings: SmartStreamSettings): Int {
    val minLines = settings.autoPlayMinLines
    val maxLines = settings.autoPlayMaxLines
    if (minLines == null && maxLines == null) return 1
    val lines = info.effectiveLines ?: return 1
    if (minLines != null && lines < minLines) return 0
    if (maxLines != null && lines > maxLines) return 0
    return 2
}

/** Teto formatado pro aviso: inteiro sem casa, senão uma casa decimal. */
internal fun formatAutoPlayCapMbps(capMbps: Double): String {
    val tenths = (capMbps * 10).toLong()
    return if (tenths % 10L == 0L) {
        (tenths / 10L).toString()
    } else {
        "${tenths / 10L}.${tenths % 10L}"
    }
}
