package com.nuvio.app.features.kids

/**
 * Modo infantil (Lote 2, Frente 5): configuracao por perfil, PIN local
 * (so hash com salt, nunca o PIN em claro) e regras puras de filtro.
 *
 * Honestidade do desenho: a classificacao e os generos vem do metadado
 * do addon/servidor, que pode faltar ou mentir. Sem classificacao o
 * titulo e DESCONHECIDO (nunca inventamos uma idade): o adulto escolhe
 * mostrar ou esconder desconhecidos, e o padrao no modo infantil e
 * ESCONDER. Canal de TV ao vivo quase nunca traz classificacao, entao
 * canal nao cai pela regra do desconhecido: quem decide canal sao os
 * packs (so infantil / sem canais adultos / sem terror / so PT).
 *
 * Sem modo infantil ligado, [kidsAllows] devolve true pra tudo e o app
 * e identico ao atual.
 */
internal data class KidsModeConfig(
    /** Modo ligado neste perfil (filtrando). So liga com PIN definido. */
    val enabled: Boolean = false,
    /** Salt hex do PIN; vazio = nenhum PIN definido ainda. */
    val pinSalt: String = "",
    /** Hash hex do PIN com o salt; o PIN em claro nunca e guardado. */
    val pinHash: String = "",
    /**
     * Classificacao maxima em anos (0 = Livre/L, 10, 12, 14, 16, 18).
     * Null = sem teto de classificacao (so os packs filtram).
     */
    val maxAge: Int? = 12,
    /** Sem classificacao no metadado: esconder (padrao) ou mostrar. */
    val hideUnknownRating: Boolean = true,
    /** Pack: so animacao/familia/infantil declarado. */
    val kidsOnlyPack: Boolean = false,
    /** Pack: esconder terror declarado (genero/categoria). */
    val noHorrorPack: Boolean = false,
    /** Pack: esconder canal/VOD com nome/categoria adulto conhecido. */
    val noAdultChannelsPack: Boolean = true,
    /**
     * Pack: so portugues. Reusa a regra do filtro "so PT" do Lote 1:
     * esconde so quem declara idioma nao-PT; sem idioma declarado fica.
     * Nas fontes de stream vale a mesma regra via StreamVisibility.
     */
    val onlyPortuguesePack: Boolean = false,
    /**
     * Palavras extras do pack sem canais adultos, editadas pelo adulto
     * (alem da lista padrao transparente [KIDS_ADULT_KEYWORDS]).
     */
    val adultKeywordsExtra: List<String> = emptyList(),
    /** Erros seguidos de PIN (persiste: reiniciar nao zera a espera). */
    val failedPinAttempts: Int = 0,
    /** Ate quando o PIN fica em espera apos erros, epoch ms. */
    val pinLockedUntilEpochMs: Long = 0L,
) {
    val hasPin: Boolean get() = pinSalt.isNotBlank() && pinHash.isNotBlank()

    /** Filtrando de verdade: ligado e com PIN (sem PIN nunca liga). */
    val isActive: Boolean get() = enabled && hasPin
}

/** Opcoes de classificacao maxima da tela (null = sem teto). */
internal val KIDS_MAX_AGE_OPTIONS: List<Int?> = listOf(null, 0, 10, 12, 14, 16, 18)

/**
 * Lista padrao do pack "sem canais adultos", mostrada na tela de
 * configuracao (transparente e editavel pelas palavras extras).
 * Casa por palavra inteira ou prefixo de palavra (ex.: "adulto" casa
 * "adultos"), nunca por pedaco no meio de outra palavra.
 */
internal val KIDS_ADULT_KEYWORDS: List<String> = listOf(
    "adulto",
    "adult",
    "xxx",
    "18+",
    "erotico",
    "erotic",
    "porn",
    "playboy",
    "sexy",
    "venus",
    "sextreme",
    "privado adulto",
    "canal adulto",
    "adultos",
)

/** Palavras que marcam conteudo/canal infantil declarado. */
internal val KIDS_CONTENT_KEYWORDS: List<String> = listOf(
    "infantil",
    "kids",
    "crianca",
    "children",
    "desenho",
    "animacao",
    "animation",
    "cartoon",
    "familia",
    "family",
)

/** Generos de animacao/familia aceitos pelo pack "so infantil". */
internal val KIDS_GENRES: List<String> = listOf(
    "animation",
    "animacao",
    "family",
    "familia",
    "kids",
    "infantil",
    "children",
    "desenho",
)

/** Generos/categorias de terror do pack "sem terror". */
internal val KIDS_HORROR_KEYWORDS: List<String> = listOf(
    "horror",
    "terror",
)

internal enum class KidsContentKind {
    TITLE,
    CHANNEL,
    USER_VOD,
    DOWNLOAD,
}

/**
 * O que o filtro sabe de um item. Campos vazios = metadado ausente,
 * tratado como desconhecido (nunca como liberado por invencao).
 */
