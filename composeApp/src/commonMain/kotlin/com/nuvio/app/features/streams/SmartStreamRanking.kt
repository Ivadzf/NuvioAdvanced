package com.nuvio.app.features.streams

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.math.log2
import kotlin.math.min

internal data class SmartRankedStream(
    val stream: StreamItem,
    val info: SmartStreamInfo,
    val score: Double,
    val index: Int,
    val compatibility: StreamCompatibility = StreamCompatibility.NONE,
    /** Transporte/seeds ja resolvidos; so preenchido com ordem personalizada. */
    val transport: StreamTransport? = null,
    /**
     * Falhou na sondagem precisa (ou é do mesmo addon de quem falhou e
     * não provou nada): rebaixada na escolha automática, nunca tentada
     * de novo na mesma sessão antes de candidato distinto.
     */
    val probeFailed: Boolean = false,
)

internal data class SmartAutoPlayRanking(
    val ranked: List<SmartRankedStream>,
    val goodEnough: Boolean,
    /** So havia fonte escondida pelos filtros: quem toca avisa o usuario. */
    val onlyHidden: Boolean = false,
    /** Teto de Mbps efetivo aplicado (configurado e/ou medido); null = sem teto. */
    val capMbps: Double? = null,
    /**
     * A fonte escolhida passa do teto com prova (nenhuma que servia cabia
     * no grupo dela): ela toca do mesmo jeito — nunca travar sem tocar —
     * e quem chama avisa a pessoa.
     */
    val capExceeded: Boolean = false,
    /**
     * Só restou fonte fraca (480p ou menos, ou a própria que falhou na
     * sondagem) depois de rebaixar quem falhou: toca do mesmo jeito,
     * mas quem chama avisa em vez de cair em 480p qualquer calado.
     */
    val weakFallback: Boolean = false,
)

internal sealed interface SmartReason {
    data object Instant : SmartReason
    data object NotInstant : SmartReason
    data class SharpestForScreen(val resolution: String, val lines: Int) : SmartReason
    data class SharpestWithinLimit(val resolution: String) : SmartReason
    data class DecodedByChip(val codec: String) : SmartReason
    data object H264Smooth : SmartReason
    data class HdrShown(val format: String) : SmartReason
    data class EnoughMemory(val memory: String) : SmartReason
    data object KeptTo1080 : SmartReason
    data class PreferredLanguage(val code: String) : SmartReason
    data class SensibleSize(val size: String, val onWifi: Boolean) : SmartReason
}

internal data class SmartPick(
    val stream: StreamItem,
    val info: SmartStreamInfo,
    val reasons: List<SmartReason>,
)

internal data class SmartStreamsResult(
    val listState: StreamsUiState,
    val sortedStreams: List<StreamItem>?,
    val best: SmartPick?,
    val shownCount: Int,
    val totalCount: Int,
    val emptyBecauseOfFilters: Boolean,
    /** Fontes escondidas pelos filtros so-PT/ocultar manual nesta lista. */
    val hiddenCount: Int = 0,
    /** Todas eram escondidas: a lista mostra mesmo assim, com aviso. */
    val showingHiddenOnly: Boolean = false,
    /** A melhor fonte e escondida (so havia escondida selecionavel). */
    val bestIsHidden: Boolean = false,
)

internal data class SmartTarget(
    val lines: Int,
    val explicitLimit: Int?,
    val sweetLowMbps: Double,
    val sweetHighMbps: Double,
    val saveData: Boolean,
    val profile: SmartQualityProfile = SmartQualityProfile.BALANCED,
    val languages: List<String> = emptyList(),
)

internal object SmartStreamRanking {
    private const val BINGE_GROUP_BONUS = 25.0
    private const val HEAVY_4K_MBPS = 40.0
    private const val OVER_LIMIT_PENALTY = 45.0
    private const val UNKNOWN_COMPRESSION = 0.6
    private const val SENSIBLE_COMPRESSION = 0.6
    private const val EFFICIENT_COMPRESSION = 0.3
    private const val H264_EFFICIENCY = 0.6

