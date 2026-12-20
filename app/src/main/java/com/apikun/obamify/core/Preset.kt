package com.apikun.obamify.core

/**
 * Core data model for obamify — ported from src/app/preset.rs of the original
 * Rust implementation (Spu7Nix/obamify, MIT license).
 *
 * A [Preset] holds the (cropped, square) source image as ARGB pixels plus the
 * assignments vector: assignments[destinationCell] = sourceCellIndex.
 */
class Preset(
    val name: String,
    val width: Int,
    val height: Int,
    /** ARGB pixels, length == width * height */
    val sourceImg: IntArray,
    /** assignments[dst] = src, length == width * height */
    val assignments: IntArray,
)

/** Simple raster image in ARGB pixel format used throughout the core. */
class RawImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(pixels.size == width * height) { "pixel count mismatch" }
    }

    companion object {
        fun blank(size: Int, argb: Int = 0xFFFFFFFF.toInt()): RawImage =
            RawImage(size, size, IntArray(size * size) { argb })
    }
}

enum class Algorithm { OPTIMAL, GENETIC }

/**
 * Port of CropScale from src/app/calculate/util.rs.
 *
 * @param x     -1: all left, 0: center, 1: all right
 * @param y     -1: all top, 0: center, 1: all bottom
 * @param scale 1: fit within frame, >1: zoom in, <1: not allowed
 */
data class CropScale(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
) {
    fun apply(img: RawImage, sidelen: Int): RawImage {
        val w = img.width
        val h = img.height

        val s = scale.coerceAtLeast(1f)

        val baseSide = minOf(w, h).toFloat()
        var cropSide = kotlin.math.floor(baseSide / s)
        cropSide = cropSide.coerceAtLeast(1f)
        cropSide = cropSide.coerceAtMost(w.toFloat()).coerceAtMost(h.toFloat())

        val maxXOff = (w - cropSide).coerceAtLeast(0f)
        val maxYOff = (h - cropSide).coerceAtLeast(0f)

        val xn = (x.coerceIn(-1f, 1f) + 1f) * 0.5f
        val yn = (y.coerceIn(-1f, 1f) + 1f) * 0.5f

        val x0 = kotlin.math.floor(xn * maxXOff).toInt()
        val y0 = kotlin.math.floor(yn * maxYOff).toInt()
        val cs = cropSide.toInt()

        val cropped = crop(img, x0, y0, cs, cs)

        return if (cs == sidelen) {
            cropped
        } else {
            resizeBilinear(cropped, sidelen, sidelen)
        }
    }

    companion object {
        val IDENTITY = CropScale()

        fun crop(img: RawImage, x0: Int, y0: Int, cw: Int, ch: Int): RawImage {
            val out = IntArray(cw * ch)
            for (y in 0 until ch) {
                val srcRow = (y0 + y) * img.width + x0
                System.arraycopy(img.pixels, srcRow, out, y * cw, cw)
            }
            return RawImage(cw, ch, out)
        }

        /** Simple bilinear resize (stand-in for imageops::resize Lanczos3). */
        fun resizeBilinear(src: RawImage, newW: Int, newH: Int): RawImage {
            val out = IntArray(newW * newH)
            val sw = src.width
            val sh = src.height
            val xRatio = if (newW > 1) (sw - 1).toFloat() / (newW - 1) else 0f
            val yRatio = if (newH > 1) (sh - 1).toFloat() / (newH - 1) else 0f
            for (y in 0 until newH) {
                val fy = y * yRatio
                val y0 = fy.toInt().coerceIn(0, sh - 1)
                val y1 = (y0 + 1).coerceIn(0, sh - 1)
                val wy = fy - y0
                for (x in 0 until newW) {
                    val fx = x * xRatio
                    val x0 = fx.toInt().coerceIn(0, sw - 1)
                    val x1 = (x0 + 1).coerceIn(0, sw - 1)
                    val wx = fx - x0

                    val c00 = src.pixels[y0 * sw + x0]
                    val c10 = src.pixels[y0 * sw + x1]
                    val c01 = src.pixels[y1 * sw + x0]
                    val c11 = src.pixels[y1 * sw + x1]

                    val r = bilerp(c00 shr 16 and 0xFF, c10 shr 16 and 0xFF, c01 shr 16 and 0xFF, c11 shr 16 and 0xFF, wx, wy)
                    val g = bilerp(c00 shr 8 and 0xFF, c10 shr 8 and 0xFF, c01 shr 8 and 0xFF, c11 shr 8 and 0xFF, wx, wy)
                    val b = bilerp(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, wx, wy)
                    out[y * newW + x] = 0xFF shl 24 or (r shl 16) or (g shl 8) or b
                }
            }
            return RawImage(newW, newH, out)
        }

        private fun bilerp(v00: Int, v10: Int, v01: Int, v11: Int, wx: Float, wy: Float): Int {
            val top = v00 + (v10 - v00) * wx
            val bottom = v01 + (v11 - v01) * wx
            return (top + (bottom - top) * wy + 0.5f).toInt().coerceIn(0, 255)
        }
    }
}

/**
 * Port of GenerationSettings from src/app/calculate/util.rs.
 * The default obama target / weight images are injected by the platform layer.
 */
class GenerationSettings(
    var name: String,
    /** embedded target256.png (obama) */
    val defaultTarget: RawImage,
    /** embedded weights256.png */
    val defaultWeights: RawImage,
    var proximityImportance: Long = 13,
    var algorithm: Algorithm = Algorithm.GENETIC,
    var sidelen: Int = 128,
    var customTarget: RawImage? = null,
    var targetCropScale: CropScale = CropScale.IDENTITY,
    var sourceCropScale: CropScale = CropScale.IDENTITY,
) {
    /** Port of get_target(): returns cropped target pixels + per-cell weights. */
    fun getTarget(): Pair<RawImage, LongArray> {
        val target = targetCropScale.apply(getRawTarget(), sidelen)
        val weights: LongArray = if (customTarget != null) {
            LongArray(sidelen * sidelen) { 255L } // uniform weights
        } else {
            loadWeights(targetCropScale.apply(defaultWeights, sidelen))
        }
        return target to weights
    }

    fun getRawTarget(): RawImage = customTarget ?: defaultTarget

    fun setRawTarget(img: RawImage) {
        customTarget = img
    }

    companion object {
        fun loadWeights(source: RawImage): LongArray {
            val w = source.width
            val h = source.height
            val weights = LongArray(w * h)
            for (i in 0 until w * h) {
                weights[i] = (source.pixels[i] shr 16 and 0xFF).toLong()
            }
            return weights
        }
    }
}
