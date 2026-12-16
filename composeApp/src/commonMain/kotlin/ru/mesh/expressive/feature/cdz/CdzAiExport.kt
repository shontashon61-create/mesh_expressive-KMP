package ru.mesh.expressive.feature.cdz

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.repository.CdzSolveClient
import ru.mesh.expressive.ui.platform.isAndroidPlatform
import ru.mesh.expressive.ui.platform.isDesktopPlatform

internal enum class CdzImageDestination {
    GALLERY_AND_TEXT,
    CLIPBOARD_HISTORY,
    TEXT_ONLY,
}

internal enum class CdzExportPlatform(
    val storage: String,
    val saveTitle: String,
    val clipboardTitle: String,
    val clipboardHint: String,
) {
    ANDROID("Галерея", "В галерею + промпт в буфер", "В историю буфера (Gboard)",
        "Фото по очереди, затем текст. Нужна история буфера клавиатуры"),
    IOS("Documents/MeshExpressive в приложении", "В документы + промпт в буфер", "Промпт и фото в буфер",
        "Вставка нескольких объектов зависит от приложения"),
    DESKTOP("Pictures/MeshExpressive", "В папку + промпт в буфер", "Промпт и файлы фото в буфер",
        "Вставка как текста или файлов зависит от приложения");

    companion object {
        val current: CdzExportPlatform get() = when {
            isAndroidPlatform() -> ANDROID
            isDesktopPlatform() -> DESKTOP
            else -> IOS
        }
    }
}

internal data class CdzAiPreparedState(
    val extracted: CdzExtractedExport,
    val preparedImages: List<PreparedCdzImage>,
    val failedLinks: List<String>,
) {
    val totalFoundImages: Int get() = extracted.imagesArray.size
}

/** Скачивает и подготавливает все изображения из текущего набора заданий ЦДЗ. */
internal suspend fun prepareNativeCdzAiAssets(
    pageUrl: String,
    extracted: CdzExtractedExport,
): CdzAiPreparedState {
    if (extracted.imagesArray.isEmpty()) {
        return CdzAiPreparedState(
            extracted = extracted,
            preparedImages = emptyList(),
            failedLinks = emptyList(),
        )
    }
    val referer = pageUrl.ifBlank { CdzSolveClient.BASE }
    val result = withContext(Dispatchers.IO) {
        prepareCdzImagesKmp(extracted.imagesArray, referer)
    }
    return CdzAiPreparedState(
        extracted = extracted,
        preparedImages = result.prepared,
        failedLinks = result.failedLinks.map { (tag, url) ->
            if (tag.isNotBlank()) "$tag — $url" else url
        },
    )
}

/**
 * Копирует промпт выбранного режима в буфер и при наличии изображений сохраняет
 * их согласно выбранному пользователем способу. Возвращает краткий текст статуса.
 */
internal suspend fun performCdzAiExport(
    title: String,
    tasks: List<CdzTask>,
    mode: CdzPromptMode,
    assets: CdzAiPreparedState?,
    destination: CdzImageDestination,
    taskNumbers: Map<Long, Int> = tasks.cdzAiTaskNumbers(),
): String {
    val extracted = collectCdzImages(tasks, taskNumbers)
    val matchingAssets = assets?.takeIf { it.extracted == extracted }
    val prepared = matchingAssets?.preparedImages.orEmpty()
    val failed = matchingAssets?.failedLinks.orEmpty()

    val platform = CdzExportPlatform.current

    fun promptFor(count: Int): String = buildCdzPromptText(
        title = title,
        tasks = tasks,
        mode = mode,
        copiedImagesCount = count,
        failedImageLinks = if (count < prepared.size || prepared.isEmpty()) {
            extracted.imagesArray.indices.mapNotNull { idx ->
                val obj = extracted.imagesArray.optJSONObject(idx) ?: return@mapNotNull null
                val tag = obj.optString("tag")
                val url = obj.optString("url")
                if (url.isBlank()) null else "$tag — $url"
            }
        } else failed,
        imageTagsByTask = extracted.imageTagsByTask,
        taskNumbers = taskNumbers,
    )

    val modeLabel = if (mode == CdzPromptMode.SCRIPT) "Промпт со скриптом" else "Обычный промпт"
    val total = extracted.imagesArray.size
    val exportImages = destination != CdzImageDestination.TEXT_ONLY && total > 0
    var imageCount = 0

    try {
        if (destination == CdzImageDestination.CLIPBOARD_HISTORY && prepared.isNotEmpty()) {
            imageCount = withContext(Dispatchers.Main) {
                platformCopyCdzImagesAndTextToClipboard(::promptFor, prepared)
            }
        } else {
            if (destination == CdzImageDestination.GALLERY_AND_TEXT && prepared.isNotEmpty()) {
                imageCount = withContext(Dispatchers.IO) { platformSaveCdzImagesToGallery(prepared) }
            }
            withContext(Dispatchers.Main) { platformCopyCdzPlainText(promptFor(imageCount)) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return if (imageCount > 0) {
            "Фото сохранены: $imageCount из $total (${platform.storage}). Не удалось скопировать промпт"
        } else {
            "Не удалось выполнить экспорт. Попробуйте ещё раз"
        }
    }
    return when {
        !exportImages -> "$modeLabel скопирован (${tasks.size} зад.)"
        imageCount == 0 -> "$modeLabel скопирован со ссылками. Фото не экспортированы"
        destination == CdzImageDestination.GALLERY_AND_TEXT ->
            "$modeLabel в буфере. Фото сохранены: $imageCount из $total (${platform.storage})"
        else -> "$modeLabel в буфере. Передано фото: $imageCount из $total"
    }
}
