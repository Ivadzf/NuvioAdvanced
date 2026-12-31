package com.nuvio.app.features.streams

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class SmartSortMode {
    BEST_MATCH,
    HIGHEST_QUALITY,
    SMALLEST_FILE,
    LARGEST_FILE,
    ADDON_ORDER,
}

/**
 * Criterios de ordenacao arrastaveis (Frente 2, ideia adaptada do Origin/
 * BetterStremio): a ordem da lista e a ordem em que cada criterio desempata.
 * O padrao abaixo reproduz a cadeia atual (audio, compatibilidade,
 * qualidade provada, pontuacao); enquanto o usuario nao personaliza nada
 * (criterios no padrao e nenhuma prioridade de addon), o ranking usa o
 * comparador legado verbatim, sem os criterios novos entrarem nem como
 * desempate final.
 */
internal enum class SmartSortCriterion {
    AUDIO_GROUP,
    ADDON_PRIORITY,
    COMPATIBILITY,
    QUALITY,
    SMART_SCORE,
    INSTANT,
    TRANSPORT,
    SIZE_SEEDS,
}

internal val DEFAULT_SMART_CRITERIA_ORDER: List<SmartSortCriterion> = listOf(
    SmartSortCriterion.AUDIO_GROUP,
    SmartSortCriterion.ADDON_PRIORITY,
    SmartSortCriterion.COMPATIBILITY,
    SmartSortCriterion.QUALITY,
    SmartSortCriterion.SMART_SCORE,
    SmartSortCriterion.INSTANT,
    SmartSortCriterion.TRANSPORT,
    SmartSortCriterion.SIZE_SEEDS,
)

/** Completa criterios faltantes (payload antigo/futuro) no fim, sem duplicar. */
internal fun List<SmartSortCriterion>.normalizedCriteriaOrder(): List<SmartSortCriterion> {
    val present = distinct()
    return present + DEFAULT_SMART_CRITERIA_ORDER.filter { it !in present }
}

/**
 * Modo de espera da reproducao automatica (Frente 2). CURRENT e o
 * comportamento de hoje exato: decide quando todos responderam ou quando o
 * tempo limite configurado estoura. WAIT_ALL ignora o limite curto e espera
 * todos os addons (teto de 12 s, ou o limite do usuario se for maior).
 * FIRST_GOOD comeca na primeira fonte que ja serve (smart: boa o bastante
 * pro aparelho; classico: primeira que o seletor aceita), sem esperar o resto.
 */
internal enum class SmartWaitMode {
    CURRENT,
    WAIT_ALL,
    FIRST_GOOD,
}

internal enum class SmartResolutionLimit {
    AUTO,
    P1080,
    P4K,
}

internal enum class SmartMobileData {
    SAVE_DATA,
    BEST_QUALITY,
}

/**
 * Perfil de qualidade (Enhanced): quanto a compressao pesa dentro do score.
 * EFFICIENCY = sweet-spot antigo; BALANCED (padrao) = qualidade plena sem
 * arquivo gigante; MAXIMUM = bonus por bitrate acima do pleno. So mexe no
 * score: nunca cruza grupo de audio, compatibilidade, prova nem o modo
 * Maior qualidade.
 */
internal enum class SmartQualityProfile {
    EFFICIENCY,
    BALANCED,
    MAXIMUM,
}

internal enum class SmartHdrFilter(val label: String) {
    DOLBY_VISION("Dolby Vision"),
    HDR10("HDR10 / HDR10+"),
    SDR("SDR"),
}

internal data class SmartStreamFilters(
    val resolutions: Set<SmartResolution> = emptySet(),
    val hdr: Set<SmartHdrFilter> = emptySet(),
    val codecs: Set<SmartCodec> = emptySet(),
    val audio: Set<SmartAudio> = emptySet(),
    val sources: Set<SmartSource> = emptySet(),
    val maxSizeGb: Int? = null,
    val instantOnly: Boolean = false,
    val hideLowQuality: Boolean = true,
) {
    val activeCount: Int
        get() = resolutions.size + hdr.size + codecs.size + audio.size + sources.size +
            (if (maxSizeGb != null) 1 else 0) + (if (instantOnly) 1 else 0) + (if (!hideLowQuality) 1 else 0)
}

