package com.nuvio.app.features.privatehome

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Home privada (Lote 4, Frente 1, ideia do ReSeq): cofre por perfil com
 * PIN. Titulo que entra no cofre some da home normal, da busca, do
 * continuar assistindo, da biblioteca, dos catalogos, das recomendacoes
 * (For You, semelhantes, Discover/FlickPick), dos downloads e das
 * notificacoes de episodio — mesmo com a sessao destravada. Ele so
 * aparece dentro da home privada, depois do PIN.
 *
 * O cofre guarda identidade do titulo (chaves normalizadas + aliases),
 * nao copia historico/biblioteca: progresso e biblioteca continuam nos
 * repositorios de sempre e sao filtrados na exibicao fora do cofre,
 * igual ao modo infantil. Limite honesto: sincronizacao de conta e
 * trackers (Trakt/Simkl/etc.) continuam recebendo progresso/biblioteca
 * como antes; o cofre esconde neste aparelho/perfil, nao apaga o que ja
 * foi sincronizado nem impede o servico de registrar o que tocar.
 *
 * Desligado (padrao), nada filtra e o app e identico ao atual.
 */
@Serializable
internal data class PrivateHomeConfig(
    /** Cofre ligado neste perfil. So liga com PIN definido. */
    val enabled: Boolean = false,
    /** Salt hex do PIN; vazio = nenhum PIN definido ainda. */
    val pinSalt: String = "",
    /** Hash hex do PIN com o salt; o PIN em claro nunca e guardado. */
    val pinHash: String = "",
    /** Entrada por gesto: segurar o cartao do perfil nas configuracoes. */
    val gestureEnabled: Boolean = true,
    /**
     * Esconder a linha da home privada nas configuracoes (so o gesto
     * entra). Exige o gesto ligado, senao nao sobra entrada.
     */
    val hideSettingsEntry: Boolean = false,
    /** Travar de novo ao sair da home privada (padrao). */
    val lockOnLeave: Boolean = true,
    /** Erros seguidos de PIN (persiste: reiniciar nao zera a espera). */
    val failedPinAttempts: Int = 0,
    /** Ate quando o PIN fica em espera apos erros, epoch ms. */
    val pinLockedUntilEpochMs: Long = 0L,
) {
    val hasPin: Boolean get() = pinSalt.isNotBlank() && pinHash.isNotBlank()

    /** Escondendo de verdade: ligado e com PIN (sem PIN nunca liga). */
    val isActive: Boolean get() = enabled && hasPin
}

/**
 * Titulo no cofre. [keys] sao todas as identidades conhecidas dele
 * (IMDb, TMDB e o id do addon que o trouxe); qualquer superficie que
 * conheca uma delas reconhece o titulo como privado.
 */
@Serializable
internal data class PrivateHomeItem(
    val type: String,
    val id: String,
    val name: String,
    val poster: String? = null,
    val keys: Set<String> = emptySet(),
    val addedAtEpochMs: Long = 0L,
)

@Serializable
internal data class PrivateHomePayload(
    val config: PrivateHomeConfig = PrivateHomeConfig(),
    val items: List<PrivateHomeItem> = emptyList(),
)

private val privateHomeJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun encodePrivateHomePayload(payload: PrivateHomePayload): String =
    privateHomeJson.encodeToString(PrivateHomePayload.serializer(), payload)

internal fun decodePrivateHomePayload(raw: String?): PrivateHomePayload {
    if (raw.isNullOrBlank()) return PrivateHomePayload()
    return runCatching {
        privateHomeJson.decodeFromString(PrivateHomePayload.serializer(), raw)
    }.getOrDefault(PrivateHomePayload())
}

private val IMDB_ID_PATTERN = Regex("""tt\d{5,}""")

/** Tipo canonico: serie/TV/anime caem no mesmo balde dos dois lados. */
internal fun privateCanonicalType(type: String): String =
    when (type.trim().lowercase()) {
        "series", "tv", "show", "anime" -> "series"
        "movie", "film" -> "movie"
        else -> type.trim().lowercase()
    }