internal data class KidsContent(
    val kind: KidsContentKind,
    val title: String = "",
    val genres: List<String> = emptyList(),
    val ageRatingRaw: String? = null,
    val language: String? = null,
    val category: String? = null,
)

/**
 * Classificacao do metadado -> idade minima em anos, ou null quando
 * desconhecida/nao reconhecida. Aceita ClassInd (L/Livre/10/12/14/16/18),
 * TV dos EUA (TV-Y, TV-Y7, TV-G, TV-PG, TV-14, TV-MA), cinema dos EUA
 * (G, PG, PG-13, R, NC-17), BBFC (U, PG, 12A, 15, 18), ACB (G, PG, M,
 * MA15+, R18+) e numerico solto ("12", "12 anos", "A12", "16+").
 * "NR"/"unrated"/"sem classificacao" = desconhecido, nao liberado.
 */
internal fun parseKidsAgeRating(raw: String?): Int? {
    val text = raw?.trim()?.uppercase().orEmpty()
    if (text.isBlank()) return null
    // Tira prefixo de pais/sistema ("BR:12", "BR 12", "TV-14" fica p/ tabela).
    val cleaned = text
        .removePrefix("BR:")
        .removePrefix("BR ")
        .replace(" ", "")
        .trim()
    when (cleaned) {
        "L", "LIVRE", "AL", "G", "U", "TV-G", "TV-Y", "TODOS", "0", "TP" -> return 0
        "TV-Y7", "7", "Y7" -> return 7
        "PG", "TV-PG", "10" -> return 10
        "12", "12A", "TV-12" -> return 12
        "PG-13", "13" -> return 13
        "14", "TV-14" -> return 14
        "15", "MA15+", "MA15" -> return 15
        "16", "M" -> return 16
        "R", "17" -> return 17
        "18", "18+", "NC-17", "TV-MA", "AO", "X", "XXX", "R18+", "R18", "A18" -> return 18
        "NR", "UNRATED", "NOTRATED", "SEMCLASSIFICACAO", "S/C", "SC", "-" -> return null
    }
    // Numerico com enfeite: "12ANOS", "A12", "16+", "FSK16", "12-ANOS".
    val digits = cleaned.filter { it.isDigit() }
    if (digits.isNotEmpty() && digits.length <= 2) {
        val age = digits.toIntOrNull()
        if (age != null && age in 0..21) {
            val letters = cleaned.filter { it.isLetter() }
            // So aceita se o resto for enfeite conhecido, nao outra palavra.
            if (letters.isEmpty() || letters in setOf("A", "ANOS", "FSK", "IDADE", "MAIORESDE")) {
                return age
            }
        }
    }
    return null
}

/** Minusculas sem acento, pra comparar genero/categoria/palavra. */
internal fun normalizeKidsText(value: String): String {
    val builder = StringBuilder(value.length)
    for (char in value.lowercase()) {
        builder.append(
            when (char) {
                'á', 'à', 'â', 'ã', 'ä' -> 'a'
                'é', 'è', 'ê', 'ë' -> 'e'
                'í', 'ì', 'î', 'ï' -> 'i'
                'ó', 'ò', 'ô', 'õ', 'ö' -> 'o'
                'ú', 'ù', 'û', 'ü' -> 'u'
                'ç' -> 'c'
                'ñ' -> 'n'
                else -> char
            },
        )
    }
    return builder.toString()
}

/**
 * A palavra-chave aparece no texto como palavra inteira ou prefixo de
 * palavra ("adulto" casa "adultos"; "hot" nao casa "shot"). Frase com
 * espaco casa como trecho. "18+" casa como trecho literal.
 */
internal fun kidsKeywordMatches(text: String, keyword: String): Boolean {
    val normalizedText = normalizeKidsText(text)
    val normalizedKeyword = normalizeKidsText(keyword).trim()
    if (normalizedKeyword.isBlank()) return false
    if (normalizedKeyword.contains(' ') || normalizedKeyword.any { !it.isLetterOrDigit() }) {
        return normalizedText.contains(normalizedKeyword)
    }
    val words = normalizedText.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
    return words.any { word -> word == normalizedKeyword || word.startsWith(normalizedKeyword) }
}

private fun kidsAnyKeyword(texts: List<String>, keywords: List<String>): Boolean =
    texts.any { text -> keywords.any { keyword -> kidsKeywordMatches(text, keyword) } }

private fun kidsIsPortuguese(language: String): Boolean {
    val normalized = normalizeKidsText(language).trim()
    return normalized == "pt" ||
        normalized == "por" ||
        normalized.startsWith("pt-") ||
        normalized.startsWith("pt_") ||
        normalized.contains("portugu")
}

/**
 * O item pode aparecer/tocar no modo infantil? Fora do modo (ou sem
 * PIN), sempre true: o app atual nao muda.
 */
