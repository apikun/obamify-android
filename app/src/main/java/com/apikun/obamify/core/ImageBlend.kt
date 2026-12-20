package com.apikun.obamify.core

/**
 * Port of blend_rgb_images() from src/app/gui.rs — the "overlap preview" that
 * helps users align eyes between source and target faces. Original uses a
 * gaussian blur (sigma 1.5); we approximate with a small box blur.
 */
object ImageBlend {

    fun blendOverlap(a: RawImage, b: RawImage, alpha: Float): RawImage {
        require(a.width == b.width && a.height == b.height)
        val w = a.width
        val h = a.height
        val k = alpha.coerceIn(0f, 1f)
        val aBlur = boxBlur(a)
        val bBlur = boxBlur(b)
        val out = IntArray(w * h)
        for (i in 0 until w * h) {
            val pa = a.pixels[i]
            val pb = b.pixels[i]
            val ga = aBlur[i]
            val gb = bBlur[i]
            var r = 0
            var g = 0
            var bl = 0
            for (ch in 0 until 3) {
                val shift = 16 - 8 * ch
                val low = 0.5f * ((ga shr shift and 0xFF) + (gb shr shift and 0xFF))
                val highA = (pa shr shift and 0xFF) - (ga shr shift and 0xFF)
                val highB = (pb shr shift and 0xFF) - (gb shr shift and 0xFF)
                val v = (low + k * (highA + highB) + 0.5f).toInt().coerceIn(0, 255)
                when (ch) {
                    0 -> r = v
                    1 -> g = v
                    else -> bl = v
                }
            }
            out[i] = 0xFF shl 24 or (r shl 16) or (g shl 8) or bl
        }
        return RawImage(w, h, out)
    }

    /** One 3x3 box blur pass (edge-clamped). */
    private fun boxBlur(src: RawImage): IntArray {
        val w = src.width
        val h = src.height
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val c = src.pixels[yy * w + xx]
                        r += c shr 16 and 0xFF
                        g += c shr 8 and 0xFF
                        b += c and 0xFF
                        n++
                    }
                }
                out[y * w + x] = 0xFF shl 24 or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        return out
    }
}
