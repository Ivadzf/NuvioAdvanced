package com.nuvio.app.features.player

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.media3.ui.PlayerView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

// 480px wide keeps the glass crisp enough for a "light blur" look; ~30fps keeps it in step with the video.
private const val VideoFrameCaptureWidth = 480
private const val VideoFrameCaptureIntervalMs = 125L
private const val VideoFrameMaxLumaDrop = 0.45f

/**
 * Subida brusca de brilho também é captura ruim (frame branco que o
 * PixelCopy devolve de vez em quando, principalmente com o HUD
 * mexendo na composição): sem rejeitar, o vidro pisca branco. Só
 * rejeita subida grande em termos absolutos E relativos — corte de
 * cena pra cena clara de verdade persiste e entra depois de
 * [VideoFrameMaxRejectedInRow] rejeições, igual à queda.
 */
private const val VideoFrameMaxLumaRise = 0.35f
private const val VideoFrameMinLumaRise = 0.25f
private const val VideoFrameMaxRejectedInRow = 6
private const val VideoFrameBufferCount = 3

/** About half a second of all-black captures means PixelCopy can't read this video (DRM/tunneling/device). */
private const val BlackFrameLimit = 15

/** View tag carried by SurfaceViews that sit over the video (e.g. the libass subtitle layer). */
internal const val PlayerOverlaySurfaceTag = "nuvio:player-overlay-surface"

@Composable
internal actual fun rememberVideoFrameBackdrop(enabled: Boolean): VideoFrameBackdrop? {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val view = LocalView.current
    val backdrop = remember { VideoFrameBackdrop() }
    LaunchedEffect(backdrop, view) {
        val handler = Handler(Looper.getMainLooper())
        val buffers = arrayOfNulls<Bitmap>(VideoFrameBufferCount)
        var nextBuffer = 0
        var blackFrames = 0
        var lastLuma = -1f
        var rejectedInRow = 0
        snapshotFlow { backdrop.consumers > 0 }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (!active) {
                    return@collectLatest
                }
                // HUD reabriu: brilho da sessão anterior não rejeita o
                // primeiro frame desta.
                lastLuma = -1f
                rejectedInRow = 0
                while (currentCoroutineContext().isActive) {
                    val surfaceView = view.rootView.findVideoSurfaceView()
                    if (surfaceView != null) {
                        val width = VideoFrameCaptureWidth
                        val height = (width * surfaceView.height / surfaceView.width.toFloat())
                            .roundToInt()
                            .coerceIn(1, width * 4)
                        val bitmap = buffers[nextBuffer]?.takeIf { it.width == width && it.height == height }
                            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                                buffers[nextBuffer] = it
                            }
                        val copied = surfaceView.copyFrameInto(bitmap, handler)
                        if (copied && (bitmap.isBlankCapture() || bitmap.isWhiteCapture())) {
                            // Never paint a failed (black or white) capture into the glass; after a run
                            // of them fall back to the clear fallback style instead of a dark/white blob.
                            blackFrames += 1
                            if (blackFrames >= BlackFrameLimit) backdrop.clearFrame()
                        } else if (copied) {
                            blackFrames = 0
                            val luma = bitmap.averageLuma()
                            val suddenDrop = lastLuma > 0f && luma < lastLuma * (1f - VideoFrameMaxLumaDrop)
                            val suddenRise = lastLuma >= 0f &&
                                luma - lastLuma > VideoFrameMinLumaRise &&
                                luma > lastLuma + VideoFrameMaxLumaRise
                            if ((suddenDrop || suddenRise) &&
                                rejectedInRow < VideoFrameMaxRejectedInRow
                            ) {
                                rejectedInRow += 1
                                delay(VideoFrameCaptureIntervalMs)
                                continue
                            }
                            rejectedInRow = 0
                            lastLuma = luma
                            val location = IntArray(2)
                            surfaceView.getLocationOnScreen(location)
                            backdrop.publishFrame(
                                image = bitmap.asImageBitmap(),
                                boundsOnScreen = Rect(
                                    left = location[0].toFloat(),
                                    top = location[1].toFloat(),
                                    right = (location[0] + surfaceView.width).toFloat(),
                                    bottom = (location[1] + surfaceView.height).toFloat(),
                                ),
                            )
                            nextBuffer = (nextBuffer + 1) % buffers.size
                        }
                    }
                    delay(VideoFrameCaptureIntervalMs)
                }
            }
    }
    DisposableEffect(backdrop) {
        onDispose { backdrop.clearFrame() }
    }
    return backdrop
}

