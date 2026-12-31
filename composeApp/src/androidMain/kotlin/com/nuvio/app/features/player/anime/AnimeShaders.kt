package com.nuvio.app.features.player.anime

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.WindowManager
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import com.nuvio.app.features.player.AnimeEnhancementStatus
import com.nuvio.app.features.player.AnimeModeA
import com.nuvio.app.features.player.AnimeModeAA
import com.nuvio.app.features.player.AnimeModeB
import com.nuvio.app.features.player.AnimeModeBB
import com.nuvio.app.features.player.AnimeModeC
import com.nuvio.app.features.player.AnimeModeCA
import com.nuvio.app.features.player.AnimeModeNames
import com.nuvio.app.features.player.AnimeSharpenModePerformance
import com.nuvio.app.features.player.AnimeSharpenModeQuality
import com.nuvio.app.features.player.MpvShaderPresetDeband
import com.nuvio.app.features.player.MpvShaderPresetFsr
import com.nuvio.app.features.player.MpvShaderPresetVibrance
import com.nuvio.app.features.player.MpvShaderPresetSharpen
import com.nuvio.app.features.player.MpvShaderPresetSharpenDeband
import com.nuvio.app.features.player.MpvShaderPresetUpscale
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.effectiveAnimeMode
import java.io.File
import kotlin.math.max
import kotlin.math.min

internal object AnimeShaders {
    private const val TAG = "AnimeShaders"
    private const val ASSET_DIR = "anime4k"
    private const val MINIMUM_TARGET_DIR = "min1440"
    private const val RESTORE_SHADER = "Anime4K_Restore_CNN_S.glsl"
    private const val RESTORE_SOFT_SHADER = "Anime4K_Restore_CNN_Soft_S.glsl"
    private const val DARKEN_SHADER = "Anime4K_Darken_HQ.glsl"
    private const val UPSCALE_SHADER = "Anime4K_Upscale_CNN_x2_S.glsl"
    private const val DENOISE_UPSCALE_SHADER = "Anime4K_Upscale_Denoise_CNN_x2_S.glsl"
    private const val FINAL_SHARPEN_SHADER = "Nuvio_Line_Sharpen.glsl"
    private const val FSR_SHADER = "Nuvio_FSR_RCAS.glsl"
    private const val VIBRANCE_SHADER = "Nuvio_Vibrance.glsl"
    private const val UPSCALE_CONDITION = "//!WHEN OUTPUT.w MAIN.w / 1.200 > OUTPUT.h MAIN.h / 1.200 > *"
    const val MINIMUM_UPSCALE_LONG_SIDE = 2560
    const val MINIMUM_UPSCALE_SHORT_SIDE = 1440

    internal class Chain(
        val before: List<String>,
        val upscale: List<String>,
        val after: List<String>,
        val modeLabel: String?,
    ) {
        val names: List<String> get() = before + upscale + after
    }

    /** Performance limita o upscale à tela; Balanced/Quality miram no mínimo 1440p. */
    fun usesMinimumUpscaleTarget(tier: Int): Boolean = tier != AnimeSharpenModePerformance

    fun chain(mode: Int, tier: Int, upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): Chain {
        if (!lineSharpenEnabled) {
            // Só upscale: upscaler comum, sem modo.
            return Chain(
                before = emptyList(),
                upscale = if (upscaleEnabled) listOf(UPSCALE_SHADER) else emptyList(),
                after = emptyList(),
                modeLabel = null,
            )
        }
        // Performance não tem modos (effectiveAnimeMode = null): só a
        // passagem leve de linha antes do upscale limitado à tela.
        val runningMode = effectiveAnimeMode(mode, tier)
        val restore = when (runningMode) {
            AnimeModeA, AnimeModeAA -> RESTORE_SHADER
            AnimeModeB, AnimeModeBB -> RESTORE_SOFT_SHADER
            else -> null
        }
        val secondRestore = when (runningMode) {
            AnimeModeAA, AnimeModeCA -> RESTORE_SHADER
            AnimeModeBB -> RESTORE_SOFT_SHADER
            else -> null
        }
        val upscaler = when (runningMode) {
            AnimeModeC, AnimeModeCA -> DENOISE_UPSCALE_SHADER
            else -> UPSCALE_SHADER
        }
        return Chain(
            before = listOfNotNull(
                restore,
                DARKEN_SHADER.takeIf { tier == AnimeSharpenModeQuality },
                FINAL_SHARPEN_SHADER,
            ),
            upscale = if (upscaleEnabled) listOf(upscaler) else emptyList(),
            after = listOfNotNull(secondRestore),
            modeLabel = runningMode?.let(AnimeModeNames::get),
        )
    }

