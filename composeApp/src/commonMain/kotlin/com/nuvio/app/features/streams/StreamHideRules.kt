package com.nuvio.app.features.streams

import com.nuvio.app.features.kids.KidsModeRepository

/**
 * Filtros de fontes (Lote 1, frente 3): "so PT" + ocultar manual estilo
 * NuvioTV Cinema. Regra de ouro do Davi: nunca esconder sem prova — fonte
 * sem idioma declarado, MULTI/dual e fonte sem qualidade/transporte
 * declarado sempre ficam. Padrao desligado = comportamento atual.
 *
 * As regras sao preferencia fixa do perfil (persistidas junto das
 * configuracoes Smart, fora do "lembrar escolhas" da tela): valem pra
 * lista e pra escolha automatica (autoplay/smart/fallback). Se so houver
 * fonte escondida, a escolha automatica usa a escondida e avisa, em vez
 * de travar sem tocar nada.
 */
internal data class StreamHideRules(
    /** Addons ocultos pelo nome exibido (comparacao sem caixa). */
    val addonNames: Set<String> = emptySet(),
    /** Qualidades declaradas ocultas; sem declaracao, a fonte fica. */
    val qualities: Set<SmartResolution> = emptySet(),
    /** Transportes ocultos; sem transporte classificavel, a fonte fica. */
    val transports: Set<StreamTransportKind> = emptySet(),
    /** Texto que, se aparecer no nome/titulo/descricao, oculta a fonte. */
    val nameContains: String = "",
) {
    val isActive: Boolean
        get() = addonNames.isNotEmpty() || qualities.isNotEmpty() ||
            transports.isNotEmpty() || nameContains.isNotBlank()

    val activeCount: Int
        get() = addonNames.size + qualities.size + transports.size +
            (if (nameContains.isNotBlank()) 1 else 0)
}

/** Baldes de transporte pra UI: Debrid e Usenet agrupam os subtipos do selo. */
internal enum class StreamTransportBucket(val kinds: Set<StreamTransportKind>) {
    HTTPS(setOf(StreamTransportKind.HTTPS)),
    HTTP(setOf(StreamTransportKind.HTTP)),
    P2P(setOf(StreamTransportKind.P2P)),
    DEBRID(
        setOf(
            StreamTransportKind.DEBRID_READY,
            StreamTransportKind.DEBRID_DOWNLOAD,
            StreamTransportKind.DEBRID,
        ),
    ),
    USENET(setOf(StreamTransportKind.USENET, StreamTransportKind.NNTP)),
    YOUTUBE(setOf(StreamTransportKind.YOUTUBE)),
    EXTERNAL(setOf(StreamTransportKind.EXTERNAL)),
}

/**
 * "So dublado" / "so legendado" (ideia de usuario, 2026-12-27): filtro
 * explicito de exibicao. Dublado mantem DUBBED e DUAL (dual tem audio PT);
 * legendado mantem so SUBTITLED. Sem rotulo (UNKNOWN/ORIGINAL) nao e
 * nenhum dos dois e sai — se so houver escondida, a regra geral mostra/
 * toca com aviso em vez de travar.
 */
internal enum class StreamAudioKindFilter { ANY, DUBBED_ONLY, SUBTITLED_ONLY }

/**
 * "So diretas HTTP" / "so P2P": direta = HTTPS/HTTP e debrid ja em cache
 * (toca direto); P2P = torrent. Usenet/YouTube/externo/sem transporte
 * saem dos dois. Mesma rede de seguranca do filtro de audio.
 */
internal enum class StreamTransportFilter { ANY, DIRECT_ONLY, P2P_ONLY }

internal object StreamVisibility {

    fun isActive(settings: SmartStreamSettings): Boolean =
        settings.onlyPortuguese || settings.hideRules.isActive || kidsOnlyPortuguese() ||
            settings.audioKindFilter != StreamAudioKindFilter.ANY ||
            settings.transportFilter != StreamTransportFilter.ANY

    /**
     * Pack "so PT" do modo infantil (Frente 5): mesma regra do filtro
     * do Lote 1, valendo pra lista e pra escolha automatica enquanto
     * o modo esta ligado, sem mexer na preferencia salva do perfil.
     */
    private fun kidsOnlyPortuguese(): Boolean {
        KidsModeRepository.ensureLoaded()
        val config = KidsModeRepository.state.value.config
        return config.isActive && config.onlyPortuguesePack
    }

    /**
     * "So PT": esconde so quem declara idioma e nenhum deles e portugues.
     * Sem idioma declarado fica; MULTI/dual fica (pode ter PT dentro);
     * Dublado/Dual/Legendado declarados ficam (cartao PT, mesmo quando o
     * idioma lido e o do audio original, ex.: "Legendado" com EN).
     */
    fun hiddenByOnlyPortuguese(info: SmartStreamInfo): Boolean {
        val languages = info.languages
        if (languages.codes.isEmpty()) return false
        if ("pt" in languages.codes) return false
        if (languages.multiAudio) return false
        return when (info.audioKind) {
            SmartAudioKind.DUBBED,
            SmartAudioKind.DUAL,
            SmartAudioKind.SUBTITLED -> false
            SmartAudioKind.ORIGINAL,
            SmartAudioKind.UNKNOWN -> true
        }
    }

