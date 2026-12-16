package ru.mesh.expressive.ui.platform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.min

/**
 * Pure Kotlin QR Code generator (Byte mode, ECC-L, versions 1..40) for Compose Multiplatform.
 */
object QrCodeEncoder {
    // QR Model 2, ECC-L: entries indexed by version. Entry zero is unused.
    private val TOTAL_CODEWORDS = intArrayOf(
        0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346,
        404, 466, 532, 581, 655, 733, 815, 901, 991, 1085,
        1156, 1258, 1364, 1474, 1588, 1706, 1828, 1921, 2051, 2185,
        2323, 2465, 2611, 2761, 2876, 3034, 3196, 3362, 3532, 3706
    )
    private val ECC_PER_BLOCK = intArrayOf(
        0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18,
        20, 24, 26, 30, 22, 24, 28, 30, 28, 28,
        28, 28, 30, 30, 26, 28, 30, 30, 30, 30,
        30, 30, 30, 30, 30, 30, 30, 30, 30, 30
    )
    private val NUM_BLOCKS = intArrayOf(
        0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4,
        4, 4, 4, 4, 6, 6, 6, 6, 7, 8,
        8, 9, 9, 10, 12, 12, 12, 13, 14, 15,
        16, 17, 18, 19, 19, 20, 21, 22, 24, 25
    )

    private fun capacity(version: Int): Int {
        // Four mode bits, 8 or 16 length bits and the four-bit terminator.
        val headerBytes = if (version < 10) 2 else 3
        return TOTAL_CODEWORDS[version] - ECC_PER_BLOCK[version] * NUM_BLOCKS[version] - headerBytes
    }

    private fun alignmentCenters(version: Int, size: Int): IntArray {
        if (version == 1) return intArrayOf()
        val count = version / 7 + 2
        // Model 2 spaces the centers backwards from the last finder, in even steps.
        val step = if (version == 32) 26 else 2 * ((version * 4 + 2 * count + 1) / (2 * count - 2))
        return IntArray(count) { i -> if (i == 0) 6 else size - 7 - (count - 1 - i) * step }
    }