/**
 * Finds the SurfaceView that actually carries decoded video.
 *
 * ExoPlayer's [PlayerView] is asked directly for its video surface. Otherwise (libmpv, whose view is a
 * SurfaceView itself) the largest visible SurfaceView wins. Overlay surfaces tagged with
 * [PlayerOverlaySurfaceTag] (the full-screen, transparent libass layer) are skipped: when the video is
 * letterboxed they are larger than the video surface and used to be picked, which made the glass empty.
 */
private fun View.findVideoSurfaceView(): SurfaceView? {
    var best: SurfaceView? = null
    var bestArea = 0
    var fromPlayerView: SurfaceView? = null
    fun SurfaceView.isUsable(): Boolean =
        isShown && width > 0 && height > 0 && holder.surface?.isValid == true
    fun visit(candidate: View) {
        if (fromPlayerView != null) return
        if (candidate.visibility != View.VISIBLE) return
        if (candidate is PlayerView) {
            val videoSurface = candidate.videoSurfaceView as? SurfaceView
            if (videoSurface != null && videoSurface.isUsable()) {
                fromPlayerView = videoSurface
                return
            }
        }
        if (candidate is SurfaceView) {
            if (candidate.tag == PlayerOverlaySurfaceTag) return
            val area = candidate.width * candidate.height
            if (area > bestArea && candidate.isUsable()) {
                best = candidate
                bestArea = area
            }
        } else if (candidate is ViewGroup) {
            for (index in 0 until candidate.childCount) {
                visit(candidate.getChildAt(index))
            }
        }
    }
    visit(this)
    return fromPlayerView ?: best
}

private fun Bitmap.averageLuma(): Float {
    val stepX = (width / 8).coerceAtLeast(1)
    val stepY = (height / 8).coerceAtLeast(1)
    var total = 0f
    var count = 0
    var y = stepY / 2
    while (y < height) {
        var x = stepX / 2
        while (x < width) {
            val pixel = getPixel(x, y)
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            total += (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            count += 1
            x += stepX
        }
        y += stepY
    }
    return if (count == 0) 0f else total / count
}

/** True when every sampled pixel is pure black, i.e. the copy returned an empty/protected frame. */
/** True when every sampled pixel is near-white: a failed copy, not a real scene (real bright scenes vary). */
private fun Bitmap.isWhiteCapture(): Boolean {
    val stepX = (width / 8).coerceAtLeast(1)
    val stepY = (height / 8).coerceAtLeast(1)
    var y = stepY / 2
    while (y < height) {
        var x = stepX / 2
        while (x < width) {
            val pixel = getPixel(x, y)
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            if (r < 245 || g < 245 || b < 245) return false
            x += stepX
        }
        y += stepY
    }
    return true
}

private fun Bitmap.isBlankCapture(): Boolean {
    val stepX = (width / 8).coerceAtLeast(1)
    val stepY = (height / 8).coerceAtLeast(1)
    var y = stepY / 2
    while (y < height) {
        var x = stepX / 2
        while (x < width) {
            if (getPixel(x, y) and 0x00FFFFFF != 0) return false
            x += stepX
        }
        y += stepY
    }
    return true
}

private suspend fun SurfaceView.copyFrameInto(bitmap: Bitmap, handler: Handler): Boolean {
    if (width <= 0 || height <= 0 || holder.surface?.isValid != true) return false
    return suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(
                this,
                bitmap,
                { result ->
                    if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS)
                },
                handler,
            )
        } catch (_: IllegalArgumentException) {
            if (continuation.isActive) continuation.resume(false)
        }
    }
}
