package ru.mesh.expressive.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.ui.components.videoDownloadName
import ru.mesh.expressive.ui.platform.QrCodeEncoder

class SharedUiRegressionTest {
    @Test
    fun qrSecondFormatCopyPreservesAllBitsAndTheFixedDarkModule() {
        val capacities = listOf(
            17, 32, 53, 78, 106, 134, 154, 192, 230, 271, 321, 367, 425, 458, 520,
            586, 644, 718, 792, 858, 929, 1003, 1091, 1171, 1273, 1367, 1465, 1528,
            1628, 1732, 1840, 1952, 2068, 2188, 2303, 2431, 2563, 2699, 2809, 2953
        )
        for ((i, length) in capacities.withIndex()) {
            val qr = assertNotNull(QrCodeEncoder.encode("x".repeat(length)))
            assertEquals(21 + i * 4, qr.size)
            assertTrue(qr[qr.size - 8][8])
            val duplicate = (0..7).map { qr[8][qr.lastIndex - it] } +
                (7 downTo 1).map { qr[qr.size - it][8] }
            val bits = duplicate.foldIndexed(0) { bit, value, dark ->
                if (dark) value or (1 shl bit) else value
            }
            assertEquals(0x77C4, bits, "ECC-L, mask 0, version " + (i + 1))
        }
        assertNull(QrCodeEncoder.encode("x".repeat(2954)))
    }

    @Test
    fun videoDownloadsHaveOneExtension() {
        assertEquals("Урок.mp4", videoDownloadName("Урок.MP4 ", "video.mp4?name=a"))
        assertEquals("Урок.webm", videoDownloadName("Урок.mp4", "video.WEBM#t=1"))
        assertEquals("Урок 2.1.mov", videoDownloadName("Урок 2.1", "video.mov"))
        assertEquals("video.mp4", videoDownloadName("", "video"))
    }
}
