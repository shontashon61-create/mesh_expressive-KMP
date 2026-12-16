package ru.mesh.expressive.feature.cdz

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import ru.mesh.expressive.data.remote.createPlatformHttpClient

internal class PreparedCdzImage(
    val tag: String,
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String,
)

internal data class CdzImagesPrepareResult(
    val prepared: List<PreparedCdzImage>,
    val failedLinks: List<Pair<String, String>>,
)

internal suspend fun prepareCdzImagesKmp(
    imagesArray: JsonArray,
    referer: String,
): CdzImagesPrepareResult = withContext(Dispatchers.IO) {
    val client = createPlatformHttpClient(followRedirects = true)
    val prepared = mutableListOf<PreparedCdzImage>()
    val failedLinks = mutableListOf<Pair<String, String>>()
    try {
        for (i in 0 until imagesArray.size) {
            val item = imagesArray.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            val tag = item.optString("tag").trim()
            if (url.isBlank()) continue
            try {
                val resp = client.get(url) {
                    header("Referer", referer)
                    header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/147.0 Safari/537.36")
                }
                if (!resp.status.isSuccess()) {
                    failedLinks += tag to url
                    continue
                }
                val bytes = resp.readRawBytes()
                if (bytes.isEmpty()) {
                    failedLinks += tag to url
                    continue
                }
                val mime = resp.contentType()?.let { "${it.contentType}/${it.contentSubtype}" }
                    ?: guessImageMime(url)
                val ext = mimeToExt(mime)
                prepared += PreparedCdzImage(
                    tag = tag,
                    bytes = bytes,
                    mimeType = mime,
                    fileName = "cdz_img_${i + 1}.$ext",
                )
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                failedLinks += tag to url
            }
        }
    } finally {
        client.close()
    }
    CdzImagesPrepareResult(prepared = prepared, failedLinks = failedLinks)
}

private fun guessImageMime(url: String): String {
    val lower = url.substringBefore('?').lowercase()
    return when {
        lower.endsWith(".png") -> "image/png"
        lower.endsWith(".webp") -> "image/webp"
        lower.endsWith(".gif") -> "image/gif"
        lower.endsWith(".svg") -> "image/svg+xml"
        else -> "image/jpeg"
    }
}

private fun mimeToExt(mime: String): String = when {
    mime.contains("png") -> "png"
    mime.contains("webp") -> "webp"
    mime.contains("gif") -> "gif"
    mime.contains("svg") -> "svg"
    else -> "jpg"
}

internal expect suspend fun platformSaveCdzImagesToGallery(images: List<PreparedCdzImage>): Int

/** Return the actual image count, and build the text only once that count is known. */
internal expect suspend fun platformCopyCdzImagesAndTextToClipboard(
    textForCopies: (Int) -> String,
    images: List<PreparedCdzImage>,
): Int

internal expect fun platformCopyCdzPlainText(text: String)