internal data class SmartStreamSettings(
    val sortMode: SmartSortMode = SmartSortMode.BEST_MATCH,
    val rememberChoices: Boolean = true,
    val filters: SmartStreamFilters = SmartStreamFilters(),
    val resolutionLimit: SmartResolutionLimit = SmartResolutionLimit.AUTO,
    val mobileData: SmartMobileData = SmartMobileData.SAVE_DATA,
    /** Perfil de qualidade; preferencia fixa igual limit/mobile. */
    val qualityProfile: SmartQualityProfile = SmartQualityProfile.BALANCED,
    val autoPlay: Boolean = false,
    val smartSorting: Boolean = true,
    /** Sondar a resolução real das primeiras fontes (Lote 3). */
    val verifyRealQuality: Boolean = true,
    /** Ordem dos criterios de ordenacao (Frente 2); padrao = cadeia atual. */
    val criteriaOrder: List<SmartSortCriterion> = DEFAULT_SMART_CRITERIA_ORDER,
    /**
     * Prioridade de addon (Frente 2): ids de manifest na ordem do usuario,
     * primeiro = topo. Vazio = nenhuma prioridade (comportamento atual).
     * Id de manifest, nao a URL: sobrevive a troca de link do addon e casa
     * instalacoes duplicadas do mesmo addon.
     */
    val addonPriority: List<String> = emptyList(),
    /** Modo de espera da reproducao automatica (Frente 2). */
    val waitMode: SmartWaitMode = SmartWaitMode.CURRENT,
    /**
     * Filtro "so PT" (Frente 3): esconde fonte com idioma declarado
     * nao-PT; sem rotulo e MULTI/dual sempre ficam. Preferencia fixa do
     * perfil, fora do "lembrar escolhas" da tela.
     */
    val onlyPortuguese: Boolean = false,
    /** So dublado / so legendado (2026-12-27); ANY = comportamento atual. */
    val audioKindFilter: StreamAudioKindFilter = StreamAudioKindFilter.ANY,
    /** So diretas HTTP / so P2P (2026-12-27); ANY = comportamento atual. */
    val transportFilter: StreamTransportFilter = StreamTransportFilter.ANY,
    /** Ocultar manual por addon/qualidade declarada/transporte/texto. */
    val hideRules: StreamHideRules = StreamHideRules(),
    /**
     * Autoplay ciente da conexão (Frente 4), por perfil (o storage já é
     * profile-scoped no Android). Padrão tudo desligado = comportamento
     * atual, maior qualidade no VOD. Regras são preferência na ordenação,
     * nunca exclusão: sem fonte que caiba, a melhor que serve toca.
     */
    /** Teto de Mbps estimado da fonte no autoplay; null = sem teto. */
    val autoPlayMaxMbps: Int? = null,
    /** Usar a última velocidade medida (teste/playback) como teto. */
    val autoPlayUseMeasuredSpeed: Boolean = false,
    /** Preferir só dublado/dual no autoplay. */
    val autoPlayDubbedOnly: Boolean = false,
    /** Qualidade mínima preferida no autoplay (linhas); null = qualquer. */
    val autoPlayMinLines: Int? = null,
    /** Qualidade máxima preferida no autoplay (linhas); null = qualquer. */
    val autoPlayMaxLines: Int? = null,
    /** Addon preferido = prioridade de addon da Frente 2, via comparador. */
    /**
     * Play direto (Lote 2, Frente 1), por perfil: true = Reproduzir
     * automaticamente (escolha inteligente respeitando teto/regras/
     * filtros/ordenação do Lote 1), false = Escolher fonte na lista
     * (suprime o autoplay do play direto, sem mexer no próximo episódio
     * nem no baixado). Null = nunca mexeu nesta opção: vale o
     * comportamento atual (modo de seleção automática configurado),
     * pra quem já tinha autoplay ligado não perder nada no upgrade.
     */
    val directPlayAuto: Boolean? = null,
    /**
     * Sondagem precisa antes da escolha automática (Lote 2, Frente 2),
     * por perfil, desligada por padrão: mede qualidade/bitrate reais das
     * primeiras candidatas (teto fixo de fontes e de tempo, ver
     * DirectPlayAutoPlay) antes de escolher. Falha/timeout/cancelar
     * escolhe com o que já tem — nunca trava o play.
     */
    val preciseProbeBeforeAutoPlay: Boolean = false,
) {
    /** So personalizou de verdade quem mexeu nos criterios ou na prioridade. */
    val hasCustomOrder: Boolean
        get() = criteriaOrder.normalizedCriteriaOrder() != DEFAULT_SMART_CRITERIA_ORDER ||
            addonPriority.isNotEmpty()

    /** Filtros + so-PT + regras de ocultar, pro selo do botao Filtros. */
    val activeFilterCount: Int
        get() = filters.activeCount + (if (onlyPortuguese) 1 else 0) + hideRules.activeCount +
            (if (audioKindFilter != StreamAudioKindFilter.ANY) 1 else 0) +
            (if (transportFilter != StreamTransportFilter.ANY) 1 else 0)
}

