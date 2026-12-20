package com.apikun.obamify.core

import kotlin.math.sqrt

/**
 * Renders seed positions + colors into a solid-fill pixel grid. Used for the
 * main canvas and for GIF frame capture — the Android layer draws the same
 * rects via Compose; this CPU version is for capture and tests.
 */
object FrameRenderer {

    /**
     * @param seeds     flat xy pairs in [0, renderSize]
     * @param colors    ARGB color per seed
     * @param renderSize sim coordinate space size
     * @param outSize   output image side length
     */
    fun render(seeds: FloatArray, colors: IntArray, renderSize: Int, outSize: Int): IntArray {
        val n = colors.size
        val grid = sqrt(n.toFloat()).toInt()
        if (grid == 0 || outSize <= 0) return IntArray(0)
        val cellSim = renderSize.toFloat() / grid
        val cellOut = (cellSim * outSize / renderSize).toInt().coerceAtLeast(1)
        val out = IntArray(outSize * outSize)
        for (i in 0 until n) {
            val x = seeds[2 * i]
            val y = seeds[2 * i + 1]
            // cell centered on the seed position
            val x0 = (x - cellSim / 2).toInt()
            val y0 = (y - cellSim / 2).toInt()
            val c = colors[i]
            for (dy in 0 until cellOut) {
                val py = y0 + dy
                if (py < 0 || py >= outSize) continue
                val rowBase = py * outSize
                for (dx in 0 until cellOut) {
                    val px = x0 + dx
                    if (px < 0 || px >= outSize) continue
                    out[rowBase + px] = c
                }
            }
        }
        return out
    }
}
