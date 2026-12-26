package com.nuvio.app.features.livetv

// Frente 4 do Lote 2 (2026-12-26): organizador de canais por perfil.
// Ocultar, numero proprio e categoria propria, valendo p/ canal de
// addon, lista M3U/Xtream/Stalker do usuario e duplicado agrupado.
//
// Identidade estavel (nunca posicao na lista, nunca credencial):
// - addon: hash do manifest (a URL pode carregar config/token) +
//   tipo + metaId do canal no addon;
// - Xtream/Stalker: id do canal no painel/portal;
// - M3U/outros: hash da URL normalizada sem credencial (sem
//   userinfo, sem query/token e com usuario/senha do caminho Xtream
//   mascarados). Token que roda na query nao quebra a organizacao.
// O item agrupado guarda as chaves de todas as copias: com o
// agrupamento desligado, a organizacao vale p/ cada copia; com ele
// ligado, vale pro representante. Canal oculto some do guia, da
// lista e da busca de canais/programas, mas favorito/recente/
// lembrete NAO sao apagados: voltam a aparecer ao mostrar de novo,
// e lembrete/gravacao por regra continuam valendo no canal oculto.
// Sem organizacao nenhuma, a lista publicada e a atual, identica.

internal data class LiveTvCustomCategory(
    val id: String,
    val name: String,
)

internal data class LiveTvChannelOrganization(
    /** Chave principal + chaves das copias agrupadas. */
    val keys: Set<String>,
    val channelName: String,
    val isHidden: Boolean = false,
    val number: Int? = null,
    val categoryId: String? = null,
) {
    val isDefault: Boolean
        get() = !isHidden && number == null && categoryId == null
}

internal data class LiveTvChannelOrganizerState(
    val categories: List<LiveTvCustomCategory> = emptyList(),
    val entries: List<LiveTvChannelOrganization> = emptyList(),
) {
    val isEmpty: Boolean get() = categories.isEmpty() && entries.isEmpty()

    fun entryFor(channel: LiveTvChannel): LiveTvChannelOrganization? {
        if (entries.isEmpty()) return null
        val keys = liveTvChannelOrganizerKeys(channel)
        return entries.firstOrNull { entry -> entry.keys.any { it in keys } }
    }

    fun categoryName(categoryId: String?): String? =
        categoryId?.let { id -> categories.firstOrNull { it.id == id }?.name }
}

/** Som proprio do canal (Frente 6), pela mesma identidade estavel. */
internal data class LiveTvChannelSound(
    val keys: Set<String>,
    val channelName: String,
    /** Volume inicial 0..200 (%); null = volume atual, como hoje. */
    val volumePercent: Int? = null,
    val audioLanguage: String? = null,
    val audioLabel: String? = null,
    val audioTrackId: String? = null,
) {
    val isDefault: Boolean
        get() = volumePercent == null && audioLanguage == null &&
            audioLabel == null && audioTrackId == null
}

internal data class LiveTvChannelSoundState(
    val entries: List<LiveTvChannelSound> = emptyList(),
) {
    fun entryFor(channel: LiveTvChannel): LiveTvChannelSound? {
        if (entries.isEmpty()) return null
        val keys = liveTvChannelOrganizerKeys(channel)
        return entries.firstOrNull { entry -> entry.keys.any { it in keys } }
    }
}

/** Chave estavel de um canal (sem credencial, sem posicao). */
internal fun liveTvChannelOrganizerKey(channel: LiveTvChannel): String = when {
    channel.isAddonChannel ->
        "addon:${liveTvStableHash(channel.addonManifestUrl.orEmpty())}" +
            "|${channel.addonType.orEmpty()}|${channel.addonMetaId.orEmpty()}"
    channel.id.startsWith("xtream:") || channel.id.startsWith("stalker:") -> channel.id
    else -> "url:${liveTvStableHash(normalizeLiveTvChannelUrlForKey(channel.streamUrl))}"
}

/** Chave do canal + chaves das copias agrupadas (alternates). */
internal fun liveTvChannelOrganizerKeys(channel: LiveTvChannel): Set<String> =
    (listOf(channel) + channel.alternates).mapTo(linkedSetOf()) { liveTvChannelOrganizerKey(it) }

