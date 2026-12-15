@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import platform.Foundation.NSUUID
import platform.Foundation.NSFileManager
import platform.UIKit.UIScreen
import ru.mesh.expressive.ui.platform.iosDocumentsDir
import ru.mesh.expressive.ui.platform.normalizeImageOrientation
import ru.mesh.expressive.ui.platform.readIosFileBytes
import ru.mesh.expressive.ui.platform.writeIosFileBytes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Image as SkImage

/**
 * Ported from the Android helper. Was a stub on iOS (every call returned null), so the custom
 * wallpaper screens could never show or save anything.
 */
private class IosPlatformWallpaperHelper : PlatformWallpaperHelper {
    private var cachedUri: String? = null
    private var cachedImage: SkImage? = null

    private val sampling = FilterMipmap(FilterMode.LINEAR, MipmapMode.NEAREST)

    override fun fileExists(path: String): Boolean =
        NSFileManager.defaultManager.fileExistsAtPath(path)

    override fun getScreenAspectRatio(): Float {
        val (w, h) = getScreenSizePx()
        return w.toFloat() / h.toFloat()
    }

    override fun getScreenSizePx(): Pair<Int, Int> {
        val scale = UIScreen.mainScreen.scale
        UIScreen.mainScreen.bounds.useContents {
            return (size.width * scale).roundToInt().coerceAtLeast(1) to
                (size.height * scale).roundToInt().coerceAtLeast(1)
        }
    }

    override suspend fun decodePreview(uriOrPath: String, maxDim: Int): ImageBitmap? =
        withContext(Dispatchers.Default) {
            val image = decode(uriOrPath, maxDim) ?: return@withContext null
            cachedUri = uriOrPath
            cachedImage = image
            image.toComposeImageBitmap()
        }

    override suspend fun createBlurredWallpaper(
        wallpaperPath: String,
        blurRadius: Float,
        screenW: Int,
        screenH: Int
    ): ImageBitmap? = withContext(Dispatchers.Default) {
        if (wallpaperPath.isBlank() || blurRadius <= 0.5f) return@withContext null
        if (!fileExists(wallpaperPath)) return@withContext null
        runCatching {
            val maxSide = max(screenW, screenH).coerceAtLeast(1)
            val scale = min(0.5f, 1080f / maxSide)
            val targetW = (screenW * scale).roundToInt().coerceAtLeast(64)
            val targetH = (screenH * scale).roundToInt().coerceAtLeast(64)
            val source = decode(wallpaperPath, 3840) ?: return@runCatching null

            // Cover-crop to the target size, then blur (same math as Android).
            val cropRatio = max(targetW.toFloat() / source.width, targetH.toFloat() / source.height)
            val srcW = targetW / cropRatio
            val srcH = targetH / cropRatio
            val srcLeft = (source.width - srcW) / 2f
            val srcTop = (source.height - srcH) / 2f
            val radius = (blurRadius * (scale * 2.4f)).roundToInt().coerceIn(1, 35)
            val sigma = radius * 0.5f

            val surface = Surface.makeRasterN32Premul(targetW, targetH)
            val paint = Paint().apply {
                imageFilter = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP)
            }
            surface.canvas.drawImageRect(
                source,
                Rect.makeXYWH(srcLeft, srcTop, srcW, srcH),
                Rect.makeWH(targetW.toFloat(), targetH.toFloat()),
                sampling,
                paint,
                true
            )
            surface.makeImageSnapshot().toComposeImageBitmap()
        }.getOrNull()
    }

    override suspend fun cropAndSave(
        uriOrPath: String,
        frameW: Float,
        frameH: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        stretchToScreen: Boolean
    ): String? = withContext(Dispatchers.Default) {
        val bitmap = if (cachedUri == uriOrPath && cachedImage != null) {
            cachedImage!!
        } else {
            decode(uriOrPath, 3840) ?: return@withContext null
        }
        runCatching {
            val safeFrameW = frameW.coerceAtLeast(1f)
            val safeFrameH = frameH.coerceAtLeast(1f)
            val bmpW = bitmap.width.toFloat()
            val bmpH = bitmap.height.toFloat()

            val finalImage = if (stretchToScreen) {
                val aspect = safeFrameW / safeFrameH
                val targetH = max(bitmap.height, 2160).coerceAtMost(3200)
                val targetW = (targetH * aspect).roundToInt().coerceAtLeast(1)
                draw(bitmap, Rect.makeWH(bmpW, bmpH), targetW, targetH)
            } else {
                val baseScale = max(safeFrameW / bmpW, safeFrameH / bmpH)
                val totalScale = (baseScale * scale).coerceAtLeast(0.001f)
                val visW = (safeFrameW / totalScale).coerceIn(1f, bmpW)
                val visH = (safeFrameH / totalScale).coerceIn(1f, bmpH)
                val visLeft = (bmpW / 2f - (safeFrameW / 2f + offsetX) / totalScale)
                    .coerceIn(0f, (bmpW - visW).coerceAtLeast(0f))
                val visTop = (bmpH / 2f - (safeFrameH / 2f + offsetY) / totalScale)
                    .coerceIn(0f, (bmpH - visH).coerceAtLeast(0f))
                val cropLeft = visLeft.roundToInt().coerceIn(0, bitmap.width - 1)
                val cropTop = visTop.roundToInt().coerceIn(0, bitmap.height - 1)
                val cropW = visW.roundToInt().coerceIn(1, bitmap.width - cropLeft)
                val cropH = visH.roundToInt().coerceIn(1, bitmap.height - cropTop)
                draw(
                    bitmap,
                    Rect.makeXYWH(cropLeft.toFloat(), cropTop.toFloat(), cropW.toFloat(), cropH.toFloat()),
                    cropW,
                    cropH
                )
            }

            val dir = iosDocumentsDir() ?: return@runCatching null
            val fm = NSFileManager.defaultManager
            val previous = fm.contentsOfDirectoryAtPath(dir, null) ?: emptyList<Any?>()
            val out = "$dir/custom_wallpaper_${NSUUID().UUIDString}.png"
            val bytes = finalImage.encodeToData(EncodedImageFormat.PNG)?.bytes ?: return@runCatching null
            if (!writeIosFileBytes(out, bytes)) return@runCatching null
            previous.forEach { name ->
                val file = name as? String ?: return@forEach
                if (file.startsWith("custom_wallpaper_") && file.endsWith(".png")) {
                    fm.removeItemAtPath("$dir/$file", null)
                }
            }
            out
        }.getOrNull()
    }

    private fun decode(uriOrPath: String, maxDim: Int): SkImage? {
        val raw = readIosFileBytes(uriOrPath) ?: return null
        val image = runCatching { SkImage.makeFromEncoded(normalizeImageOrientation(raw)) }.getOrNull()
            ?: return null
        val longest = max(image.width, image.height)
        if (longest <= maxDim) return image
        val k = maxDim.toFloat() / longest
        return draw(
            image,
            Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
            (image.width * k).roundToInt().coerceAtLeast(1),
            (image.height * k).roundToInt().coerceAtLeast(1)
        )
    }

    private fun draw(source: SkImage, src: Rect, w: Int, h: Int): SkImage {
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(
            source,
            src,
            Rect.makeWH(w.toFloat(), h.toFloat()),
            sampling,
            null,
            true
        )
        return surface.makeImageSnapshot()
    }
}

@Composable
actual fun rememberPlatformWallpaperHelper(): PlatformWallpaperHelper {
    return remember { IosPlatformWallpaperHelper() }
}