    val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)

    fun runtimeSeconds(isEpisode: Boolean): Int = if (isEpisode) 45 * 60 else 120 * 60

    /**
     * Compressao (Enhanced adaptada): Mbps via [estimatedStreamMbps]
     * (medido manda sobre estimado tamanho/duracao real) comparado ao
     * bitrate de qualidade plena do balde de linhas efetivas — provado
     * manda sobre declarado. H264 rende menos por bit: comparavel a 0,6.
     * Sem tamanho nem medicao, sem numero: score neutro de 4.
     */
    private fun fullQualityMbps(info: SmartStreamInfo): Double = when {
        (info.effectiveLines ?: 1080) >= 2160 -> 15.0
        (info.effectiveLines ?: 1080) >= 1080 -> 5.0
        (info.effectiveLines ?: 1080) >= 720 -> 2.5
        else -> 1.2
    }

    private fun balancedCeilingMbps(info: SmartStreamInfo): Double = when {
        (info.effectiveLines ?: 1080) >= 2160 -> 35.0
        (info.effectiveLines ?: 1080) >= 1080 -> 20.0
        (info.effectiveLines ?: 1080) >= 720 -> 10.0
        else -> 5.0
    }

    private fun compressionQuality(info: SmartStreamInfo, mbps: Double?): Double? {
        if (mbps == null) return null
        val comparable = if (info.codec == SmartCodec.H264) mbps * H264_EFFICIENCY else mbps
        return comparable / fullQualityMbps(info)
    }

    private fun bitrateScore(
        info: SmartStreamInfo,
        device: SmartDeviceProfile,
        target: SmartTarget,
        mbps: Double?,
    ): Double {
        val quality = compressionQuality(info, mbps) ?: return 4.0
        checkNotNull(mbps)
        return when (target.profile) {
            SmartQualityProfile.EFFICIENCY -> when {
                mbps < target.sweetLowMbps -> 10.0 * mbps / target.sweetLowMbps
                mbps <= target.sweetHighMbps -> 10.0
                else -> {
                    val perDoubling = if (target.saveData) 20.0 else 10.0
                    10.0 - min(40.0, perDoubling * log2(mbps / target.sweetHighMbps))
                }
            }
            SmartQualityProfile.BALANCED -> {
                val ceiling = balancedCeilingMbps(info)
                val excess = if (mbps > ceiling) min(40.0, 12.0 * log2(mbps / ceiling)) else 0.0
                10.0 * min(1.0, quality) - excess
            }
            SmartQualityProfile.MAXIMUM -> {
                val isHeavyForMemory = device.memoryTier != SmartMemoryTier.AMPLE &&
                    (info.effectiveLines ?: 0) >= 2160
                val extra = if (quality > 1.0 && !isHeavyForMemory) {
                    min(12.0, 5.0 * log2(quality))
                } else {
                    0.0
                }
                10.0 * min(1.0, quality) + extra
            }
        }
    }

    /** Fracao do bonus HDR que a compressao sustenta (HDR pede bitrate). */
    private fun hdrShare(info: SmartStreamInfo, target: SmartTarget, mbps: Double?): Double {
        val quality = compressionQuality(info, mbps) ?: UNKNOWN_COMPRESSION
        return when (target.profile) {
            SmartQualityProfile.EFFICIENCY -> min(1.0, quality / EFFICIENT_COMPRESSION)
            SmartQualityProfile.BALANCED,
            SmartQualityProfile.MAXIMUM -> 0.25 + 0.75 * min(1.0, quality)
        }
    }

    private fun isSensibleSize(info: SmartStreamInfo, target: SmartTarget, runtimeSeconds: Int): Boolean {
        val mbps = estimatedStreamMbps(info, runtimeSeconds) ?: return false
        return when (target.profile) {
            SmartQualityProfile.EFFICIENCY -> mbps in target.sweetLowMbps..target.sweetHighMbps
            SmartQualityProfile.BALANCED,
            SmartQualityProfile.MAXIMUM ->
                (compressionQuality(info, mbps) ?: 0.0) >= SENSIBLE_COMPRESSION &&
                    mbps <= balancedCeilingMbps(info)
        }
    }

    /**
     * Gate do goodEnough: comprimir demais nao e "bom o bastante" nos
     * perfis que pedem qualidade. Sem Mbps conhecido nao bloqueia.
     */
    private fun isCompressionGoodEnough(
        info: SmartStreamInfo,
        target: SmartTarget,
        runtimeSeconds: Int,
    ): Boolean {
        val quality = compressionQuality(info, estimatedStreamMbps(info, runtimeSeconds)) ?: return true
        return when (target.profile) {
            SmartQualityProfile.EFFICIENCY -> true
            SmartQualityProfile.BALANCED -> quality >= SENSIBLE_COMPRESSION
            SmartQualityProfile.MAXIMUM -> quality >= 1.0
        }
    }

    internal fun target(device: SmartDeviceProfile, settings: SmartStreamSettings): SmartTarget {
        val saveData = !device.onWifi && settings.mobileData == SmartMobileData.SAVE_DATA
        val lines = when (settings.resolutionLimit) {
            SmartResolutionLimit.AUTO -> {
                val capable = if (device.memoryTier == SmartMemoryTier.AMPLE) device.maxComfortableLines else 1080
                val aim = min(device.videoLines, capable)
                if (saveData) min(aim, 1080) else aim
            }
            SmartResolutionLimit.P1080 -> 1080
            SmartResolutionLimit.P4K -> 2160
        }
        val explicitLimit = if (settings.resolutionLimit == SmartResolutionLimit.P1080) 1080 else null
        var low: Double
        var high: Double
        when {
            lines <= 800 -> { low = 1.5; high = 5.0 }
            lines <= 1300 -> { low = 4.0; high = 12.0 }
            lines <= 1700 -> { low = 6.0; high = 25.0 }
            else -> { low = 12.0; high = 40.0 }
        }
        if (saveData) {
            low = min(low, 2.5)
            high = min(high, 6.0)
        }
        return SmartTarget(
            lines = lines,
            explicitLimit = explicitLimit,
            sweetLowMbps = low,
            sweetHighMbps = high,
            saveData = saveData,
            // Economizar dados no movel forca EFFICIENCY, perfil que for.
            profile = if (saveData) SmartQualityProfile.EFFICIENCY else settings.qualityProfile,
            languages = runCatching { SmartLanguageReader.preferredLanguages() }.getOrDefault(emptyList()),
        )
    }

    internal fun score(
        info: SmartStreamInfo,
        device: SmartDeviceProfile,
        target: SmartTarget,
        runtimeSeconds: Int,
        bitrateAware: Boolean = false,
    ): Double {
        var score = 0.0

        score += when (info.instant) {
            SmartInstant.YES -> 40.0
            SmartInstant.UNKNOWN -> 15.0
            SmartInstant.NO -> 0.0
        }

        val lines = if (bitrateAware) perceivedLines(info) else info.effectiveLines
        score += if (lines == null) {
            15.0
        } else {
            30.0 * min(lines, target.lines).toDouble() / target.lines
        }
        // Declarado sem prova vale menos que provado igual (regra do Davi):
        // quem provou 1080p ganha de quem só declara 1080p.
        if (info.verifiedLines == null && info.resolution != null) score -= 3.0
        if (target.explicitLimit != null && lines != null && lines > target.explicitLimit) score -= OVER_LIMIT_PENALTY
        if (lines != null && lines > device.maxComfortableLines) score -= 60.0

        val mbps = estimatedStreamMbps(info, runtimeSeconds)
        score += bitrateScore(info, device, target, mbps)

        score += when (info.codec) {
            SmartCodec.AV1 -> when {
                device.screen.av1Hardware -> 6.0
                lines != null && lines >= 2160 -> -50.0
                else -> -30.0
            }
            SmartCodec.HEVC -> if (device.screen.hevcHardware) 6.0 else -30.0
            SmartCodec.H264 -> 4.0
            SmartCodec.OTHER -> -5.0
            null -> 0.0
        }

        if (info.hdr != null && device.screen.hdr) {
            if (info.hdr in device.screen.hdrFormats) {
                val bonus = (10.0 + 4.0 * info.hdr.rank) * hdrShare(info, target, mbps)
                score += if (target.saveData) bonus / 2 else bonus
            } else if (info.hdr == SmartHdr.DOLBY_VISION) {
                score -= 10.0
            } else {
                score += 4.0
            }
        }

        if (device.memoryTier != SmartMemoryTier.AMPLE && lines != null && lines >= 2160) {
            val heavy = info.source == SmartSource.REMUX || (mbps != null && mbps > HEAVY_4K_MBPS)
            if (heavy) score -= 20.0
        }

        score += when (info.source) {
            SmartSource.REMUX, SmartSource.BLURAY, SmartSource.WEBDL -> 6.0
            SmartSource.WEBRIP -> 3.0
            SmartSource.HDTV -> 1.0
            null -> 2.0
        }
        score += when {
            SmartAudio.ATMOS in info.audio || SmartAudio.DOLBY_DIGITAL in info.audio -> 3.0
            info.audio.isNotEmpty() -> 1.0
            else -> 0.0
        }

        score += languageScore(info.languages, target.languages)

        if (info.isLowQuality) score -= 100.0
        return score
    }

    internal fun matches(info: SmartStreamInfo, filters: SmartStreamFilters): Boolean {
        if (filters.hideLowQuality && info.isLowQuality) return false
        if (filters.instantOnly && info.instant != SmartInstant.YES) return false
        if (filters.resolutions.isNotEmpty()) {
            val effective = info.verifiedLines?.let { lines ->
                when {
                    lines >= 2160 -> SmartResolution.UHD4K
                    lines >= 1080 -> SmartResolution.FHD1080
                    lines >= 720 -> SmartResolution.HD720
                    else -> SmartResolution.SD
                }
            } ?: info.resolution
            if (effective !in filters.resolutions) return false
        }
        if (filters.hdr.isNotEmpty()) {
            val kind = when (info.hdr) {
                SmartHdr.DOLBY_VISION -> SmartHdrFilter.DOLBY_VISION
                SmartHdr.HDR10, SmartHdr.HDR10_PLUS -> SmartHdrFilter.HDR10
                null -> SmartHdrFilter.SDR
            }
            if (kind !in filters.hdr) return false
        }
        if (filters.codecs.isNotEmpty() && info.codec !in filters.codecs) return false
        if (filters.audio.isNotEmpty() && filters.audio.none { it in info.audio }) return false
        if (filters.sources.isNotEmpty() && info.source !in filters.sources) return false
        val maxGb = filters.maxSizeGb
        if (maxGb != null) {
            val size = info.sizeBytes ?: return false
            if (size > maxGb * 1_000_000_000L) return false
        }
        return true
    }

    /**
     * Grupo de áudio (regra do Davi, mesma do King Cine): Dublado/Dual antes
     * de Legendado antes de Original/desconhecido, dentro do idioma
     * preferido. Só vale quando o idioma preferido é português (ou não há
     * preferência): "Dublado" num cartão PT é dublagem PT; pra quem prefere
     * outro idioma, quem manda é o languageScore.
     */
    internal fun audioTier(info: SmartStreamInfo, preferred: List<String>): Int {
        val primary = preferred.firstOrNull()
        if (primary != null && primary != "pt") return 0
        return when (info.audioKind) {
            SmartAudioKind.DUBBED, SmartAudioKind.DUAL -> 3
            SmartAudioKind.SUBTITLED -> 2
            SmartAudioKind.ORIGINAL, SmartAudioKind.UNKNOWN -> 1
        }
    }

    /**
     * Linhas ajustadas por prova (regra do Davi, Lote 5 fix): dentro do
     * grupo de áudio, fonte provada nunca fica atrás de não-provada de
     * qualidade declarada igual ou menor — quem provou 1080 passa na frente
     * de quem só declara 1080 (a penalidade de -3 no score não bastava: a
     * Opala sem selo ganhava do Citrino provado 1080). Não-provada vale
     * "um degrau abaixo" do declarado; o teto é o alvo do aparelho, pra
     * 4K provado e 1080 provado empatarem num aparelho 1080 e o score
     * decidir. Desconhecido vale 0.
     */
    internal fun proofAdjustedLines(
        info: SmartStreamInfo,
        target: SmartTarget,
        bitrateAware: Boolean = false,
    ): Int {
        val cap = target.lines.coerceAtLeast(1)
        val verified = info.verifiedLines
        if (verified != null) {
            val lines = if (bitrateAware) perceivedLines(info) ?: verified else verified
            return minOf(lines, cap) * 2
        }
        val declared = info.resolution?.lines ?: return 0
        return minOf(declared, cap) * 2 - 1
    }

    /**
     * Linhas percebidas com bitrate medido (sondagem precisa, correção do
     * Davi 2026-12-26): 1080p provado com bitrate péssimo parece 480p e
     * tem que cair atrás de candidato melhor provado — resolução sozinha
     * segurava ele no topo. O bitrate medido sustenta uma faixa de
     * linhas (HEVC/AV1 rendem mais por bit, limiar menor); percebido é o
     * menor entre linhas efetivas e faixa sustentada. Sem bitrate
     * medido, nada muda: percebido = efetivo.
     */
    internal fun perceivedLines(info: SmartStreamInfo): Int? {
        val lines = info.effectiveLines ?: return null
        val mbps = info.measuredMbps?.takeIf { it > 0.0 && it.isFinite() } ?: return lines
        val factor = when (info.codec) {
            SmartCodec.HEVC, SmartCodec.AV1 -> 0.6
            else -> 1.0
        }
        val supported = when {
            mbps >= 14.0 * factor -> 2160
            mbps >= 5.0 * factor -> 1080
            mbps >= 2.4 * factor -> 720
            mbps >= 1.1 * factor -> 480
            else -> 360
        }
        return minOf(lines, supported)
    }

    /**
     * Compatibilidade com o aparelho (selo no card): dentro do grupo de
     * audio, fonte que nao roda desce pra depois das que rodam, e a que
     * pesa desce tambem — sem esconder nenhuma e sem mexer na ordem por
     * prova entre as compativeis.
     */
    internal fun compatibilityTier(compatibility: StreamCompatibility): Int = when (compatibility) {
        StreamCompatibility.NONE -> 2
        StreamCompatibility.HEAVY -> 1
        StreamCompatibility.WONT_PLAY -> 0
    }

    /**
     * "Maior qualidade" (correcao 2026-12-24, relato do Davi): qualidade
     * efetiva manda de verdade, sem teto do aparelho e sem a demotion de
     * compatibilidade cruzar faixa — 4K acima de 1080p acima de 720p
     * dentro do grupo de audio. Antes, compatibilityTier vinha antes da
     * qualidade (720p compativel passava 1080p que pesa) e
     * proofAdjustedLines capado no alvo achatava 4K e 1080p no mesmo
     * valor, com a penalidade de nao-provada jogando 4K declarado pra
     * baixo de 1080p provado. Agora: linhas efetivas (provadas quando ha
     * prova, senao declaradas) primeiro; prova e compatibilidade so
     * desempatam dentro da mesma qualidade — o selo continua avisando,
     * mas nao inverte faixa. O teto + compatibilidade seguem valendo em
     * Melhor correspondencia, autoplay e "melhor para este aparelho",
     * onde a pergunta e o que toca melhor aqui, nao a maior qualidade.
     */
    internal fun compareHighestQuality(
        aInfo: SmartStreamInfo,
        aCompatibility: StreamCompatibility,
        bInfo: SmartStreamInfo,
        bCompatibility: StreamCompatibility,
        bitrateAware: Boolean = false,
    ): Int {
        val aLines = if (bitrateAware) perceivedLines(aInfo) else aInfo.effectiveLines
        val bLines = if (bitrateAware) perceivedLines(bInfo) else bInfo.effectiveLines
        val byLines = (bLines ?: 0).compareTo(aLines ?: 0)
        if (byLines != 0) return byLines
        val byProof = (bInfo.verifiedLines != null).compareTo(aInfo.verifiedLines != null)
        if (byProof != 0) return byProof
        val byCompatibility = compatibilityTier(bCompatibility).compareTo(compatibilityTier(aCompatibility))
        if (byCompatibility != 0) return byCompatibility
        val byHdr = (bInfo.hdr?.rank ?: 0).compareTo(aInfo.hdr?.rank ?: 0)
        if (byHdr != 0) return byHdr
        val bySource = (bInfo.source?.rank ?: 0).compareTo(aInfo.source?.rank ?: 0)
        if (bySource != 0) return bySource
        return (bInfo.sizeBytes ?: 0L).compareTo(aInfo.sizeBytes ?: 0L)
    }

    /**
     * Posicao do addon da fonte na prioridade do usuario (0 = topo).
     * Casa pelo id do manifest (addonId "addon:<manifestId>:<url>"), pelo
     * addonId inteiro ou pelo nome (plugins/servidores/Usenet). Sem lista
     * ou fora dela, todo mundo empata no fim e o criterio nao mexe em nada.
     */
    internal fun addonPriorityRank(stream: StreamItem, priority: List<String>): Int {
        if (priority.isEmpty()) return Int.MAX_VALUE
        val manifestId = stream.addonId.removePrefix("addon:")
            .takeIf { stream.addonId.startsWith("addon:") }
            ?.substringBefore(':')
        val index = priority.indexOfFirst { entry ->
            entry == manifestId || entry == stream.addonId ||
                entry.equals(stream.addonName, ignoreCase = true)
        }
        return if (index >= 0) index else Int.MAX_VALUE
    }

    private fun instantTier(info: SmartStreamInfo): Int = when (info.instant) {
        SmartInstant.YES -> 2
        SmartInstant.UNKNOWN -> 1
        SmartInstant.NO -> 0
    }

    /** Tipo de fonte: pronto/direto antes de P2P, externo por ultimo. Sem dado, empata no fim. */
    private fun transportTier(ranked: SmartRankedStream): Int = when (ranked.transport?.kind) {
        StreamTransportKind.DEBRID_READY -> 8
        StreamTransportKind.HTTPS -> 7
        StreamTransportKind.DEBRID -> 6
        StreamTransportKind.HTTP -> 5
        StreamTransportKind.USENET, StreamTransportKind.NNTP -> 4
        StreamTransportKind.YOUTUBE -> 3
        StreamTransportKind.P2P -> 2
        StreamTransportKind.DEBRID_DOWNLOAD -> 1
        StreamTransportKind.EXTERNAL, null -> 0
    }

    /**
     * Comparacao pelos criterios na ordem do usuario (Frente 2). QUALITY
     * segue o modo: em Maior qualidade e a cadeia inteira de faixa/prova/
     * compatibilidade/HDR/fonte/tamanho (compatibilidade so desempata
     * dentro da faixa, como hoje); nos outros modos e a qualidade provada
     * com teto do aparelho. SIZE_SEEDS: seeds declarados primeiro, depois
     * tamanho (maior = mais bitrate); sem dado empata, nada e inventado.
     */
    internal fun compareByCriteria(
        a: SmartRankedStream,
        b: SmartRankedStream,
        settings: SmartStreamSettings,
        target: SmartTarget,
        mode: SmartSortMode,
        criteria: List<SmartSortCriterion> = settings.criteriaOrder.normalizedCriteriaOrder(),
        bitrateAware: Boolean = settings.preciseProbeBeforeAutoPlay,
    ): Int {
        for (criterion in criteria) {
            val result = when (criterion) {
                SmartSortCriterion.AUDIO_GROUP ->
                    audioTier(b.info, target.languages).compareTo(audioTier(a.info, target.languages))
                SmartSortCriterion.ADDON_PRIORITY ->
                    addonPriorityRank(a.stream, settings.addonPriority)
                        .compareTo(addonPriorityRank(b.stream, settings.addonPriority))
                SmartSortCriterion.COMPATIBILITY ->
                    compatibilityTier(b.compatibility).compareTo(compatibilityTier(a.compatibility))
                SmartSortCriterion.QUALITY -> if (mode == SmartSortMode.HIGHEST_QUALITY) {
                    compareHighestQuality(a.info, a.compatibility, b.info, b.compatibility, bitrateAware)
                } else {
                    proofAdjustedLines(b.info, target, bitrateAware)
                        .compareTo(proofAdjustedLines(a.info, target, bitrateAware))
                }
                SmartSortCriterion.SMART_SCORE -> b.score.compareTo(a.score)
                SmartSortCriterion.INSTANT -> instantTier(b.info).compareTo(instantTier(a.info))
                SmartSortCriterion.TRANSPORT ->
                    transportTier(b).compareTo(transportTier(a))
                SmartSortCriterion.SIZE_SEEDS -> {
                    val bySeeds = (b.transport?.seeds ?: -1)
                        .compareTo(a.transport?.seeds ?: -1)
                    if (bySeeds != 0) bySeeds
                    else (b.info.sizeBytes ?: -1L).compareTo(a.info.sizeBytes ?: -1L)
                }
            }
            if (result != 0) return result
        }
        return a.index.compareTo(b.index)
    }

    /**
     * Comparador do modo. Sem personalizacao (padrao), e o legado verbatim:
     * audio primeiro, compatibilidade, qualidade provada, pontuacao, ordem
     * de chegada — os criterios novos nao entram nem como desempate.
     * Personalizado, a cadeia do usuario manda; Menor/Maior arquivo mantem
     * o tamanho como criterio principal e usam a cadeia como desempate.
     */
    internal fun comparator(
        settings: SmartStreamSettings,
        target: SmartTarget,
        mode: SmartSortMode,
    ): Comparator<SmartRankedStream> {
        if (settings.hasCustomOrder) {
            val criteria = settings.criteriaOrder.normalizedCriteriaOrder()
            val byCriteria = Comparator<SmartRankedStream> { a, b ->
                compareByCriteria(a, b, settings, target, mode, criteria)
            }
            return when (mode) {
                SmartSortMode.SMALLEST_FILE ->
                    compareBy<SmartRankedStream> { it.info.sizeBytes ?: Long.MAX_VALUE }
                        .then(byCriteria)
                SmartSortMode.LARGEST_FILE ->
                    compareByDescending<SmartRankedStream> { it.info.sizeBytes ?: -1L }
                        .then(byCriteria)
                SmartSortMode.BEST_MATCH,
                SmartSortMode.HIGHEST_QUALITY,
                SmartSortMode.ADDON_ORDER -> byCriteria
            }
        }
        return when (mode) {
            SmartSortMode.BEST_MATCH, SmartSortMode.ADDON_ORDER ->
                compareByDescending<SmartRankedStream> { audioTier(it.info, target.languages) }
                    .thenByDescending { compatibilityTier(it.compatibility) }
                    .thenByDescending { proofAdjustedLines(it.info, target, settings.preciseProbeBeforeAutoPlay) }
                    .thenByDescending { it.score }
                    .thenBy { it.index }
            SmartSortMode.HIGHEST_QUALITY ->
                compareByDescending<SmartRankedStream> { audioTier(it.info, target.languages) }
                    .thenComparator { a, b ->
                        compareHighestQuality(
                            a.info, a.compatibility, b.info, b.compatibility,
                            settings.preciseProbeBeforeAutoPlay,
                        )
                    }
                    .thenBy { it.index }
            SmartSortMode.SMALLEST_FILE ->
                compareBy<SmartRankedStream> { it.info.sizeBytes ?: Long.MAX_VALUE }
                    .thenByDescending { it.score }
                    .thenBy { it.index }
            SmartSortMode.LARGEST_FILE ->
                compareByDescending<SmartRankedStream> { it.info.sizeBytes ?: -1L }
                    .thenByDescending { it.score }
                    .thenBy { it.index }
        }
    }

    private fun sorted(
        ranked: List<SmartRankedStream>,
        settings: SmartStreamSettings,
        mode: SmartSortMode,
        target: SmartTarget,
    ): List<SmartRankedStream> = ranked.sortedWith(comparator(settings, target, mode))

    internal fun languageScore(languages: SmartStreamLanguages, preferred: List<String>): Double {
        val primary = preferred.firstOrNull() ?: return 0.0
        val secondary = preferred.drop(1).toSet()
        val codes = if (primary == "en" && languages.codes.isEmpty() && !languages.multiAudio) setOf("en") else languages.codes
        return when {
            primary in codes -> 30.0
            codes.any { it in secondary } -> 20.0
            languages.multiAudio && codes.isEmpty() -> 8.0
            codes.isNotEmpty() -> -25.0
            else -> 0.0
        }
    }

    private fun preferredMatch(languages: SmartStreamLanguages, preferred: List<String>): String? =
        preferred.firstOrNull { it in languages.codes }

    private fun reasons(
        info: SmartStreamInfo,
        device: SmartDeviceProfile,
        target: SmartTarget,
        runtimeSeconds: Int,
    ): List<SmartReason> = buildList {
        preferredMatch(info.languages, target.languages)?.let { add(SmartReason.PreferredLanguage(it)) }
        when (info.instant) {
            SmartInstant.YES -> add(SmartReason.Instant)
            SmartInstant.NO -> add(SmartReason.NotInstant)
            SmartInstant.UNKNOWN -> Unit
        }
        info.effectiveResolutionLabel?.let { label ->
            val lines = info.effectiveLines ?: 0
            if (lines > target.lines) {
                add(SmartReason.SharpestForScreen(label, device.videoLines))
            } else {
                add(SmartReason.SharpestWithinLimit(label))
            }
        }
        when (info.codec) {
            SmartCodec.HEVC -> if (device.screen.hevcHardware) add(SmartReason.DecodedByChip("HEVC"))
            SmartCodec.H264 -> add(SmartReason.H264Smooth)
            SmartCodec.AV1 -> if (device.screen.av1Hardware) add(SmartReason.DecodedByChip("AV1"))
            else -> Unit
        }
        if (info.hdr != null && info.hdr in device.screen.hdrFormats) add(SmartReason.HdrShown(info.hdr.label))
        if ((info.effectiveLines ?: 0) >= 2160 && device.memoryTier == SmartMemoryTier.AMPLE) {
            add(SmartReason.EnoughMemory(device.memoryLabel))
        }
        if (device.maxComfortableLines < 2160 || device.memoryTier != SmartMemoryTier.AMPLE) {
            val effective = info.effectiveLines
            if (effective != null && effective <= 1080) add(SmartReason.KeptTo1080)
        }
        info.sizeBytes?.takeIf { isSensibleSize(info, target, runtimeSeconds) }?.let { size ->
            add(SmartReason.SensibleSize(formatSmartSize(size), device.onWifi))
        }
    }

    /**
     * Comparador da escolha automática: faixas da Frente 4 por fora,
     * comparador vigente (legado/criterios da Frente 2) por dentro. Sem
     * ordem personalizada, o grupo de áudio vem antes do teto (áudio
     * primeiro é regra vigente); personalizado, os criterios do usuário
     * mandam depois do teto/regras que ele mesmo ligou. Nada coube no
     * teto: menor estimada que serve no lugar da faixa do teto.
     */
    private fun autoPlayComparator(
        settings: SmartStreamSettings,
        target: SmartTarget,
        runtimeSeconds: Int,
        capMbps: Double?,
        noneFitsCap: Boolean,
    ): Comparator<SmartRankedStream> {
        var cmp = compareByDescending<SmartRankedStream> { autoPlayDubbedTier(it.info, settings) }
        if (!settings.hasCustomOrder) {
            cmp = cmp.thenByDescending { audioTier(it.info, target.languages) }
        }
        if (settings.preciseProbeBeforeAutoPlay) {
            // Quem falhou na sondagem precisa (ou é do mesmo addon de
            // quem falhou, sem prova própria) vai pra trás de qualquer
            // candidato distinto não tentado/provado, dentro do grupo
            // de áudio: qualidade declarada não segura o topo de fonte
            // que já provou não responder.
            cmp = cmp.thenByDescending { !it.probeFailed }
        }
        cmp = if (noneFitsCap) {
            cmp.thenBy { estimatedStreamMbps(it.info, runtimeSeconds) ?: Double.MAX_VALUE }
        } else {
            cmp.thenByDescending { autoPlayCapTier(it.info, runtimeSeconds, capMbps) }
        }
        cmp = cmp.thenByDescending { autoPlayQualityRangeTier(it.info, settings) }
        return cmp.then(comparator(settings, target, SmartSortMode.BEST_MATCH))
    }

    /**
     * Ordenação da escolha automática (autoplay inteligente, próximo
     * episódio, fallback em falha dura, candidata do aviso de buffering).
     *
     * Frente 4 — conexão e regras do perfil entram como faixas de
     * preferência, sem duplicar ranking e sem virar filtro: "só dublado"
     * (opt-in) na frente, depois o grupo de áudio de sempre, depois quem
     * cabe no teto de Mbps (configurado e/ou velocidade medida fresca) e
     * faixa de qualidade mínima/máxima; depois manda o comparador vigente
     * (legado ou criterios personalizados da Frente 2, com a prioridade
     * de addon dela — addon preferido nao duplica). Com tudo desligado
     * (padrão), as faixas novas empatam e a ordem é exatamente a atual.
     *
     * Se nenhuma fonte couber no teto com prova, dentro do grupo de áudio
     * ganha a menor estimada que serve (tamanho desconhecido depois das
     * conhecidas) e [SmartAutoPlayRanking.capExceeded] avisa quem chama —
     * a fonte toca do mesmo jeito, nunca travar sem tocar.
     */
    fun rankForAutoPlay(
        streams: List<StreamItem>,
        settings: SmartStreamSettings,
        device: SmartDeviceProfile,
        debridEnabled: Boolean,
        runtimeSeconds: Int,
        preferredBingeGroup: String? = null,
        measuredMbps: Double? = ConnectionSpeedStore.measuredMbps(),
        preferredLanguages: List<String>? = null,
    ): SmartAutoPlayRanking {
        val bingeGroup = preferredBingeGroup?.trim()?.takeIf { it.isNotEmpty() }
        val runtime = runtimeSeconds
        val target = target(device, settings).let { base ->
            if (preferredLanguages == null) base else base.copy(languages = preferredLanguages)
        }
        val capMbps = effectiveAutoPlayCapMbps(settings, measuredMbps)
        // Addons com fonte que falhou na sondagem precisa: as outras
        // fontes deles sem prova própria também rebaixam (era o Veyra
        // Cinema tentado 3x, variante atrás de variante, 2026-12-26).
        val probeFailedAddons = if (settings.preciseProbeBeforeAutoPlay) {
            streams.filter { StreamQualityProbe.probeFailed(it) }
                .map { it.addonName }
                .toSet()
        } else {
            emptySet()
        }
        val candidates = streams
            .filter { it.isSelectableForPlayback(debridEnabled) }
            .mapIndexed { index, stream ->
                val info = SmartStreamQuality.cached(stream)
                    .withVerified(
                        StreamQualityProbe.verifiedLines(stream),
                        StreamQualityProbe.measuredMbps(stream),
                    )
                val bingeBonus = if (bingeGroup != null && stream.behaviorHints.bingeGroup == bingeGroup) BINGE_GROUP_BONUS else 0.0
                SmartRankedStream(
                    stream, info, score(info, device, target, runtime, settings.preciseProbeBeforeAutoPlay) + bingeBonus, index,
                    stream.compatibility(info),
                    transport = if (settings.hasCustomOrder) stream.transport() else null,
                    probeFailed = settings.preciseProbeBeforeAutoPlay &&
                        StreamQualityProbe.verifiedLines(stream) == null &&
                        (StreamQualityProbe.probeFailed(stream) ||
                            stream.addonName in probeFailedAddons),
                )
            }
            .filter { matches(it.info, settings.filters.copy(hideLowQuality = true)) }
            .let { all -> all.filter { it.info.instant != SmartInstant.NO }.ifEmpty { all } }
        // So-PT/ocultar manual valem pra escolha automatica: escondida so
        // entra se nao houver nenhuma visivel (quem toca avisa). O teto de
        // Mbps (Frente 4) ordena dentro do pool que sobrou.
        val (visibleCandidates, hiddenCandidates) = candidates.partition { rankedStream ->
            !StreamVisibility.isHidden(rankedStream.stream, rankedStream.info, settings)
        }
        val onlyHidden = visibleCandidates.isEmpty() && hiddenCandidates.isNotEmpty()
        val pool = if (onlyHidden) hiddenCandidates else visibleCandidates
        val noneFitsCap = capMbps != null && pool.isNotEmpty() &&
            pool.none { autoPlayCapTier(it.info, runtime, capMbps) == 2 }
        val ranked = pool.sortedWith(
            autoPlayComparator(settings, target, runtime, capMbps, noneFitsCap),
        )
        val best = ranked.firstOrNull()
        val bestEstimatedMbps = best?.let { estimatedStreamMbps(it.info, runtime) }
        val capExceeded = capMbps != null && bestEstimatedMbps != null && bestEstimatedMbps > capMbps
        val goodEnough = best != null &&
            !capExceeded &&
            best.compatibility != StreamCompatibility.WONT_PLAY &&
            best.info.instant == SmartInstant.YES &&
            ((if (settings.preciseProbeBeforeAutoPlay) perceivedLines(best.info) else best.info.effectiveLines) ?: 0) >=
            minOf(target.lines, device.maxComfortableLines) &&
            isCompressionGoodEnough(best.info, target, runtime)
        val weakFallback = settings.preciseProbeBeforeAutoPlay && best != null &&
            (best.probeFailed ||
                ((perceivedLines(best.info) ?: Int.MAX_VALUE) <= 480 &&
                    pool.any { candidate ->
                        candidate.probeFailed &&
                            (candidate.info.effectiveLines ?: 0) > 480
                    }))
        return SmartAutoPlayRanking(
            ranked = ranked,
            goodEnough = goodEnough,
            onlyHidden = onlyHidden,
            capMbps = capMbps,
            capExceeded = capExceeded,
            weakFallback = weakFallback,
        )
    }

    /**
     * Lista exibida + "Reproduzir a melhor" (Enhanced cde1036 adaptado):
     * sem allState — a melhor sai da lista que a pessoa esta vendo
     * (filtro de addon, filtros Smart e escondidas ja aplicados), pelo
     * comparador BEST_MATCH vigente (audio/prova/criterios; compressao
     * so dentro do score). Primeiro playable nao-lowQuality se houver;
     * so lowQuality playable, ela mesma. A lista nao reordena alem do
     * modo escolhido e unplayable nao afunda: quem nao toca so fica fora
     * da escolha da melhor, nao da lista.
     */
    fun compute(
        listState: StreamsUiState,
        settings: SmartStreamSettings,
        device: SmartDeviceProfile,
        debridEnabled: Boolean,
        runtimeSeconds: Int,
    ): SmartStreamsResult {
        val runtime = runtimeSeconds
        val target = target(device, settings)
        fun infoOf(stream: StreamItem): SmartStreamInfo =
            SmartStreamQuality.cached(stream).withVerified(
                StreamQualityProbe.verifiedLines(stream),
                StreamQualityProbe.measuredMbps(stream),
            )

        val filters = settings.filters
        val smartFilteredGroups = listState.groups.map { group ->
            group.copy(streams = group.streams.filter { matches(infoOf(it), filters) })
        }
        val hiddenResult = filterHiddenGroups(smartFilteredGroups, settings, ::infoOf)
        val filteredState = listState.copy(groups = hiddenResult.groups)
        val total = listState.filteredGroups.sumOf { it.streams.size }
        val shown = filteredState.filteredGroups.sumOf { it.streams.size }

        val ranked = filteredState.filteredGroups.flatMap { it.streams }.mapIndexed { index, stream ->
            val info = infoOf(stream)
            SmartRankedStream(
                stream, info, score(info, device, target, runtime, settings.preciseProbeBeforeAutoPlay), index,
                stream.compatibility(info),
                transport = if (settings.hasCustomOrder) stream.transport() else null,
            )
        }
        val sortedStreams = if (settings.sortMode == SmartSortMode.ADDON_ORDER) {
            null
        } else {
            sorted(ranked, settings, settings.sortMode, target).map { it.stream }
        }

        val playable = ranked.filter { it.stream.isSelectableForPlayback(debridEnabled) }
        val decent = playable.filterNot { it.info.isLowQuality }.ifEmpty { playable }
        val top = decent.minWithOrNull(comparator(settings, target, SmartSortMode.BEST_MATCH))
        val best = top?.let { SmartPick(it.stream, it.info, reasons(it.info, device, target, runtime)) }

        return SmartStreamsResult(
            listState = filteredState,
            sortedStreams = sortedStreams,
            best = best,
            shownCount = shown,
            totalCount = total,
            emptyBecauseOfFilters = total > 0 && shown == 0,
            hiddenCount = hiddenResult.hiddenCount,
            showingHiddenOnly = hiddenResult.showingHiddenOnly,
            bestIsHidden = top != null &&
                StreamVisibility.isHidden(top.stream, top.info, settings),
        )
    }
}