/**
 * URL sem credencial p/ chave: fora userinfo e query (token), e
 * usuario/senha mascarados no caminho Xtream
 * (/live|movie|series/<usuario>/<senha>/<arquivo>). Host e caminho
 * ficam: e o que identifica o canal quando o token roda.
 */
internal fun normalizeLiveTvChannelUrlForKey(streamUrl: String): String {
    val trimmed = streamUrl.trim()
    val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase()
    val rest = if (scheme.isEmpty()) trimmed else trimmed.substringAfter("://")
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = authority.substringAfterLast('@').lowercase()
    val rawPath = rest.substringAfter('/', missingDelimiterValue = "")
        .substringBefore('?')
        .substringBefore('#')
    val segments = rawPath.split('/').filter { it.isNotEmpty() }
    val masked = if (segments.size >= 4 &&
        segments[0].lowercase() in setOf("live", "movie", "series")
    ) {
        listOf(segments[0].lowercase(), "*", "*") + segments.drop(3)
    } else {
        segments
    }
    val path = masked.joinToString(separator = "/")
    return if (scheme.isEmpty()) "$host/$path" else "$scheme://$host/$path"
}

/** FNV-1a 64: hash estavel entre sessoes/plataformas, sem expor a entrada. */
internal fun liveTvStableHash(value: String): String {
    var hash = -3750763034362895579L // 0xcbf29ce484222325
    for (byte in value.encodeToByteArray()) {
        hash = hash xor (byte.toLong() and 0xFFL)
        hash *= 1099511628211L // 0x100000001b3
    }
    return hash.toULong().toString(16).padStart(16, '0')
}

/**
 * Aplica a organizacao na lista publicada: categoria propria vira o
 * grupo do canal (aparece no filtro/guia como as demais), oculto sai
 * (salvo [showHidden], usado no modo organizar). Sem organizacao,
 * devolve a lista como veio — guia atual identico.
 */
internal fun applyLiveTvChannelOrganization(
    channels: List<LiveTvChannel>,
    organizer: LiveTvChannelOrganizerState,
    showHidden: Boolean,
): List<LiveTvChannel> {
    if (organizer.entries.isEmpty()) return channels
    val result = ArrayList<LiveTvChannel>(channels.size)
    for (channel in channels) {
        val entry = organizer.entryFor(channel)
        if (entry == null) {
            result += channel
            continue
        }
        if (entry.isHidden && !showHidden) continue
        val categoryName = organizer.categoryName(entry.categoryId)
        result += if (categoryName == null) channel else channel.copy(group = categoryName)
    }
    return result
}

internal fun liveTvChannelNumber(
    channel: LiveTvChannel,
    organizer: LiveTvChannelOrganizerState,
): Int? = organizer.entryFor(channel)?.number

internal fun liveTvChannelIsHidden(
    channel: LiveTvChannel,
    organizer: LiveTvChannelOrganizerState,
): Boolean = organizer.entryFor(channel)?.isHidden == true

/**
 * Ordem da lista/guia/zap: com algum numero proprio, numerados vem
 * primeiro em ordem de numero e os demais seguem a ordem atual
 * (nome na lista, favorito no guia). Sem numero nenhum, a ordem
 * atual nao muda. Empate de numero desempata pelo nome.
 */
internal fun sortLiveTvChannelsByNumber(
    channels: List<LiveTvChannel>,
    organizer: LiveTvChannelOrganizerState,
    fallback: Comparator<LiveTvChannel>,
): List<LiveTvChannel> {
    if (organizer.entries.none { it.number != null }) return channels.sortedWith(fallback)
    val numbers = channels.associate { channel -> channel.id to liveTvChannelNumber(channel, organizer) }
    if (numbers.values.all { it == null }) return channels.sortedWith(fallback)
    return channels.sortedWith(
        compareBy<LiveTvChannel> { numbers[it.id] == null }
            .thenBy { numbers[it.id] ?: Int.MAX_VALUE }
            .then(fallback)
            .thenBy { it.name.lowercase() },
    )
}

