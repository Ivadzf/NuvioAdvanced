package com.nuvio.app.features.livetv

// Duplicados agrupados + cópia reserva: ideia adaptada das forks IPTV
// analisadas (NuvioPlusIPTV/One-M, GPL-3.0), reimplementada sobre o
// modelo do Advanced.
//
// Critério exato: mesmo nome normalizado pelo match de EPG
// (normalizeEpgChannelName — minúsculas, sem acento, sem colchetes,
// sem tokens de qualidade HD/FHD/4K/backup etc.). "Band", "Band HD" e
// "BR: Band [FHD]" agrupam; "Globo RJ" e "Globo SP" não (a cidade
// fica no nome). Nome que normaliza vazio nunca agrupa.
//
// O representante é a primeira cópia na ordem da lista (playlist antes
// de addon, como os canais já chegam), completando logo/epgId de outra
// cópia quando faltam. As demais vão em `alternates`, na ordem, sem
// repetir a mesma streamUrl — é a fila do failover no player.
internal fun groupLiveTvDuplicates(channels: List<LiveTvChannel>): List<LiveTvChannel> {
    if (channels.size < 2) return channels
    val keys = channels.map { normalizeEpgChannelName(it.name) }
    val groups = LinkedHashMap<String, MutableList<LiveTvChannel>>()
    var singles = 0
    channels.forEachIndexed { index, channel ->
        val key = keys[index]
        if (key.isBlank()) {
            singles++
        } else {
            groups.getOrPut(key) { mutableListOf() } += channel
        }
    }
    if (groups.values.none { it.size > 1 }) return channels
    // Ordem de primeira aparição, misturando agrupados e soltos como
    // estavam: percorre a lista e emite o grupo na primeira cópia.
    val emitted = HashSet<String>()
    val result = ArrayList<LiveTvChannel>(groups.size + singles)
    for (index in channels.indices) {
        val channel = channels[index]
        val key = keys[index]
        if (key.isBlank()) {
            result += channel
            continue
        }
        if (!emitted.add(key)) continue
        val copies = groups.getValue(key)
        result += if (copies.size == 1) copies.first() else mergeLiveTvCopies(copies)
    }
    return result
}

private fun mergeLiveTvCopies(copies: List<LiveTvChannel>): LiveTvChannel {
    val first = copies.first()
    val alternates = copies.drop(1)
        .filter { it.streamUrl != first.streamUrl }
        .distinctBy { it.streamUrl }
    if (alternates.isEmpty()) return first
    return first.copy(
        logoUrl = first.logoUrl ?: copies.firstNotNullOfOrNull { it.logoUrl },
        epgId = first.epgId ?: copies.firstNotNullOfOrNull { it.epgId },
        alternates = alternates,
    )
}
