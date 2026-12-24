package com.nuvio.app.features.player

// iOS: sem amostrador de áudio fora do playback por enquanto. A sincronia
// automática fica só no atalho da legenda embutida (código comum).
internal actual suspend fun sampleAudioEnvelopes(
    url: String,
    headers: Map<String, String>,
    spotsMs: List<Long>,
    spotMs: Long,
): List<AudioEnvelopeSegment>? = null