internal fun kidsAllows(config: KidsModeConfig, content: KidsContent): Boolean {
    if (!config.isActive) return true

    val maxAge = config.maxAge
    if (maxAge != null) {
        val age = parseKidsAgeRating(content.ageRatingRaw)
        if (age == null) {
            // Canal sem classificacao: packs decidem, nao o teto.
            if (content.kind != KidsContentKind.CHANNEL && config.hideUnknownRating) {
                return false
            }
        } else if (age > maxAge) {
            return false
        }
    }

    val nameAndCategory = listOfNotNull(content.title, content.category)
    val genreAndCategory = content.genres + listOfNotNull(content.category)

    if (config.noAdultChannelsPack) {
        val keywords = KIDS_ADULT_KEYWORDS + config.adultKeywordsExtra
        if (kidsAnyKeyword(nameAndCategory, keywords)) return false
    }

    if (config.noHorrorPack && kidsAnyKeyword(genreAndCategory, KIDS_HORROR_KEYWORDS)) {
        return false
    }

    if (config.kidsOnlyPack) {
        val declaredKids = kidsAnyKeyword(content.genres, KIDS_GENRES) ||
            kidsAnyKeyword(nameAndCategory, KIDS_CONTENT_KEYWORDS)
        if (!declaredKids) return false
    }

    if (config.onlyPortuguesePack) {
        val language = content.language?.trim().orEmpty()
        if (language.isNotBlank() && !kidsIsPortuguese(language)) return false
    }

    return true
}

// ---------------------------------------------------------------------
// PIN: 4 digitos, guardado so como hash com salt (quem chama injeta o
// hash da plataforma; nos testes entra um hash falso deterministico).
// ---------------------------------------------------------------------

internal fun kidsPinIsValid(pin: String): Boolean =
    pin.length == 4 && pin.all { it.isDigit() }

/** Comparacao sem sair no primeiro caractere diferente. */
internal fun kidsPinHashMatches(expectedHash: String, candidateHash: String): Boolean {
    if (expectedHash.isBlank() || candidateHash.isBlank()) return false
    var difference = expectedHash.length xor candidateHash.length
    val length = maxOf(expectedHash.length, candidateHash.length)
    for (index in 0 until length) {
        val expected = expectedHash.getOrElse(index) { '0' }
        val candidate = candidateHash.getOrElse(index) { '0' }
        difference = difference or (expected.code xor candidate.code)
    }
    return difference == 0
}

/**
 * Espera crescente apos erro de PIN, sem travar o app: os 2 primeiros
 * erros nao esperam, depois 5s, 15s, 30s, 60s, 2min, teto de 5min.
 */
internal fun kidsPinWaitSeconds(failedAttempts: Int): Int = when {
    failedAttempts <= 2 -> 0
    failedAttempts == 3 -> 5
    failedAttempts == 4 -> 15
    failedAttempts == 5 -> 30
    failedAttempts == 6 -> 60
    failedAttempts == 7 -> 120
    else -> 300
}

// ---------------------------------------------------------------------
// Persistencia: texto chave=valor (mesmo padrao das outras preferencias
// do perfil). Salt/hash sao hex; palavras extras vao separadas por
// virgula, sem virgula dentro da palavra.
// ---------------------------------------------------------------------

internal fun encodeKidsModeConfig(config: KidsModeConfig): String = listOf(
    "enabled=${if (config.enabled) 1 else 0}",
    "salt=${config.pinSalt}",
    "hash=${config.pinHash}",
    "maxAge=${config.maxAge?.toString().orEmpty()}",
    "hideUnknown=${if (config.hideUnknownRating) 1 else 0}",
    "kidsOnly=${if (config.kidsOnlyPack) 1 else 0}",
    "noHorror=${if (config.noHorrorPack) 1 else 0}",
    "noAdult=${if (config.noAdultChannelsPack) 1 else 0}",
    "onlyPt=${if (config.onlyPortuguesePack) 1 else 0}",
    "adultExtra=${config.adultKeywordsExtra.joinToString(",") { it.replace(",", " ").trim() }}",
    "failed=${config.failedPinAttempts}",
    "lockedUntil=${config.pinLockedUntilEpochMs}",
).joinToString("\n")

internal fun decodeKidsModeConfig(payload: String?): KidsModeConfig {
    if (payload.isNullOrBlank()) return KidsModeConfig()
    val map = payload.lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
        }
        .toMap()
    val defaults = KidsModeConfig()
    return KidsModeConfig(
        enabled = map["enabled"] == "1",
        pinSalt = map["salt"].orEmpty(),
        pinHash = map["hash"].orEmpty(),
        maxAge = if ("maxAge" in map) map["maxAge"]?.toIntOrNull() else defaults.maxAge,
        hideUnknownRating = map["hideUnknown"]?.let { it == "1" } ?: defaults.hideUnknownRating,
        kidsOnlyPack = map["kidsOnly"] == "1",
        noHorrorPack = map["noHorror"] == "1",
        noAdultChannelsPack = map["noAdult"]?.let { it == "1" } ?: defaults.noAdultChannelsPack,
        onlyPortuguesePack = map["onlyPt"] == "1",
        adultKeywordsExtra = map["adultExtra"].orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() },
        failedPinAttempts = map["failed"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        pinLockedUntilEpochMs = map["lockedUntil"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
    )
}
