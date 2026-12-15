package ru.mesh.expressive.ui.platform

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.ui.components.PlatformFileDownloader
import ru.mesh.expressive.ui.components.saveDesktopWallpaper

class AttachmentDownloadsTest {
    private fun withTempDir(block: (File) -> Unit) {
        val temp = Files.createTempDirectory("mesh-platform-test-").toFile()
        try {
            block(temp)
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun respond(code: Int, body: String, check: (File, PlatformDownloadResult) -> Unit) =
        withTempDir { temp ->
            val home = System.getProperty("user.home")
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            try {
                System.setProperty("user.home", temp.absolutePath)
                val previous = File(temp, "Downloads/MeshExpressive/Урок.pdf")
                previous.parentFile.mkdirs()
                previous.writeText("previous")
                server.createContext("/file") { exchange ->
                    exchange.use {
                        val bytes = body.encodeToByteArray()
                        it.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
                        if (bytes.isNotEmpty()) it.responseBody.write(bytes)
                    }
                }
                server.start()
                val result = runBlocking {
                    platformDownloadFile("http://127.0.0.1:${server.address.port}/file", "Урок.pdf", null, false)
                }
                check(previous, result)
                assertEquals(listOf("Урок.pdf"), previous.parentFile.list()?.toList())
            } finally {
                server.stop(0)
                System.setProperty("user.home", home)
            }
        }

    @Test fun serverErrorDoesNotReplaceOldFile() = respond(503, "server error") { file, result ->
        assertContains(assertIs<PlatformDownloadResult.Error>(result).message, "503")
        assertEquals("previous", file.readText())
    }

    @Test fun partialResponseIsNotACompleteDownload() = respond(206, "piece") { file, result ->
        assertIs<PlatformDownloadResult.Error>(result)
        assertEquals("previous", file.readText())
    }

    @Test fun emptyResponseIsNotACompleteDownload() = respond(200, "") { file, result ->
        assertIs<PlatformDownloadResult.Error>(result)
        assertEquals("previous", file.readText())
    }

    @Test fun completeResponseCanBeReopened() = respond(200, "new") { file, result ->
        assertEquals(file.absolutePath, assertIs<PlatformDownloadResult.Success>(result).localPath)
        assertEquals("new", file.readText())
        assertTrue(PlatformFileDownloader.isDownloaded(file.name))
        assertEquals(setOf(file.name), platformGetDownloadedFileNames())
    }

    @Test fun fileUrisAndNativePathsLoadTheSameAttachment() = withTempDir { temp ->
        val file = File(temp, "Фото урока.jpg").apply { writeText("bytes") }
        val uri = runBlocking { platformReadBytesFromUriOrPath(file.toURI().toString()) }
        val path = runBlocking { platformReadBytesFromUriOrPath(file.absolutePath) }
        assertEquals(file.name, assertNotNull(uri).first)
        assertContentEquals(file.readBytes(), uri.second.second)
        assertContentEquals(file.readBytes(), assertNotNull(path).second.second)
    }

    @Test fun emptyAndDotSegmentsAreNotFileNames() {
        for (invalid in listOf("", " ", ".", " .. ")) assertEquals("file", safeAttachmentName(invalid))
        assertEquals("Ёж_работа.pdf", safeAttachmentName("Ёж/работа.pdf"))
    }

    @Test fun wallpaperSurvivesFailedOrPartialWrite() = withTempDir { dir ->
        val old = File(dir, "custom_wallpaper_1.png").apply { writeText("old") }
        assertNull(saveDesktopWallpaper(dir) { false })
        assertNull(saveDesktopWallpaper(dir) { true })
        assertFailsWith<IOException> {
            saveDesktopWallpaper(dir) { it.writeText("partial"); throw IOException("full") }
        }
        assertEquals("old", old.readText())
        assertEquals(listOf(old.name), dir.list()?.toList())
    }

    @Test fun wallpaperIsReplacedOnlyAfterSuccessfulWrite() = withTempDir { dir ->
        val old = File(dir, "custom_wallpaper_1.png").apply { writeText("old") }
        val out = saveDesktopWallpaper(dir) {
            assertTrue(old.isFile)
            it.writeText("updated")
            true
        }
        assertEquals("updated", File(assertNotNull(out)).readText())
        assertFalse(old.exists())
    }
}
