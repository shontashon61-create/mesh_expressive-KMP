@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.ui.platform

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUUID
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.writeToFile
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fopen
import platform.posix.fread
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerMode
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private val retainedPickerDelegates = mutableSetOf<Any>()

private fun currentPresenter(): UIViewController? {
    val application = UIApplication.sharedApplication
    val window = application.keyWindow
        ?: application.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
    var controller = window?.rootViewController ?: return null
    while (controller.presentedViewController != null) {
        controller = controller.presentedViewController!!
    }
    return controller
}

private fun presentPicker(controller: UIViewController, delegate: Any): Boolean {
    val presenter = currentPresenter() ?: return false
    retainedPickerDelegates.add(delegate)
    presenter.presentViewController(controller, animated = true, completion = null)
    return true
}

private fun dismissPicker(controller: UIViewController, delegate: Any, completion: () -> Unit) {
    controller.dismissViewControllerAnimated(true) {
        retainedPickerDelegates.remove(delegate)
        completion()
    }
}

private fun temporaryPath(prefix: String, extension: String): String {
    val safeExtension = extension.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "bin" }
    val directory = NSTemporaryDirectory().trimEnd('/')
    return "$directory/$prefix-${NSUUID().UUIDString}.$safeExtension"
}

private fun writeTemporaryData(data: NSData, prefix: String, extension: String): String? {
    val path = temporaryPath(prefix, extension)
    return path.takeIf { data.writeToFile(it, atomically = true) }
}

// The photo provider's URL expires on callback return. Copy the file directly,
// without loading the entire photo into an NSData first.
private fun copyPickedFile(url: NSURL, prefix: String): String? {
    val source = url.path ?: return null
    val target = temporaryPath(prefix, url.pathExtension?.takeIf { it.isNotBlank() } ?: "jpg")
    return target.takeIf { NSFileManager.defaultManager.copyItemAtPath(source, it, null) }
}

/** Called on Dispatchers.IO. Import mode normally supplies an in-sandbox URL;
 * when the provider grants a security scope, keep it through the entire read. */
internal suspend fun readIosPickedFile(url: NSURL, maxBytes: Long): PickedFile {
    val scoped = url.startAccessingSecurityScopedResource()
    try {
        val path = checkNotNull(url.path)
        val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path, null)
        val size = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue
        val stream = checkNotNull(fopen(path, "rb"))
        val bytes = try {
            // Kotlin/Native 2.1 does not bind os_proc_available_memory. Guard a
            // single allocation conservatively; total RAM is NOT free app memory.
            val budget = (NSProcessInfo.processInfo.physicalMemory / 16uL).toLong()
            readSelectedBytes(size, maxBytes, budget) { buffer, offset, count ->
                val n = buffer.usePinned {
                    fread(it.addressOf(offset), 1uL, count.toULong(), stream).toInt()
                }
                check(ferror(stream) == 0) { "Не удалось прочитать файл" }
                if (n == 0) -1 else n
            }
        } finally {
            fclose(stream)
        }
        val name = url.lastPathComponent?.takeIf { it.isNotBlank() } ?: "file"
        val extension = url.pathExtension?.takeIf { it.isNotBlank() } ?: name.substringAfterLast('.', "")
        return PickedFile(name, bytes, iosMimeTypeForExtension(extension))
    } finally {
        if (scoped) url.stopAccessingSecurityScopedResource()
    }
}

internal fun iosMimeTypeForExtension(extension: String): String = when (extension.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "heic" -> "image/heic"
    "heif" -> "image/heif"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "pdf" -> "application/pdf"
    "txt" -> "text/plain"
    "csv" -> "text/csv"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "ppt" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "zip" -> "application/zip"
    else -> "application/octet-stream"
}

internal fun launchIosPhotoPicker(onPicked: (String?) -> Unit) {
    val configuration = PHPickerConfiguration().apply {
        selectionLimit = 1
        filter = PHPickerFilter.imagesFilter()
    }
    val picker = PHPickerViewController(configuration = configuration)
    val delegate = PhotoPickerDelegate(onPicked)
    picker.delegate = delegate
    if (!presentPicker(picker, delegate)) onPicked(null)
}

internal fun launchIosDocumentPicker(onPicked: (NSURL?) -> Unit) {
    val picker = UIDocumentPickerViewController(
        documentTypes = listOf("public.item"),
        inMode = UIDocumentPickerMode.UIDocumentPickerModeImport
    )
    picker.allowsMultipleSelection = false
    val delegate = DocumentPickerDelegate(onPicked)
    picker.delegate = delegate
    if (!presentPicker(picker, delegate)) onPicked(null)
}

internal fun launchIosCamera(onCaptured: (String?) -> Unit) {
    if (!UIImagePickerController.isSourceTypeAvailable(UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera)) {
        showPlatformToast("Камера недоступна на этом устройстве")
        onCaptured(null)
        return
    }
    val picker = UIImagePickerController()
    picker.sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
    picker.mediaTypes = listOf("public.image")
    picker.allowsEditing = false
    val delegate = CameraPickerDelegate(onCaptured)
    picker.delegate = delegate
    if (!presentPicker(picker, delegate)) onCaptured(null)
}

internal fun createIosBrokenCameraJpegPath(): String? {
    val invalidJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x00)
    val data = invalidJpeg.toNSData()
    return writeTemporaryData(data, "BROKEN_IMG", "jpg")
}

private class PhotoPickerDelegate(
    private val onPicked: (String?) -> Unit
) : NSObject(), PHPickerViewControllerDelegateProtocol {
    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        val result = didFinishPicking.firstOrNull() as? PHPickerResult
        if (result == null) {
            dismissPicker(picker, this) { onPicked(null) }
            return
        }
        result.itemProvider.loadFileRepresentationForTypeIdentifier("public.image") { url, _ ->
            val path = url?.let { copyPickedFile(it, "PICKED_IMG") }
            dispatch_async(dispatch_get_main_queue()) {
                dismissPicker(picker, this) { onPicked(path) }
            }
        }
    }
}

private class DocumentPickerDelegate(
    private val onPicked: (NSURL?) -> Unit
) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(
        controller: UIDocumentPickerViewController,
        didPickDocumentsAtURLs: List<*>
    ) {
        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
        dismissPicker(controller, this) { onPicked(url) }
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        dismissPicker(controller, this) { onPicked(null) }
    }
}

private class CameraPickerDelegate(
    private val onCaptured: (String?) -> Unit
) : NSObject(),
    UIImagePickerControllerDelegateProtocol,
    UINavigationControllerDelegateProtocol {
    override fun imagePickerController(
        picker: UIImagePickerController,
        didFinishPickingMediaWithInfo: Map<Any?, *>
    ) {
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        val path = image?.let { UIImageJPEGRepresentation(it, 0.92) }
            ?.let { writeTemporaryData(it, "CAMERA_IMG", "jpg") }
        dismissPicker(picker, this) { onCaptured(path) }
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        dismissPicker(picker, this) { onCaptured(null) }
    }
}