    private fun currentTier(): Int = PlayerSettingsRepository.uiState.value.androidAnimeSharpenMode

    private fun currentChain(upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): Chain =
        chain(
            mode = PlayerSettingsRepository.uiState.value.androidAnimeMode,
            tier = currentTier(),
            upscaleEnabled = upscaleEnabled,
            lineSharpenEnabled = lineSharpenEnabled,
        )

    fun shaderNames(upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): List<String> = buildList {
        addAll(currentChain(upscaleEnabled, lineSharpenEnabled).names)
        // Preset de shader do Libmpv (Lote 2): vale pra qualquer conteúdo,
        // não só anime. Deband é propriedade do mpv, não shader (ver
        // PlayerEngine); aqui entram só os .glsl.
        when (PlayerSettingsRepository.uiState.value.androidMpvShaderPreset) {
            MpvShaderPresetSharpen, MpvShaderPresetSharpenDeband ->
                if (FINAL_SHARPEN_SHADER !in this) add(FINAL_SHARPEN_SHADER)
            MpvShaderPresetUpscale ->
                if (UPSCALE_SHADER !in this && DENOISE_UPSCALE_SHADER !in this) add(UPSCALE_SHADER)
            // FSR/vibrance (Lote 2, ideia dos presets do MKCinema — ver
            // NOTICE.md): shaders próprios no mesmo hook MAIN dos demais.
            MpvShaderPresetFsr ->
                if (FSR_SHADER !in this) add(FSR_SHADER)
            MpvShaderPresetVibrance ->
                if (VIBRANCE_SHADER !in this) add(VIBRANCE_SHADER)
            MpvShaderPresetDeband -> Unit
        }
    }

    /** Deband do preset é a propriedade nativa do mpv. */
    fun mpvDebandEnabled(): Boolean =
        PlayerSettingsRepository.uiState.value.androidMpvShaderPreset in
            setOf(MpvShaderPresetDeband, MpvShaderPresetSharpenDeband)

    fun mpvShaderPaths(context: Context, upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): List<String> {
        val names = shaderNames(upscaleEnabled, lineSharpenEnabled)
        if (names.isEmpty()) return emptyList()
        val minimumTarget = usesMinimumUpscaleTarget(currentTier())
        val shaderDirectory = File(context.filesDir, ASSET_DIR)
        return names.mapNotNull { name ->
            runCatching {
                val bytes = shaderSource(context, name, minimumTarget).toByteArray()
                // O upscaler com alvo mínimo 1440p mora numa subpasta: o
                // mesmo nome de arquivo com WHEN diferente não pode
                // sobrescrever o da variante limitada à tela (Performance).
                val directory = if (minimumTarget && isUpscaler(name)) {
                    File(shaderDirectory, MINIMUM_TARGET_DIR)
                } else {
                    shaderDirectory
                }
                directory.mkdirs()
                val file = File(directory, name)
                if (!file.exists() || !file.readBytes().contentEquals(bytes)) {
                    val temp = File(directory, "$name.tmp")
                    temp.writeBytes(bytes)
                    if (!temp.renameTo(file)) {
                        file.writeBytes(bytes)
                        temp.delete()
                    }
                }
                file.absolutePath
            }.onFailure { error ->
                Log.w(TAG, "Unable to prepare $name for libmpv", error)
            }.getOrNull()
        }
    }

    @UnstableApi
    fun exoVideoEffects(
        context: Context,
        upscaleEnabled: Boolean,
        lineSharpenEnabled: Boolean,
        statusTracker: AnimeShaderStatusTracker? = null,
    ): List<Effect> {
        if (!upscaleEnabled && !lineSharpenEnabled) return emptyList()
        return runCatching {
            val (longSide, shortSide) = displaySize(context)
            val passes = orderedPasses(context, upscaleEnabled, lineSharpenEnabled)
            listOf<Effect>(
                AnimeShaderEffect(
                    passes = passes.ordered,
                    sharpenPasses = passes.sharpen,
                    upscalePasses = passes.upscale,
                    displayLongSide = longSide,
                    displayShortSide = shortSide,
                    statusTracker = statusTracker,
                    modeLabel = passes.modeLabel,
                    forceMinimumUpscaleTarget = usesMinimumUpscaleTarget(currentTier()),
                ),
            )
        }.onFailure { error ->
            Log.w(TAG, "Unable to prepare anime shaders for ExoPlayer", error)
        }.getOrDefault(emptyList())
    }