    fun hiddenByRules(stream: StreamItem, info: SmartStreamInfo, rules: StreamHideRules): Boolean {
        if (!rules.isActive) return false
        if (rules.addonNames.any { it.equals(stream.addonName.trim(), ignoreCase = true) }) return true
        val declared = info.resolution
        if (declared != null && declared in rules.qualities) return true
        val kind = stream.transport()?.kind
        if (kind != null && kind in rules.transports) return true
        val needle = rules.nameContains.trim()
        if (needle.isNotEmpty()) {
            val haystack = listOfNotNull(stream.name, stream.title, stream.description)
                .joinToString(" ")
            if (haystack.contains(needle, ignoreCase = true)) return true
        }
        return false
    }

    fun hiddenByAudioKindFilter(info: SmartStreamInfo, filter: StreamAudioKindFilter): Boolean =
        when (filter) {
            StreamAudioKindFilter.ANY -> false
            StreamAudioKindFilter.DUBBED_ONLY -> info.audioKind != SmartAudioKind.DUBBED &&
                info.audioKind != SmartAudioKind.DUAL
            StreamAudioKindFilter.SUBTITLED_ONLY -> info.audioKind != SmartAudioKind.SUBTITLED
        }

    fun hiddenByTransportFilter(stream: StreamItem, filter: StreamTransportFilter): Boolean {
        if (filter == StreamTransportFilter.ANY) return false
        val kind = stream.transport()?.kind
        return when (filter) {
            StreamTransportFilter.ANY -> false
            StreamTransportFilter.DIRECT_ONLY -> kind != StreamTransportKind.HTTPS &&
                kind != StreamTransportKind.HTTP &&
                kind != StreamTransportKind.DEBRID_READY
            StreamTransportFilter.P2P_ONLY -> kind != StreamTransportKind.P2P
        }
    }

    fun isHidden(stream: StreamItem, info: SmartStreamInfo, settings: SmartStreamSettings): Boolean =
        ((settings.onlyPortuguese || kidsOnlyPortuguese()) &&
            hiddenByOnlyPortuguese(info)) ||
            hiddenByAudioKindFilter(info, settings.audioKindFilter) ||
            hiddenByTransportFilter(stream, settings.transportFilter) ||
            hiddenByRules(stream, info, settings.hideRules)

    fun isHidden(stream: StreamItem, settings: SmartStreamSettings): Boolean =
        isActive(settings) && isHidden(stream, SmartStreamQuality.cached(stream), settings)

    /**
     * Particiona em visiveis/escondidas. Pra escolha automatica: quem chama
     * usa [visible] e, se ela estiver vazia mas houver escondida, usa a
     * escondida avisando (nunca trava sem fonte).
     */
    fun partition(
        streams: List<StreamItem>,
        settings: SmartStreamSettings,
        infoOf: (StreamItem) -> SmartStreamInfo = { SmartStreamQuality.cached(it) },
    ): Pair<List<StreamItem>, List<StreamItem>> {
        if (!isActive(settings)) return streams to emptyList()
        return streams.partition { stream -> !isHidden(stream, infoOf(stream), settings) }
    }
}

/** Resultado de aplicar o filtro de escondidas numa lista agrupada. */
internal data class HiddenFilterResult(
    val groups: List<AddonStreamGroup>,
    val hiddenCount: Int,
    /** Todas as fontes eram escondidas: a lista mostra mesmo assim, com aviso. */
    val showingHiddenOnly: Boolean,
)

internal fun filterHiddenGroups(
    groups: List<AddonStreamGroup>,
    settings: SmartStreamSettings,
    infoOf: (StreamItem) -> SmartStreamInfo = { SmartStreamQuality.cached(it) },
): HiddenFilterResult {
    if (!StreamVisibility.isActive(settings)) {
        return HiddenFilterResult(groups = groups, hiddenCount = 0, showingHiddenOnly = false)
    }
    var hiddenCount = 0
    var visibleCount = 0
    val filtered = groups.map { group ->
        val visible = group.streams.filter { stream ->
            val hidden = StreamVisibility.isHidden(stream, infoOf(stream), settings)
            if (hidden) hiddenCount++ else visibleCount++
            !hidden
        }
        if (visible.size == group.streams.size) group else group.copy(streams = visible)
    }
    if (visibleCount == 0 && hiddenCount > 0) {
        // So ha fonte escondida: mostrar com aviso em vez de lista vazia.
        return HiddenFilterResult(groups = groups, hiddenCount = hiddenCount, showingHiddenOnly = true)
    }
    return HiddenFilterResult(groups = filtered, hiddenCount = hiddenCount, showingHiddenOnly = false)
}