    internal fun fits(text: String): Boolean {
        val max = capacity(TOTAL_CODEWORDS.lastIndex)
        return text.length <= max && text.encodeToByteArray().size <= max
    }

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x >= 256) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: IntArray, ecCount: Int): IntArray {
        val gen = rsGeneratorPoly(ecCount)
        val res = IntArray(ecCount)
        for (b in data) {
            val factor = b xor res[0]
            for (i in 0 until ecCount - 1) res[i] = res[i + 1]
            res[ecCount - 1] = 0
            for (i in 0 until ecCount) {
                res[i] = res[i] xor gfMul(gen[i + 1], factor)
            }
        }
        return res
    }

    fun encode(text: String): Array<BooleanArray>? {
        if (text.length > capacity(TOTAL_CODEWORDS.lastIndex)) return null
        val bytes = text.encodeToByteArray()
        val ver = (1..TOTAL_CODEWORDS.lastIndex).firstOrNull { capacity(it) >= bytes.size } ?: return null
        val totalCw = TOTAL_CODEWORDS[ver]
        val eccPerBlock = ECC_PER_BLOCK[ver]
        val blocks = NUM_BLOCKS[ver]
        val dataCwTotal = totalCw - eccPerBlock * blocks

        val bits = ArrayList<Int>(dataCwTotal * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        pushBits(0b0100, 4) // Byte mode
        pushBits(bytes.size, if (ver < 10) 8 else 16)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)
        val maxBits = dataCwTotal * 8
        pushBits(0, min(4, maxBits - bits.size))
        while (bits.size % 8 != 0) bits.add(0)
        var padIdx = 0
        while (bits.size < maxBits) {
            pushBits(if (padIdx % 2 == 0) 0xEC else 0x11, 8)
            padIdx++
        }

        val dataCw = IntArray(dataCwTotal) { i ->
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            v
        }

        val shortBlockLen = dataCwTotal / blocks
        val longBlocks = dataCwTotal % blocks
        val dataBlocks = ArrayList<IntArray>(blocks)
        val eccBlocks = ArrayList<IntArray>(blocks)
        var offset = 0
        for (b in 0 until blocks) {
            val len = shortBlockLen + if (b >= blocks - longBlocks) 1 else 0
            val block = dataCw.copyOfRange(offset, offset + len)
            offset += len
            dataBlocks.add(block)
            eccBlocks.add(rsCompute(block, eccPerBlock))
        }

        val interleaved = ArrayList<Int>(totalCw)
        val maxDataLen = shortBlockLen + if (longBlocks > 0) 1 else 0
        for (i in 0 until maxDataLen) {
            for (b in 0 until blocks) {
                if (i < dataBlocks[b].size) interleaved.add(dataBlocks[b][i])
            }
        }
        for (i in 0 until eccPerBlock) {
            for (b in 0 until blocks) interleaved.add(eccBlocks[b][i])
        }

        val size = ver * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        val isFunc = Array(size) { BooleanArray(size) }

        fun setFunc(r: Int, c: Int, black: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                modules[r][c] = black
                isFunc[r][c] = true
            }
        }

        fun drawFinder(row: Int, col: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = row + dr
                    val c = col + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val inBox = dr in 0..6 && dc in 0..6
                    val black = inBox && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 ||
                            (dr in 2..4 && dc in 2..4)
                        )
                    setFunc(r, c, black)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        val align = alignmentCenters(ver, size)
        for (r in align) {
            for (c in align) {
                if ((r == 6 && c == 6) || (r == 6 && c == size - 7) || (r == size - 7 && c == 6)) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val black = kotlin.math.max(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                        setFunc(r + dr, c + dc, black)
                    }
                }
            }
        }

        for (i in 8 until size - 8) {
            val black = i % 2 == 0
            setFunc(6, i, black)
            setFunc(i, 6, black)
        }
        setFunc(size - 8, 8, true)

        for (i in 0..8) {
            if (i != 6) {
                isFunc[8][i] = true
                isFunc[i][8] = true
            }
        }
        for (i in 0..7) {
            isFunc[8][size - 1 - i] = true
            isFunc[size - 1 - i][8] = true
        }
        if (ver >= 7) {
            for (i in 0 until 18) {
                val r = i / 3
                val c = size - 11 + (i % 3)
                isFunc[r][c] = true
                isFunc[c][r] = true
            }
        }

        // Place data bits (mask 0: (r + c) % 2 == 0)
        var bitIdx = 0
        val totalBits = interleaved.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (!isFunc[r][c]) {
                        val bit = if (bitIdx < totalBits) {
                            (interleaved[bitIdx / 8] ushr (7 - (bitIdx % 8))) and 1 == 1
                        } else {
                            false
                        }
                        bitIdx++
                        val mask = (r + c) % 2 == 0
                        modules[r][c] = bit xor mask
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // Format info for ECC-L (01) and Mask 0 (000) -> 0b01000 -> BCH = 0x77C4
        val fmt = 0x77C4
        for (i in 0..5) setFunc(8, i, ((fmt ushr (14 - i)) and 1) == 1)
        setFunc(8, 7, ((fmt ushr 8) and 1) == 1)
        setFunc(8, 8, ((fmt ushr 7) and 1) == 1)
        setFunc(7, 8, ((fmt ushr 6) and 1) == 1)
        for (i in 9..14) setFunc(14 - i, 8, ((fmt ushr (14 - i)) and 1) == 1)
        // The fixed dark module at [size - 8][8] is not a format bit.
        for (i in 0..6) setFunc(size - 1 - i, 8, ((fmt ushr (14 - i)) and 1) == 1)
        for (i in 7..14) setFunc(8, size - 15 + i, ((fmt ushr (14 - i)) and 1) == 1)

        if (ver >= 7) {
            var rem = ver shl 12
            for (i in 17 downTo 12) {
                if (((rem ushr i) and 1) != 0) rem = rem xor (0x1F25 shl (i - 12))
            }
            val verBits = (ver shl 12) or rem
            for (i in 0 until 18) {
                val black = ((verBits ushr i) and 1) == 1
                val r = i / 3
                val c = size - 11 + (i % 3)
                setFunc(r, c, black)
                setFunc(c, r, black)
            }
        }

        return modules
    }
}

@Composable
fun QrCodeCanvas(
    payload: String,
    modifier: Modifier = Modifier,
    darkColor: Color = Color.Black,
    lightColor: Color = Color.White
) {
    val matrix = remember(payload) { QrCodeEncoder.encode(payload) }
    Canvas(modifier = modifier.background(lightColor)) {
        val m = matrix ?: return@Canvas
        val n = m.size
        val quiet = 4
        // Whole device pixels avoid blurred gaps and preserve the four-module quiet zone.
        val available = min(size.width, size.height) / (n + quiet * 2)
        val cell = if (available >= 1f) available.toInt().toFloat() else available
        val offsetX = ((size.width - n * cell) / 2f).toInt().toFloat()
        val offsetY = ((size.height - n * cell) / 2f).toInt().toFloat()
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (m[r][c]) {
                    drawRect(
                        color = darkColor,
                        topLeft = Offset(offsetX + c * cell, offsetY + r * cell),
                        size = Size(cell, cell)
                    )
                }
            }
        }
    }
}
