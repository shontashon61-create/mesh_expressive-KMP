package ru.mesh.expressive.feature.cdz

import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CdzExportRegressionTest {
    private fun image(name: String, data: ByteArray) = PreparedCdzImage(name, data, "image/png", "$name.png")

    @Test
    fun labelsMatchActualDestinations() {
        assertEquals(CdzExportPlatform.DESKTOP, CdzExportPlatform.current)
        assertContains(CdzExportPlatform.ANDROID.clipboardTitle, "Gboard")
        assertContains(CdzExportPlatform.IOS.storage, "Documents/MeshExpressive")
        assertContains(CdzExportPlatform.DESKTOP.storage, "Pictures/MeshExpressive")
        for (target in listOf(CdzExportPlatform.DESKTOP, CdzExportPlatform.IOS)) {
            assertFalse(target.saveTitle.contains("галере", ignoreCase = true))
            assertFalse(target.clipboardTitle.contains("Gboard"))
        }
    }

    @Test
    fun oneClipboardContainsPromptAndActualFilesAndReleasesItsTemporaryCopies() {
        // Private in-memory clipboard; never touch the user's clipboard.
        val clipboard = Clipboard("local test")
        val images = listOf(image("a", byteArrayOf(1)), image("bad", byteArrayOf()), image("b", byteArrayOf(2)))
        assertEquals(2, runBlocking { copyToDesktopClipboard(clipboard, { "prompt:$it" }, images) })
        assertEquals("prompt:2", clipboard.getData(DataFlavor.stringFlavor))
        val files = (clipboard.getData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
        assertEquals(2, files.size)
        assertContentEquals(images.first().bytes, files[0].readBytes())
        assertContentEquals(images.last().bytes, files[1].readBytes())
        clipboard.setContents(StringSelection("next"), null)
        SwingUtilities.invokeAndWait { }
        assertTrue(files.none { it.exists() })
    }

    @Test
    fun ifNoImageWasWrittenOnlyTheTextIsAdvertised() {
        val clipboard = Clipboard("local test")
        val images = listOf(image("bad", byteArrayOf()))
        assertEquals(0, runBlocking { copyToDesktopClipboard(clipboard, { "prompt:$it" }, images) })
        assertEquals("prompt:0", clipboard.getData(DataFlavor.stringFlavor))
        assertFalse(clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor))
    }
}
