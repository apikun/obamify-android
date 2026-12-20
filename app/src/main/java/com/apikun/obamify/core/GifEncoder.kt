package com.apikun.obamify.core

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin animated GIF (GIF89a) encoder used by the "save gif" feature —
 * replacement for the `gif` + `color_quant` crates in the original Rust app.
 *
 * Provides a median-cut palette (stand-in for NeuQuant) built from the seed
 * colors, and a spec-compliant variable-width LZW compressor.
 */
object GifPalette {

    /**
     * Builds a palette of up to [maxColors] RGB colors using median cut.
     * Returns exactly 2^bits entries (padded to a power of two, at least 2),
     * sorted dark->light is not required; index lookups go through [nearest].
     */
    fun medianCut(argbColors: IntArray, maxColors: Int = 256): IntArray {
        // histogram of unique colors
        val hist = HashMap<Int, Long>()
        for (c in argbColors) {
            val rgb = c and 0xFFFFFF
            hist[rgb] = (hist[rgb] ?: 0L) + 1L
        }
        if (hist.isEmpty()) return intArrayOf(0x000000, 0xFFFFFF)

        data class Box(val indices: IntArray)

        val colors = hist.keys.toIntArray()
        val counts = IntArray(colors.size) { hist[colors[it]]!!.toInt() }

        var boxes = mutableListOf(Box(IntArray(colors.size) { it }))

        fun channelValues(box: Box, ch: Int): IntArray =
            IntArray(box.indices.size) { k ->
                val rgb = colors[box.indices[k]]
                when (ch) {
                    0 -> rgb shr 16 and 0xFF
                    1 -> rgb shr 8 and 0xFF
                    else -> rgb and 0xFF
                }
            }

        while (boxes.size < maxColors) {
            // pick the box with the largest channel range
            var bestIdx = -1
            var bestRange = -1
            var bestCh = 0
            for ((bi, box) in boxes.withIndex()) {
                if (box.indices.size < 2) continue
                for (ch in 0 until 3) {
                    val vals = channelValues(box, ch)
                    var mn = 255
                    var mx = 0
                    for (v in vals) {
                        if (v < mn) mn = v
                        if (v > mx) mx = v
                    }
                    val range = mx - mn
                    if (range > bestRange) {
                        bestRange = range
                        bestIdx = bi
                        bestCh = ch
                    }
                }
            }
            if (bestIdx < 0 || bestRange <= 0) break

            val box = boxes[bestIdx]
            val vals = channelValues(box, bestCh)
            // sort box indices by channel value
            val sorted = box.indices.copyOf()
            // simple sort paired with vals via boxed list
            val paired = sorted.withIndex().sortedBy { (_, i) ->
                val rgb = colors[i]
                when (bestCh) {
                    0 -> rgb shr 16 and 0xFF
                    1 -> rgb shr 8 and 0xFF
                    else -> rgb and 0xFF
                }
            }
            val sortedIndices = IntArray(paired.size) { paired[it].value }
            val sortedVals = IntArray(paired.size) { k ->
                val rgb = colors[sortedIndices[k]]
                when (bestCh) {
                    0 -> rgb shr 16 and 0xFF
                    1 -> rgb shr 8 and 0xFF
                    else -> rgb and 0xFF
                }
            }
            // weighted median split
            val totalCount = sortedVals.size // counts are all 1 here; weighted by unique count instead:
            var acc = 0L
            var half = 0L
            for (k in sortedIndices) half += counts[k]
            half /= 2
            var split = 0
            acc = 0
            for (k in 0 until sortedIndices.size) {
                acc += counts[sortedIndices[k]]
                split = k + 1
                if (acc > half && split < sortedIndices.size) break
            }
            if (split <= 0) split = 1
            if (split >= sortedIndices.size) split = sortedIndices.size - 1

            val first = sortedIndices.copyOf(split)
            val second = sortedIndices.copyOfRange(split, sortedIndices.size)
            boxes.removeAt(bestIdx)
            boxes.add(Box(first))
            boxes.add(Box(second))
            if (second.isEmpty()) break
        }

        // average color per box
        val palette = ArrayList<Int>(maxColors)
        for (box in boxes) {
            var r = 0L; var g = 0L; var b = 0L; var w = 0L
            for (i in box.indices) {
                val c = colors[i]
                val cnt = counts[i].toLong()
                r += (c shr 16 and 0xFF) * cnt
                g += (c shr 8 and 0xFF) * cnt
                b += (c and 0xFF) * cnt
                w += cnt
            }
            if (w == 0L) w = 1
            palette.add(((r / w).toInt() shl 16) or ((g / w).toInt() shl 8) or (b / w).toInt())
        }
        // pad to power of two >= 2
        var size = palette.size.coerceAtLeast(2)
        var bits = 1
        while (1 shl bits < size) bits++
        size = 1 shl bits
        while (palette.size < size) palette.add(palette.lastOrNull() ?: 0)
        return palette.toIntArray()
    }

    /** Nearest palette index for an RGB color, with memoization. */
    class Indexer(private val palette: IntArray) {
        private val cache = HashMap<Int, Int>()

        fun indexOf(argb: Int): Int {
            val rgb = argb and 0xFFFFFF
            val cached = cache[rgb]
            if (cached != null) return cached
            var best = 0
            var bestDist = Int.MAX_VALUE
            for (i in palette.indices) {
                val p = palette[i]
                val dr = (p shr 16 and 0xFF) - (rgb shr 16 and 0xFF)
                val dg = (p shr 8 and 0xFF) - (rgb shr 8 and 0xFF)
                val db = (p and 0xFF) - (rgb and 0xFF)
                val d = dr * dr + dg * dg + db * db
                if (d < bestDist) {
                    bestDist = d
                    best = i
                }
            }
            cache[rgb] = best
            return best
        }
    }
}