    fun mpvStatus(
        context: Context,
        shaderPaths: List<String>,
        videoWidth: Int,
        videoHeight: Int,
        outputWidth: Int,
        outputHeight: Int,
    ): AnimeEnhancementStatus? {
        val upscaleEnabled = shaderPaths.any {
            it.endsWith("/$UPSCALE_SHADER") || it.endsWith("/$DENOISE_UPSCALE_SHADER")
        }
        // Só shaders da cadeia Anime4K contam como line sharpen: preset
        // FSR/Vibrance sozinho não vira badge de anime.
        val lineSharpenDetected = shaderPaths.any {
            it.endsWith("/$RESTORE_SHADER") ||
                it.endsWith("/$RESTORE_SOFT_SHADER") ||
                it.endsWith("/$DARKEN_SHADER") ||
                it.endsWith("/$FINAL_SHARPEN_SHADER")
        }
        val lineSharpenEnabled = lineSharpenDetected &&
            PlayerSettingsRepository.uiState.value.androidAnimeLineSharpenEnabled
        if (!upscaleEnabled && !lineSharpenEnabled) return null
        if (videoWidth <= 0 || videoHeight <= 0 || outputWidth <= 0 || outputHeight <= 0) return null
        return runCatching {
            val passes = orderedPasses(context, upscaleEnabled, lineSharpenEnabled)
            val input = MpvTextureSize(videoWidth, videoHeight)
            // O rótulo do modo só entra se um shader específico da cadeia
            // estiver na lista ativa (a passagem de linha sozinha também
            // pode vir do preset Sharpen do mpv).
            val chainSpecific = shaderPaths.any {
                it.endsWith("/$RESTORE_SHADER") ||
                    it.endsWith("/$RESTORE_SOFT_SHADER") ||
                    it.endsWith("/$DARKEN_SHADER") ||
                    it.endsWith("/$DENOISE_UPSCALE_SHADER")
            }
            MpvUserShaderParser
                .plan(passes.ordered, input, MpvTextureSize(outputWidth, outputHeight))
                .toAnimeEnhancementStatus(
                    input,
                    passes.sharpen,
                    passes.upscale,
                    passes.modeLabel.takeIf { chainSpecific },
                )
        }.getOrNull()
    }

    private class OrderedPasses(
        val ordered: List<MpvUserShaderPass>,
        val sharpen: List<MpvUserShaderPass>,
        val upscale: List<MpvUserShaderPass>,
        val modeLabel: String?,
    )

    private fun orderedPasses(context: Context, upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): OrderedPasses {
        val minimumTarget = usesMinimumUpscaleTarget(currentTier())
        val shaderChain = currentChain(upscaleEnabled, lineSharpenEnabled)
        fun parse(names: List<String>) = names.flatMap { parsedShader(context, it, minimumTarget) }
        val before = parse(shaderChain.before)
        val upscale = parse(shaderChain.upscale)
        val after = parse(shaderChain.after)
        return OrderedPasses(
            ordered = before + upscale + after,
            sharpen = before + after,
            upscale = upscale,
            modeLabel = shaderChain.modeLabel,
        )
    }

    private fun isUpscaler(name: String): Boolean =
        name == UPSCALE_SHADER || name == DENOISE_UPSCALE_SHADER

    private val parsedShaders = mutableMapOf<String, List<MpvUserShaderPass>>()

    @Synchronized
    private fun parsedShader(
        context: Context,
        name: String,
        minimumTarget: Boolean,
    ): List<MpvUserShaderPass> {
        val cacheKey = if (minimumTarget && isUpscaler(name)) {
            "$name#min1440"
        } else {
            name
        }
        return parsedShaders.getOrPut(cacheKey) {
            MpvUserShaderParser.parse(shaderSource(context, name, minimumTarget))
        }
    }

    private fun shaderSource(context: Context, name: String, minimumTarget: Boolean): String {
        val source = context.assets.open("$ASSET_DIR/$name").bufferedReader().use { it.readText() }
        return if (minimumTarget && isUpscaler(name)) {
            withMinimumUpscaleTarget(source)
        } else {
            source
        }
    }

    fun withMinimumUpscaleTarget(source: String): String {
        val long = MINIMUM_UPSCALE_LONG_SIDE
        val short = MINIMUM_UPSCALE_SHORT_SIDE
        val condition = "$UPSCALE_CONDITION " +
            "$long MAIN.w / 1.200 > $short MAIN.h / 1.200 > * + " +
            "$short MAIN.w / 1.200 > $long MAIN.h / 1.200 > * + 0 >"
        return source.replace(UPSCALE_CONDITION + "\n", condition + "\n")
    }

    private fun displaySize(context: Context): Pair<Int, Int> {
        val (width, height) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
            if (bounds != null) {
                bounds.width() to bounds.height()
            } else {
                context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
            }
        } else {
            context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        }
        return max(width, height) to min(width, height)
    }
}