/**
 * Todas as chaves de identidade conhecidas de um titulo. O mesmo filme
 * pode chegar como tt..., tmdb:... ou id proprio do addon dependendo da
 * superficie; guardar todas as conhecidas e o que faz o filtro casar
 * na home, na busca, na biblioteca e no continuar assistindo.
 */
internal fun privateTitleKeys(
    type: String,
    id: String,
    imdbId: String? = null,
    tmdbId: Int? = null,
): Set<String> {
    val canonicalType = privateCanonicalType(type)
    val keys = mutableSetOf<String>()
    val cleanId = id.trim()
    if (cleanId.isNotBlank()) {
        keys += "id:$canonicalType:${cleanId.lowercase()}"
        IMDB_ID_PATTERN.find(cleanId.lowercase())?.value?.let { keys += "imdb:$it" }
        val tmdbFromId = cleanId.lowercase()
            .removePrefix("tmdb:")
            .takeIf { cleanId.lowercase().startsWith("tmdb:") }
            ?.toIntOrNull()
        if (tmdbFromId != null && tmdbFromId > 0) {
            keys += "tmdb:$canonicalType:$tmdbFromId"
        }
    }
    imdbId?.trim()?.lowercase()?.let { candidate ->
        IMDB_ID_PATTERN.find(candidate)?.value?.let { keys += "imdb:$it" }
    }
    if (tmdbId != null && tmdbId > 0) {
        keys += "tmdb:$canonicalType:$tmdbId"
    }
    return keys
}

/** Chaves do cofre inteiro (uniao dos aliases de cada titulo). */
internal fun privateVaultKeys(items: List<PrivateHomeItem>): Set<String> =
    items.flatMapTo(mutableSetOf()) { item ->
        item.keys.ifEmpty { privateTitleKeys(item.type, item.id) }
    }

/** O titulo (pelas chaves que a superficie conhece) esta no cofre? */
internal fun isPrivateTitle(vaultKeys: Set<String>, candidateKeys: Set<String>): Boolean =
    vaultKeys.isNotEmpty() && candidateKeys.any { it in vaultKeys }

/**
 * Junta um titulo ao cofre ou enriquece os aliases de quem ja esta la
 * (ex.: entrou pelo poster com id do addon, depois os detalhes revelam
 * IMDb/TMDB). Devolve a lista nova; igual a antiga se nada mudou.
 */
internal fun upsertPrivateHomeItem(
    items: List<PrivateHomeItem>,
    candidate: PrivateHomeItem,
): List<PrivateHomeItem> {
    val candidateKeys = candidate.keys.ifEmpty {
        privateTitleKeys(candidate.type, candidate.id)
    }
    val existingIndex = items.indexOfFirst { item ->
        isPrivateTitle(
            vaultKeys = item.keys.ifEmpty { privateTitleKeys(item.type, item.id) },
            candidateKeys = candidateKeys,
        )
    }
    if (existingIndex < 0) {
        return items + candidate.copy(keys = candidateKeys)
    }
    val existing = items[existingIndex]
    val mergedKeys = existing.keys + candidateKeys
    val merged = existing.copy(
        name = existing.name.ifBlank { candidate.name },
        poster = existing.poster ?: candidate.poster,
        keys = mergedKeys,
    )
    if (merged == existing) return items
    return items.toMutableList().also { it[existingIndex] = merged }
}

/** Tira do cofre quem casar com as chaves dadas. */
internal fun removePrivateHomeItem(
    items: List<PrivateHomeItem>,
    candidateKeys: Set<String>,
): List<PrivateHomeItem> = items.filterNot { item ->
    isPrivateTitle(
        vaultKeys = item.keys.ifEmpty { privateTitleKeys(item.type, item.id) },
        candidateKeys = candidateKeys,
    )
}