/** Insere/atualiza a organizacao de [channel]; padrao remove a entrada. */
internal fun LiveTvChannelOrganizerState.withEntry(
    channel: LiveTvChannel,
    update: (LiveTvChannelOrganization) -> LiveTvChannelOrganization,
): LiveTvChannelOrganizerState {
    val keys = liveTvChannelOrganizerKeys(channel)
    val existing = entries.firstOrNull { entry -> entry.keys.any { it in keys } }
    val base = existing ?: LiveTvChannelOrganization(keys = keys, channelName = channel.name)
    val updated = update(base).copy(
        keys = base.keys + keys,
        channelName = channel.name,
    )
    val without = entries.filterNot { it === existing }
    return copy(entries = if (updated.isDefault) without else without + updated)
}

internal fun LiveTvChannelOrganizerState.withCategory(name: String, nowMillis: Long): LiveTvChannelOrganizerState {
    val clean = name.trim()
    if (clean.isEmpty()) return this
    if (categories.any { it.name.equals(clean, ignoreCase = true) }) return this
    val id = "cat:${liveTvStableHash("$clean|$nowMillis|${categories.size}")}"
    return copy(categories = categories + LiveTvCustomCategory(id = id, name = clean))
}

internal fun LiveTvChannelOrganizerState.withRenamedCategory(
    categoryId: String,
    name: String,
): LiveTvChannelOrganizerState {
    val clean = name.trim()
    if (clean.isEmpty()) return this
    if (categories.any { it.id != categoryId && it.name.equals(clean, ignoreCase = true) }) return this
    return copy(
        categories = categories.map { category ->
            if (category.id == categoryId) category.copy(name = clean) else category
        },
    )
}

/** Apagar categoria devolve os canais ao grupo original da fonte. */
internal fun LiveTvChannelOrganizerState.withoutCategory(
    categoryId: String,
): LiveTvChannelOrganizerState = copy(
    categories = categories.filterNot { it.id == categoryId },
    entries = entries.mapNotNull { entry ->
        if (entry.categoryId != categoryId) {
            entry
        } else {
            entry.copy(categoryId = null).takeUnless { it.isDefault }
        }
    },
)

internal fun LiveTvChannelSoundState.withEntry(
    channel: LiveTvChannel,
    update: (LiveTvChannelSound) -> LiveTvChannelSound,
): LiveTvChannelSoundState {
    val keys = liveTvChannelOrganizerKeys(channel)
    val existing = entries.firstOrNull { entry -> entry.keys.any { it in keys } }
    val base = existing ?: LiveTvChannelSound(keys = keys, channelName = channel.name)
    val changed = update(base)
    val updated = changed.copy(
        keys = base.keys + keys,
        channelName = channel.name,
        volumePercent = changed.volumePercent?.coerceIn(0, 200),
    )
    val without = entries.filterNot { it === existing }
    return copy(entries = if (updated.isDefault) without else without + updated)
}

/** Faixa de audio candidata, sem depender do modelo do player. */
internal data class LiveTvAudioTrackOption(
    val index: Int,
    val id: String,
    val label: String,
    val language: String?,
)

/**
 * Faixa preferida do canal entre as que existem agora: id exato,
 * depois rotulo+idioma, depois so idioma. Sem casamento, null —
 * vale a preferencia geral de idioma, como hoje.
 */
internal fun preferredLiveTvAudioTrackIndex(
    sound: LiveTvChannelSound?,
    tracks: List<LiveTvAudioTrackOption>,
): Int? {
    if (sound == null || tracks.isEmpty()) return null
    sound.audioTrackId?.takeIf(String::isNotBlank)?.let { trackId ->
        tracks.firstOrNull { it.id == trackId }?.let { return it.index }
    }
    val label = sound.audioLabel?.trim()?.takeIf(String::isNotBlank)
    val language = sound.audioLanguage?.trim()?.lowercase()?.takeIf(String::isNotBlank)
    if (label != null) {
        tracks.firstOrNull { track ->
            track.label.trim().equals(label, ignoreCase = true) &&
                (language == null || track.language?.trim()?.lowercase() == language)
        }?.let { return it.index }
    }
    if (language != null) {
        tracks.firstOrNull { it.language?.trim()?.lowercase() == language }
            ?.let { return it.index }
    }
    return null
}

// Persistencia no mesmo estilo dos outros blobs do LiveTV: campos
// separados por \u001F, linhas por \n, com escape dos separadores.
// A chave nunca carrega credencial (ver identidade acima).

