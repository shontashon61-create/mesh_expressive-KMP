package ru.mesh.expressive.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private class AndroidPlatformWallpaperHelper(
    private val context: Context,
    private val screenAspect: Float
) : PlatformWallpaperHelper {

    private var cachedBitmap: Bitmap? = null
    private var cachedUri: String? = null

    override fun fileExists(path: String): Boolean = File(path).exists()

    override fun getScreenAspectRatio(): Float = screenAspect

    override fun getScreenSizePx(): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    override suspend fun decodePreview(uriOrPath: String, maxDim: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val bmp = decodeSampledBitmap(Uri.parse(uriOrPath), maxDim) ?: return@withContext null
        cachedUri = uriOrPath
        cachedBitmap = bmp
        bmp.asImageBitmap()
    }

    override suspend fun createBlurredWallpaper(
        wallpaperPath: String,
        blurRadius: Float,
        screenW: Int,
        screenH: Int
    ): ImageBitmap? = withContext(Dispatchers.Default) {
        if (wallpaperPath.isBlank() || blurRadius <= 0.5f) return@withContext null
        val file = File(wallpaperPath)
        if (!file.exists()) return@withContext null
        runCatching {
            val maxSide = max(screenW, screenH).coerceAtLeast(1)
            val scale = min(0.5f, 1080f / maxSide)
            val targetW = (screenW * scale).roundToInt().coerceAtLeast(64)
            val targetH = (screenH * scale).roundToInt().coerceAtLeast(64)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= targetW && opts.outHeight / (sample * 2) >= targetH) {
                sample *= 2
            }
            val decOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, decOpts) ?: return@runCatching null
            val exifRot = runCatching {
                when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
            val oriented = if (exifRot != 0f) {
                val rotM = Matrix().apply { postRotate(exifRot) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, rotM, true)
                if (rotated !== raw) raw.recycle()
                rotated
            } else {
                raw
            }
            val cropRatio = max(targetW.toFloat() / oriented.width, targetH.toFloat() / oriented.height)
            val drawW = oriented.width * cropRatio
            val drawH = oriented.height * cropRatio
            val dx = (targetW - drawW) * 0.5f
            val dy = (targetH - drawH) * 0.5f
            val cropped = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(cropped)
            val cropMatrix = Matrix().apply {
                postScale(cropRatio, cropRatio)
                postTranslate(dx, dy)
            }
            canvas.drawBitmap(oriented, cropMatrix, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            oriented.recycle()
            val r = (blurRadius * (scale * 2.4f)).roundToInt().coerceIn(1, 35)
            stackBlurInPlace(cropped, r)
            cropped.asImageBitmap()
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
    ): String? = withContext(Dispatchers.IO) {
        val bitmap = if (cachedUri == uriOrPath && cachedBitmap != null) {
            cachedBitmap!!
        } else {
            decodeSampledBitmap(Uri.parse(uriOrPath), 3840) ?: return@withContext null
        }
        try {
            val safeFrameW = frameW.coerceAtLeast(1f)
            val safeFrameH = frameH.coerceAtLeast(1f)
            val finalBitmap = if (stretchToScreen) {
                val aspect = safeFrameW / safeFrameH
                val targetH = max(bitmap.height, 2160).coerceAtMost(3200)
                val targetW = (targetH * aspect).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            } else {
                val bmpW = bitmap.width.toFloat()
                val bmpH = bitmap.height.toFloat()
                val baseScale = max(safeFrameW / bmpW, safeFrameH / bmpH)
                val totalScale = (baseScale * scale).coerceAtLeast(0.001f)

                val visBmpW = (safeFrameW / totalScale).coerceIn(1f, bmpW)
                val visBmpH = (safeFrameH / totalScale).coerceIn(1f, bmpH)
                val visLeft = (bmpW / 2f - (safeFrameW / 2f + offsetX) / totalScale)
                    .coerceIn(0f, (bmpW - visBmpW).coerceAtLeast(0f))
                val visTop = (bmpH / 2f - (safeFrameH / 2f + offsetY) / totalScale)
                    .coerceIn(0f, (bmpH - visBmpH).coerceAtLeast(0f))

                val cropLeft = visLeft.roundToInt().coerceIn(0, bitmap.width - 1)
                val cropTop = visTop.roundToInt().coerceIn(0, bitmap.height - 1)
                val cropW = visBmpW.roundToInt().coerceIn(1, bitmap.width - cropLeft)
                val cropH = visBmpH.roundToInt().coerceIn(1, bitmap.height - cropTop)

                Bitmap.createBitmap(bitmap, cropLeft, cropTop, cropW, cropH)
            }

            val previous = context.filesDir.listFiles { _, name ->
                name.startsWith("custom_wallpaper_") && (name.endsWith(".jpg") || name.endsWith(".png"))
            }
            val outFile = File.createTempFile("custom_wallpaper_", ".png", context.filesDir)
            try {
                FileOutputStream(outFile).use { fos ->
                    check(finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos))
                }
            } catch (failure: Exception) {
                outFile.delete()
                throw failure
            } finally {
                if (finalBitmap != bitmap) finalBitmap.recycle()
            }
            previous?.forEach { old -> runCatching { old.delete() } }
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val rawW = boundsOpts.outWidth
            val rawH = boundsOpts.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var sampleSize = 1
            while (max(rawW / sampleSize, rawH / sampleSize) > maxDim) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val rotationDegrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }

            if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun stackBlurInPlace(bitmap: Bitmap, radius: Int) {
        if (radius < 1) return
        val w = bitmap.width
        val h = bitmap.height
        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)
        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1
        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        val vmin = IntArray(max(w, h))
        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        for (i in dv.indices) dv[i] = i / divsum

        var yw = 0
        var yi = 0
        val stack = Array(div) { IntArray(3) }
        val r1 = radius + 1

        for (y in 0 until h) {
            var rsum = 0; var gsum = 0; var bsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rinsum = 0; var ginsum = 0; var binsum = 0
            for (i in -radius..radius) {
                val p = pix[yi + min(wm, max(i, 0))]
                val sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                val rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs; gsum += sir[1] * rbs; bsum += sir[2] * rbs
                if (i > 0) { rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2] }
                else { routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2] }
            }
            var stackpointer = radius
            for (x in 0 until w) {
                r[yi] = dv[rsum]; g[yi] = dv[gsum]; b[yi] = dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (y == 0) vmin[x] = min(x + radius + 1, wm)
                val p = pix[yw + vmin[x]]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sir2 = stack[stackpointer % div]
                routsum += sir2[0]; goutsum += sir2[1]; boutsum += sir2[2]
                rinsum -= sir2[0]; ginsum -= sir2[1]; binsum -= sir2[2]
                yi++
            }
            yw += w
        }
        for (x in 0 until w) {
            var rsum = 0; var gsum = 0; var bsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rinsum = 0; var ginsum = 0; var binsum = 0
            var yp = -radius * w
            for (i in -radius..radius) {
                yi = max(0, yp) + x
                val sir = stack[i + radius]
                sir[0] = r[yi]; sir[1] = g[yi]; sir[2] = b[yi]
                val rbs = r1 - kotlin.math.abs(i)
                rsum += r[yi] * rbs; gsum += g[yi] * rbs; bsum += b[yi] * rbs
                if (i > 0) { rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2] }
                else { routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2] }
                if (i < hm) yp += w
            }
            yi = x
            var stackpointer = radius
            for (y in 0 until h) {
                pix[yi] = (-0x1000000 and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (x == 0) vmin[y] = min(y + r1, hm) * w
                val p = x + vmin[y]
                sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sir2 = stack[stackpointer]
                routsum += sir2[0]; goutsum += sir2[1]; boutsum += sir2[2]
                rinsum -= sir2[0]; ginsum -= sir2[1]; binsum -= sir2[2]
                yi += w
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}

@Composable
actual fun rememberPlatformWallpaperHelper(): PlatformWallpaperHelper {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val aspect = (config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1).toFloat())
        .coerceIn(0.4f, 1.5f)
    return remember(context, aspect) {
        AndroidPlatformWallpaperHelper(context, aspect)
    }
}