/**
 * Streaming GIF89a writer with infinite loop and LZW-compressed frames.
 */
class GifEncoder(
    private val width: Int,
    private val height: Int,
    paletteRgb: IntArray,
    /** 0 = loop forever, otherwise repeat count */
    private val repeat: Int = 0,
    private val out: ByteArrayOutputStream = ByteArrayOutputStream(),
) {
    private val palette: IntArray
    private val bits: Int
    private val lzw = LzwWriter(out)
    private var finished = false

    init {
        var p = paletteRgb.toMutableList()
        if (p.isEmpty()) p = mutableListOf(0, 0xFFFFFF)
        var b = 1
        while (1 shl b < p.size) b++
        bits = b
        val size = 1 shl bits
        while (p.size < size) p.add(p.last())
        palette = p.toIntArray()

        // Header
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // Logical screen descriptor
        writeShort(width)
        writeShort(height)
        out.write(0x80 or (0x7 shl 4) or (bits - 1)) // GCT flag, color res, size
        out.write(0) // background color index
        out.write(0) // pixel aspect ratio
        // Global color table
        for (c in palette) {
            out.write(c shr 16 and 0xFF)
            out.write(c shr 8 and 0xFF)
            out.write(c and 0xFF)
        }
        // Netscape looping extension
        out.write(0x21)
        out.write(0xFF)
        out.write(0x0B)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(0x03)
        out.write(0x01)
        writeShort(repeat)
        out.write(0x00)
    }

    /** Adds one frame from ARGB pixels with the given delay in centiseconds. */
    fun addFrame(argb: IntArray, delayCs: Int) {
        check(!finished) { "encoder finished" }
        require(argb.size == width * height)

        // Graphic control extension
        out.write(0x21)
        out.write(0xF9)
        out.write(0x04)
        out.write(0x04) // disposal = keep
        writeShort(delayCs)
        out.write(0x00) // no transparent index
        out.write(0x00)

        // Image descriptor
        out.write(0x2C)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        out.write(0x00) // no local color table, not interlaced

        // LZW-compressed image data
        val indexer = GifPalette.Indexer(palette)
        val indices = ByteArray(argb.size)
        for (i in argb.indices) {
            indices[i] = indexer.indexOf(argb[i]).toByte()
        }
        lzw.writeImage(indices, bits)
    }

    /** Current encoded size in bytes (for the 10MB cap check). */
    fun outputSize(): Int = out.size()

    /** Finishes the stream and returns the encoded GIF bytes. */
    fun finish(): ByteArray {
        if (!finished) {
            lzw.finish()
            out.write(0x3B) // trailer
            finished = true
        }
        return out.toByteArray()
    }

    private fun writeShort(v: Int) {
        out.write(v and 0xFF)
        out.write(v shr 8 and 0xFF)
    }
}

/** GIF variable-width LZW compressor writing into sub-blocks. */
class LzwWriter(private val out: ByteArrayOutputStream) {
    private val buf = ByteArrayOutputStream()
    private var bitBuf = 0
    private var bitCount = 0
    private var bytesInBlock = 0

    fun writeImage(indices: ByteArray, minCodeSizeBits: Int) {
        val minCodeSize = minCodeSizeBits.coerceAtLeast(2)
        out.write(minCodeSize)

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1

        var codeSize = minCodeSize + 1
        var maxCode = (1 shl codeSize) - 1
        val table = HashMap<Int, Int>()
        var nextCode = eoiCode + 1

        // reset block state for this image
        buf.reset()
        bitBuf = 0
        bitCount = 0
        bytesInBlock = 0

        fun emit(code: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                buf.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
                bytesInBlock++
                if (bytesInBlock == 255) {
                    flushBlock()
                }
            }
            // Grow the code size after emitting, if the number of table entries
            // inserted so far exceeds the current code size's capacity. This
            // mirrors the decoder, which bumps its code size after inserting
            // entry (1<<codeSize)-1 — i.e. before reading the NEXT code.
            if (nextCode > maxCode && codeSize < 12) {
                codeSize++
                maxCode = (1 shl codeSize) - 1
            }
        }

        emit(clearCode)

        if (indices.isEmpty()) {
            emit(eoiCode)
            flushRemaining()
            out.write(0x00) // block terminator
            return
        }

        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val existing = table[key]
            if (existing != null) {
                prefix = existing
            } else {
                emit(prefix)
                if (nextCode < 4096) {
                    table[key] = nextCode
                    nextCode++
                } else {
                    // table is full: emit clear code and reset
                    emit(clearCode)
                    table.clear()
                    nextCode = eoiCode + 1
                    codeSize = minCodeSize + 1
                    maxCode = (1 shl codeSize) - 1
                }
                prefix = k
            }
        }
        emit(prefix)
        emit(eoiCode)
        flushRemaining()
        out.write(0x00) // block terminator
    }

    fun finish() {
        // nothing to do — per-image streams are self-terminated
    }

    private fun flushBlock() {
        out.write(bytesInBlock)
        buf.writeTo(out)
        buf.reset()
        bytesInBlock = 0
    }

    private fun flushRemaining() {
        if (bitCount > 0) {
            buf.write(bitBuf and 0xFF)
            bitBuf = 0
            bitCount = 0
            bytesInBlock++
        }
        if (bytesInBlock > 0) {
            out.write(bytesInBlock)
            buf.writeTo(out)
            buf.reset()
            bytesInBlock = 0
        }
    }
}