internal fun encodeLiveTvChannelOrganizer(state: LiveTvChannelOrganizerState): String {
    val lines = mutableListOf<String>()
    state.categories.forEach { category ->
        lines += listOf("cat", category.id, category.name)
            .joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }
    state.entries.forEach { entry ->
        lines += listOf(
            "ch",
            entry.keys.joinToString(","),
            entry.channelName,
            if (entry.isHidden) "1" else "0",
            entry.number?.toString().orEmpty(),
            entry.categoryId.orEmpty(),
        ).joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }
    return lines.joinToString("\n")
}

internal fun decodeLiveTvChannelOrganizer(blob: String): LiveTvChannelOrganizerState {
    val categories = mutableListOf<LiveTvCustomCategory>()
    val entries = mutableListOf<LiveTvChannelOrganization>()
    blob.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        val fields = line.split('\u001F').map(::unescapeLiveTvOrganizerField)
        when (fields.getOrNull(0)) {
            "cat" -> {
                val id = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: return@forEach
                val name = fields.getOrNull(2)?.takeIf(String::isNotBlank) ?: return@forEach
                if (categories.none { it.id == id }) {
                    categories += LiveTvCustomCategory(id = id, name = name)
                }
            }
            "ch" -> {
                val keys = fields.getOrNull(1).orEmpty()
                    .split(',').map(String::trim).filter(String::isNotBlank).toSet()
                if (keys.isEmpty()) return@forEach
                val entry = LiveTvChannelOrganization(
                    keys = keys,
                    channelName = fields.getOrNull(2).orEmpty(),
                    isHidden = fields.getOrNull(3) == "1",
                    number = fields.getOrNull(4)?.toIntOrNull()?.takeIf { it > 0 },
                    categoryId = fields.getOrNull(5)?.takeIf(String::isNotBlank),
                )
                if (!entry.isDefault) entries += entry
            }
            else -> Unit
        }
    }
    return LiveTvChannelOrganizerState(categories = categories, entries = entries)
}

internal fun encodeLiveTvChannelSound(state: LiveTvChannelSoundState): String =
    state.entries.joinToString("\n") { entry ->
        listOf(
            entry.keys.joinToString(","),
            entry.channelName,
            entry.volumePercent?.toString().orEmpty(),
            entry.audioLanguage.orEmpty(),
            entry.audioLabel.orEmpty(),
            entry.audioTrackId.orEmpty(),
        ).joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }

internal fun decodeLiveTvChannelSound(blob: String): LiveTvChannelSoundState {
    val entries = mutableListOf<LiveTvChannelSound>()
    blob.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        val fields = line.split('\u001F').map(::unescapeLiveTvOrganizerField)
        val keys = fields.getOrNull(0).orEmpty()
            .split(',').map(String::trim).filter(String::isNotBlank).toSet()
        if (keys.isEmpty()) return@forEach
        val entry = LiveTvChannelSound(
            keys = keys,
            channelName = fields.getOrNull(1).orEmpty(),
            volumePercent = fields.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 200),
            audioLanguage = fields.getOrNull(3)?.takeIf(String::isNotBlank),
            audioLabel = fields.getOrNull(4)?.takeIf(String::isNotBlank),
            audioTrackId = fields.getOrNull(5)?.takeIf(String::isNotBlank),
        )
        if (!entry.isDefault) entries += entry
    }
    return LiveTvChannelSoundState(entries = entries)
}

internal fun escapeLiveTvOrganizerField(value: String): String =
    value.replace("\\", "\\\\")
        .replace("\u001F", "\\u001F")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

internal fun unescapeLiveTvOrganizerField(value: String): String {
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '\\' && index + 1 < value.length) {
            when (value[index + 1]) {
                '\\' -> { builder.append('\\'); index += 2 }
                'n' -> { builder.append('\n'); index += 2 }
                'r' -> { builder.append('\r'); index += 2 }
                'u' -> {
                    if (value.startsWith("\\u001F", index)) {
                        builder.append('\u001F')
                        index += 6
                    } else {
                        builder.append(char)
                        index++
                    }
                }
                else -> { builder.append(char); index++ }
            }
        } else {
            builder.append(char)
            index++
        }
    }
    return builder.toString()
}
