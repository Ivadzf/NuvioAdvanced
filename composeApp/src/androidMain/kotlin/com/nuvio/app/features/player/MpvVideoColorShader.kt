package com.nuvio.app.features.player

import android.content.Context
import android.util.Log
import java.io.File
import java.util.Locale

/**
 * Shader de daltonização do libmpv: o mpv não tem propriedade para isso,
 * então a matriz de [daltonizeMatrix] vira um user shader (hook MAIN, o
 * mesmo ponto dos shaders do Anime4K) gravado no armazenamento do app e
 * somado à lista `glsl-shaders` sem substituir os shaders de anime.
 * Brilho/contraste/saturação/matiz vão pelas propriedades nativas do mpv.
 */
internal object MpvVideoColorShader {
    private const val TAG = "MpvVideoColor"
    private const val DIRECTORY = "video-color"

    /** Caminho do shader do modo, ou null quando desligado/sem conseguir gravar. */
    fun shaderPath(context: Context, mode: VideoColorBlindMode): String? {
        if (mode == VideoColorBlindMode.Off) return null
        return runCatching {
            val directory = File(context.filesDir, DIRECTORY)
            directory.mkdirs()
            val file = File(directory, "daltonize-${mode.storageId}.glsl")
            val source = shaderSource(mode)
            if (!file.exists() || file.readText() != source) {
                file.writeText(source)
            }
            file.absolutePath
        }.onFailure { error ->
            Log.w(TAG, "Unable to prepare daltonize shader for ${mode.storageId}", error)
        }.getOrNull()
    }

    internal fun shaderSource(mode: VideoColorBlindMode): String {
        val matrix = daltonizeMatrix(mode)
        fun value(row: Int, column: Int): String =
            String.format(Locale.US, "%.6f", matrix[row * 4 + column])
        // GLSL mat3 é por coluna: cada vec3 abaixo é uma coluna da matriz.
        return """
            //!DESC Nuvio-Daltonize-${mode.storageId}
            //!HOOK MAIN
            //!BIND HOOKED
            vec4 hook() {
                vec4 color = HOOKED_texOff(vec2(0.0, 0.0));
                mat3 correction = mat3(
                    vec3(${value(0, 0)}, ${value(1, 0)}, ${value(2, 0)}),
                    vec3(${value(0, 1)}, ${value(1, 1)}, ${value(2, 1)}),
                    vec3(${value(0, 2)}, ${value(1, 2)}, ${value(2, 2)})
                );
                return vec4(clamp(correction * color.rgb, 0.0, 1.0), color.a);
            }
        """.trimIndent() + "\n"
    }
}