internal expect object SmartStreamSettingsStorage {
    fun load(): String?
    fun save(value: String)
}

internal object SmartStreamSettingsRepository {
    private val _state = MutableStateFlow(decode(runCatching { SmartStreamSettingsStorage.load() }.getOrNull()))
    val state: StateFlow<SmartStreamSettings> = _state.asStateFlow()

    fun update(transform: (SmartStreamSettings) -> SmartStreamSettings) {
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        runCatching { SmartStreamSettingsStorage.save(encode(next)) }
    }

    /** A chave de storage ja e por perfil; sem reler, o estado vazava entre perfis. */
    fun onProfileChanged() {
        _state.value = decode(runCatching { SmartStreamSettingsStorage.load() }.getOrNull())
    }

    /** Volta criterios, prioridade de addon e espera pro padrao atual. */
    fun resetCustomOrder() {
        update {
            it.copy(
                criteriaOrder = DEFAULT_SMART_CRITERIA_ORDER,
                addonPriority = emptyList(),
                waitMode = SmartWaitMode.CURRENT,
            )
        }
    }

    fun onStreamsScreenClosed() {
        val current = _state.value
        if (current.rememberChoices) return
        // So-PT e ocultar manual sao preferencia fixa do perfil: nao resetam
        // junto da ordenacao/filtros da tela.
        update { it.copy(sortMode = SmartSortMode.BEST_MATCH, filters = SmartStreamFilters()) }
    }

    internal fun encode(settings: SmartStreamSettings): String {
        val keepChoices = settings.rememberChoices
        val sort = if (keepChoices) settings.sortMode else SmartSortMode.BEST_MATCH
        val f = if (keepChoices) settings.filters else SmartStreamFilters()
        return listOf(
            "sort=${sort.name}",
            "remember=${if (settings.rememberChoices) 1 else 0}",
            "limit=${settings.resolutionLimit.name}",
            "mobile=${settings.mobileData.name}",
            "quality=${settings.qualityProfile.name}",
            "auto=${if (settings.autoPlay) 1 else 0}",
            "smartsort=${if (settings.smartSorting) 1 else 0}",
            "verifyq=${if (settings.verifyRealQuality) 1 else 0}",
            "criteria=${settings.criteriaOrder.normalizedCriteriaOrder().joinToString(",") { it.name }}",
            "addonprio=${settings.addonPriority.joinToString(",")}",
            "wait=${settings.waitMode.name}",
            "res=${f.resolutions.joinToString(",") { it.name }}",
            "hdr=${f.hdr.joinToString(",") { it.name }}",
            "codec=${f.codecs.joinToString(",") { it.name }}",
            "audio=${f.audio.joinToString(",") { it.name }}",
            "source=${f.sources.joinToString(",") { it.name }}",
            "maxgb=${f.maxSizeGb ?: ""}",
            "instant=${if (f.instantOnly) 1 else 0}",
            "lowq=${if (f.hideLowQuality) 1 else 0}",
            "onlypt=${if (settings.onlyPortuguese) 1 else 0}",
            "audiokind=${settings.audioKindFilter.name}",
            "transportonly=${settings.transportFilter.name}",
            "hideaddons=${settings.hideRules.addonNames.joinToString(",") { encodeValue(it) }}",
            "hidequal=${settings.hideRules.qualities.joinToString(",") { it.name }}",
            "hidetransport=${settings.hideRules.transports.joinToString(",") { it.name }}",
            "hidetext=${encodeValue(settings.hideRules.nameContains)}",
            "capmbps=${settings.autoPlayMaxMbps ?: ""}",
            "usemeasured=${if (settings.autoPlayUseMeasuredSpeed) 1 else 0}",
            "dubbedonly=${if (settings.autoPlayDubbedOnly) 1 else 0}",
            "minlines=${settings.autoPlayMinLines ?: ""}",
            "maxlines=${settings.autoPlayMaxLines ?: ""}",
            "directplay=${when (settings.directPlayAuto) { true -> "1"; false -> "0"; null -> "" }}",
            "preciseprobe=${if (settings.preciseProbeBeforeAutoPlay) 1 else 0}",
        ).joinToString(";")
    }

