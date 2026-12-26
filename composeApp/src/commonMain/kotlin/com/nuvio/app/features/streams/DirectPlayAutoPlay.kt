package com.nuvio.app.features.streams

/**
 * Play direto + sondagem precisa (Lote 2, Frentes 1+2).
 *
 * Frente 1 — o play direto (botão Reproduzir, continuar assistindo) tem
 * opção explícita por perfil em Configurações → Reprodução → Seleção de
 * streams: "Reproduzir automaticamente" (escolha inteligente do
 * [SmartStreamRanking.rankForAutoPlay], respeitando teto de Mbps, regras,
 * só-PT/ocultar manual e a ordenação do Lote 1) ou "Escolher fonte na
 * lista" (padrão atual pra quem nunca ligou autoplay). A lista continua
 * acessível no automático: botão "Escolher fonte" na tela de carregamento
 * (e o segurar/manual que já existia nos detalhes). Baixado intacto: ele
 * toca antes desta escolha e não passa por aqui. Falha na escolha
 * automática cai pra lista com aviso — nunca trava.
 *
 * Quem nunca mexeu na opção nova ([SmartStreamSettings.directPlayAuto]
 * null) mantém exatamente o comportamento atual: o modo de seleção
 * automática já configurado (manual/primeira/regex/inteligente) manda no
 * play direto como hoje. Escolher "lista" suprime só o autoplay do play
 * direto; próximo episódio e fallback seguem com as regras deles.
 *
 * Frente 2 — sondagem precisa opcional (desligada por padrão): antes de
 * fechar a escolha automática inteligente, mede qualidade e bitrate
 * reais das primeiras candidatas reusando a sondagem existente
 * ([StreamQualityProbe], prova no segmento — RESOLUTION da master não é
 * prova) e o cache dela. Tetos fixos e documentados na descrição da
 * opção: no máximo [PRECISE_PROBE_MAX_SOURCES] fontes e
 * [PRECISE_PROBE_TIMEOUT_MS] de espera total, com progresso visível e
 * cancelável (cancelar = escolher com o que já foi medido). Falha ou
 * timeout de uma fonte não trava o play: ela só fica sem prova, como
 * hoje. O bitrate medido manda sobre a estimativa tamanho÷duração no
 * teto de Mbps e no score (ver estimatedStreamMbps).
 */

/** Teto de fontes sondadas antes da escolha automática precisa. */
internal const val PRECISE_PROBE_MAX_SOURCES = 8

/** Teto de espera total da sondagem precisa, em milissegundos. */
internal const val PRECISE_PROBE_TIMEOUT_MS = 15_000L

/**
 * O play direto reproduz automaticamente? A opção explícita do perfil
 * manda; sem ela (null), vale o que já estava configurado antes desta
 * opção existir (inteligente, primeira fonte ou regex configurada).
 */
internal fun effectiveDirectPlayAuto(
    directPlayAuto: Boolean?,
    smartAutoPlay: Boolean,
    mode: StreamAutoPlayMode,
    regexConfigured: Boolean,
): Boolean = directPlayAuto ?: when (mode) {
    StreamAutoPlayMode.MANUAL -> smartAutoPlay
    StreamAutoPlayMode.FIRST_STREAM -> true
    StreamAutoPlayMode.REGEX_MATCH -> smartAutoPlay || regexConfigured
}

/** "Escolher fonte na lista" explícito: suprime o autoplay do play direto. */
internal fun directPlayListOnly(settings: SmartStreamSettings): Boolean =
    settings.directPlayAuto == false

/**
 * Candidatas da sondagem precisa: o topo do ranking vigente (já com
 * filtros/ocultar/teto aplicados), só fontes diretas sondáveis, até o
 * teto fixo. Quem não é sondável (torrent, externo, debrid pendente)
 * continua elegível na escolha, só não entra na medição.
 */
internal fun preciseProbeCandidates(
    rankedStreams: List<StreamItem>,
    isProbeable: (StreamItem) -> Boolean,
    maxSources: Int = PRECISE_PROBE_MAX_SOURCES,
): List<StreamItem> = rankedStreams
    .filter(isProbeable)
    .distinctBy { it.playableDirectUrl }
    .take(maxSources.coerceAtLeast(0))
