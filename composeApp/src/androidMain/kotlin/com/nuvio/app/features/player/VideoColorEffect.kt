package com.nuvio.app.features.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import java.util.concurrent.atomic.AtomicReference

/**
 * Efeito de cor do ExoPlayer: uma matriz RGB 4x4 do Media3 cuja matriz é
 * relida a cada frame a partir de [settings]. Mexer num slider do painel
 * vale no frame seguinte, sem reconstruir o player — a reconstrução só é
 * precisa uma vez, para o pipeline de efeitos existir (ver PlayerEngine).
 *
 * O `RgbMatrix` do Media3 espera a matriz em column-major (mat4 do
 * OpenGL) e NÃO transpõe ao subir: entregar linha a linha fazia o shader
 * aplicar a transposta, com o deslocamento caindo no alpha. Por isso a
 * matriz sai de [videoColorMatrixColumnMajor].
 */
@UnstableApi
internal class VideoColorEffect(
    private val settings: AtomicReference<VideoColorSettings>,
) : RgbMatrix {

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray =
        settings.get().videoColorMatrixColumnMajor()

    // Nunca no-op: o ajuste pode sair do padrão a qualquer momento pelo
    // painel e o efeito precisa continuar no pipeline para valer na hora.
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}