    internal fun decode(value: String?): SmartStreamSettings {
        if (value.isNullOrBlank()) return SmartStreamSettings()
        val map = value.split(';').mapNotNull { part ->
            val index = part.indexOf('=')
            if (index <= 0) null else part.substring(0, index) to part.substring(index + 1)
        }.toMap()
        return SmartStreamSettings(
            sortMode = enumOr(map["sort"], SmartSortMode.BEST_MATCH),
            rememberChoices = map["remember"] != "0",
            resolutionLimit = enumOr(map["limit"], SmartResolutionLimit.AUTO),
            mobileData = enumOr(map["mobile"], SmartMobileData.SAVE_DATA),
            // Payload antigo sem quality= cai no padrao BALANCED.
            qualityProfile = enumOr(map["quality"], SmartQualityProfile.BALANCED),
            autoPlay = map["auto"] == "1",
            smartSorting = map["smartsort"] != "0",
            verifyRealQuality = map["verifyq"] != "0",
            criteriaOrder = criteriaOrder(map["criteria"]),
            addonPriority = addonPriority(map["addonprio"]),
            waitMode = enumOr(map["wait"], SmartWaitMode.CURRENT),
            autoPlayMaxMbps = map["capmbps"]?.toIntOrNull()?.takeIf { it > 0 },
            autoPlayUseMeasuredSpeed = map["usemeasured"] == "1",
            autoPlayDubbedOnly = map["dubbedonly"] == "1",
            autoPlayMinLines = map["minlines"]?.toIntOrNull()?.takeIf { it > 0 },
            autoPlayMaxLines = map["maxlines"]?.toIntOrNull()?.takeIf { it > 0 },
            directPlayAuto = when (map["directplay"]) {
                "1" -> true
                "0" -> false
                else -> null
            },
            preciseProbeBeforeAutoPlay = map["preciseprobe"] == "1",
            filters = SmartStreamFilters(
                resolutions = enumSet<SmartResolution>(map["res"]),
                hdr = enumSet<SmartHdrFilter>(map["hdr"]),
                codecs = enumSet<SmartCodec>(map["codec"]),
                audio = enumSet<SmartAudio>(map["audio"]),
                sources = enumSet<SmartSource>(map["source"]),
                maxSizeGb = map["maxgb"]?.toIntOrNull(),
                instantOnly = map["instant"] == "1",
                hideLowQuality = map["lowq"] != "0",
            ),
            onlyPortuguese = map["onlypt"] == "1",
            audioKindFilter = enumOr(map["audiokind"], StreamAudioKindFilter.ANY),
            transportFilter = enumOr(map["transportonly"], StreamTransportFilter.ANY),
            hideRules = StreamHideRules(
                addonNames = map["hideaddons"]
                    ?.split(',')
                    ?.map { decodeValue(it).trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.take(MAX_HIDDEN_ADDONS)
                    ?.toSet()
                    ?: emptySet(),
                qualities = enumSet<SmartResolution>(map["hidequal"]),
                transports = enumSet<StreamTransportKind>(map["hidetransport"]),
                nameContains = decodeValue(map["hidetext"].orEmpty()).take(MAX_HIDE_TEXT_LENGTH),
            ),
        )
    }

    private const val MAX_HIDDEN_ADDONS = 40
    private const val MAX_HIDE_TEXT_LENGTH = 80

    // Nome de addon/texto livre pode conter os separadores do formato
    // (; = ,): escapar so esses e o proprio % mantem o resto legivel.
    private fun encodeValue(value: String): String = buildString {
        value.forEach { char ->
            when (char) {
                '%' -> append("%25")
                ';' -> append("%3B")
                '=' -> append("%3D")
                ',' -> append("%2C")
                '\n' -> append("%0A")
                '\r' -> append("%0D")
                else -> append(char)
            }
        }
    }

    private fun decodeValue(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            val hex = if (char == '%' && index + 2 < value.length) {
                value.substring(index + 1, index + 3)
            } else {
                null
            }
            val decoded = hex?.toIntOrNull(16)?.toChar()
            if (decoded != null) {
                out.append(decoded)
                index += 3
            } else {
                out.append(char)
                index++
            }
        }
        return out.toString()
    }

    private fun criteriaOrder(value: String?): List<SmartSortCriterion> {
        if (value.isNullOrBlank()) return DEFAULT_SMART_CRITERIA_ORDER
        val names = value.split(',').map { it.trim() }
        return SmartSortCriterion.entries
            .filter { it.name in names }
            .sortedBy { names.indexOf(it.name) }
            .normalizedCriteriaOrder()
    }

    private fun addonPriority(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && ';' !in it && '=' !in it }
            .distinct()
            .take(50)
    }

    private inline fun <reified T : Enum<T>> enumOr(value: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == value } ?: fallback

    private inline fun <reified T : Enum<T>> enumSet(value: String?): Set<T> {
        if (value.isNullOrBlank()) return emptySet()
        val names = value.split(',').toSet()
        return enumValues<T>().filter { it.name in names }.toSet()
    }
}
