package com.apikun.obamify.core

import kotlin.math.floor
import kotlin.random.Random

/**
 * Core obamification algorithms — ported from src/app/calculate/mod.rs and
 * util.rs of the original Rust implementation (Spu7Nix/obamify, MIT license).
 */
object ObamifyCore {

    const val SWAPS_PER_GENERATION_PER_PIXEL = 128

    /**
     * Port of the `heuristic` function. Color difference weighted by
     * [colorWeight] plus squared spatial distance weighted by [spatialWeight].
     */
    inline fun heuristic(
        aposX: Int, aposY: Int,
        bposX: Int, bposY: Int,
        ar: Int, ag: Int, ab: Int,
        br: Int, bg: Int, bb: Int,
        colorWeight: Long, spatialWeight: Long,
    ): Long {
        val dx = (aposX - bposX).toLong()
        val dy = (aposY - bposY).toLong()
        val spatial = dx * dx + dy * dy
        val dr = (ar - br).toLong()
        val dg = (ag - bg).toLong()
        val db = (ab - bb).toLong()
        val color = dr * dr + dg * dg + db * db
        val s = spatial * spatialWeight
        return color * colorWeight + s * s
    }

    inline fun heuristicArgb(
        aposX: Int, aposY: Int,
        bposX: Int, bposY: Int,
        a: Int, b: Int,
        colorWeight: Long, spatialWeight: Long,
    ): Long = heuristic(
        aposX, aposY, bposX, bposY,
        a shr 16 and 0xFF, a shr 8 and 0xFF, a and 0xFF,
        b shr 16 and 0xFF, b shr 8 and 0xFF, b and 0xFF,
        colorWeight, spatialWeight,
    )

    /** Port of get_images(): cropped source pixels, target pixels, weights. */
    fun getImages(
        source: RawImage,
        settings: GenerationSettings,
    ): Triple<IntArray, IntArray, LongArray> {
        val src = settings.sourceCropScale.apply(source, settings.sidelen)
        val (target, weights) = settings.getTarget()
        check(src.pixels.size == target.pixels.size) { "source/target size mismatch" }
        return Triple(src.pixels, target.pixels, weights)
    }

    /** Port of make_new_img(): result color for every cell, given assignments. */
    fun makeImageColors(sourcePixels: IntArray, assignments: IntArray): IntArray {
        val img = IntArray(assignments.size)
        for (i in assignments.indices) {
            img[i] = sourcePixels[assignments[i]]
        }
        return img
    }

    /**
     * Port of process_genetic(): stochastic swap hill-climbing with annealed
     * swap distance. Emits [ProgressMsg] updates through [sink].
     */
    fun processGenetic(
        source: RawImage,
        settings: GenerationSettings,
        sink: (ProgressMsg) -> Unit,
        cancelled: () -> Boolean,
    ) {
        val sidelen = settings.sidelen
        val n = sidelen * sidelen
        val (sourcePixels, targetPixels, weights) = getImages(source, settings)
        val proximity = settings.proximityImportance

        // pixels[i] = { srcX, srcY, argb, h } — src position/color never change,
        // only the cell a pixel currently occupies does (array slots swap).
        val srcX = IntArray(n)
        val srcY = IntArray(n)
        val argb = IntArray(n)
        val h = LongArray(n)
        for (i in 0 until n) {
            val x = i % sidelen
            val y = i / sidelen
            srcX[i] = x
            srcY[i] = y
            argb[i] = sourcePixels[i]
            h[i] = heuristicArgb(x, y, x, y, sourcePixels[i], targetPixels[i], weights[i], proximity)
        }

        val rng = Random(12345)
        val swapsPerGeneration = SWAPS_PER_GENERATION_PER_PIXEL * n
        var maxDist = sidelen

        while (true) {
            var swapsMade = 0
            var attempt = 0
            while (attempt < swapsPerGeneration) {
                attempt++
                val apos = rng.nextInt(n)
                val ax = apos % sidelen
                val ay = apos / sidelen
                val bx = (ax + rng.nextInt(-maxDist, maxDist + 1)).coerceIn(0, sidelen - 1)
                val by = (ay + rng.nextInt(-maxDist, maxDist + 1)).coerceIn(0, sidelen - 1)
                val bpos = by * sidelen + bx

                val tB = targetPixels[bpos]
                val tA = targetPixels[apos]

                val aOnB = heuristicArgb(srcX[apos], srcY[apos], bx, by, argb[apos], tB, weights[bpos], proximity)
                val bOnA = heuristicArgb(srcX[bpos], srcY[bpos], ax, ay, argb[bpos], tA, weights[apos], proximity)

                val improvementA = h[apos] - aOnB
                val improvementB = h[bpos] - bOnA
                if (improvementA + improvementB > 0) {
                    // swap the pixels (their src coords/colors travel with them)
                    var tmp = srcX[apos]; srcX[apos] = srcX[bpos]; srcX[bpos] = tmp
                    tmp = srcY[apos]; srcY[apos] = srcY[bpos]; srcY[bpos] = tmp
                    tmp = argb[apos]; argb[apos] = argb[bpos]; argb[bpos] = tmp
                    // pixel that was at apos now sits at bpos (heuristic aOnB),
                    // the one from bpos now sits at apos (heuristic bOnA)
                    val hTmp = h[apos]; h[apos] = bOnA; h[bpos] = aOnB
                    swapsMade++
                }
            }

            if (cancelled()) {
                sink(ProgressMsg.Cancelled)
                return
            }

            val assignments = IntArray(n)
            for (i in 0 until n) {
                assignments[i] = srcY[i] * sidelen + srcX[i]
            }

            if (maxDist < 4 && swapsMade < 10) {
                sink(ProgressMsg.Done(buildPreset(settings, sourcePixels, assignments)))
                return
            }

            sink(ProgressMsg.UpdatePreview(RawImage(sidelen, sidelen, makeImageColors(sourcePixels, assignments))))
            sink(ProgressMsg.Progress(1f - maxDist.toFloat() / sidelen))

            maxDist = floor(maxDist * 0.99f).toInt().coerceAtLeast(2)
        }
    }

    /**
     * Port of process_optimal(): exact maximum-weight assignment via the
     * Kuhn–Munkres algorithm (inlined from pathfinding::kuhn_munkres so we can
     * report progress and support cancellation). Extremely slow for high
     * resolutions — that is faithful to the original.
     */
    fun processOptimal(
        source: RawImage,
        settings: GenerationSettings,
        sink: (ProgressMsg) -> Unit,
        cancelled: () -> Boolean,
    ) {
        val sidelen = settings.sidelen
        val n = sidelen * sidelen
        val (sourcePixels, targetPixels, weights) = getImages(source, settings)
        val proximity = settings.proximityImportance

        fun w(row: Int, col: Int): Long {
            val x1 = row % sidelen
            val y1 = row / sidelen
            val x2 = col % sidelen
            val y2 = col / sidelen
            return -heuristicArgb(x1, y1, x2, y2, targetPixels[row], sourcePixels[col], weights[row], proximity)
        }

        val nx = n
        val ny = n
        val xy = IntArray(nx) { -1 }
        val yx = IntArray(ny) { -1 }
        val lx = LongArray(nx)
        val ly = LongArray(ny)
        for (row in 0 until nx) {
            var m = Long.MIN_VALUE
            for (col in 0 until ny) {
                val v = w(row, col)
                if (v > m) m = v
            }
            lx[row] = m
        }
        val sList = IntArray(nx + 1)
        var sCount = 0
        val alternating = IntArray(ny)
        val slack = LongArray(ny)
        val slackx = IntArray(ny)

        for (root in 0 until nx) {
            java.util.Arrays.fill(alternating, -1)
            sCount = 0
            sList[sCount++] = root
            for (y in 0 until ny) {
                slack[y] = lx[root] + ly[y] - w(root, y)
                slackx[y] = root
            }
            var yFound = -1
            while (true) {
                var delta = Long.MAX_VALUE
                var bestX = 0
                var bestY = 0
                for (yy in 0 until ny) {
                    if (alternating[yy] == -1 && slack[yy] < delta) {
                        delta = slack[yy]
                        bestX = slackx[yy]
                        bestY = yy
                    }
                }
                val y = bestY
                val x = bestX
                if (delta > 0) {
                    for (i in 0 until sCount) {
                        lx[sList[i]] -= delta
                    }
                    for (yy in 0 until ny) {
                        if (alternating[yy] != -1) {
                            ly[yy] += delta
                        } else {
                            slack[yy] -= delta
                        }
                    }
                }
                alternating[y] = x
                if (yx[y] == -1) {
                    yFound = y
                    break
                }
                val x2 = yx[y]
                sList[sCount++] = x2
                for (yy in 0 until ny) {
                    if (alternating[yy] == -1) {
                        val alt = lx[x2] + ly[yy] - w(x2, yy)
                        if (slack[yy] > alt) {
                            slack[yy] = alt
                            slackx[yy] = x2
                        }
                    }
                }
            }
            // inverse edges along the augmenting path
            var y = yFound
            while (y != -1) {
                val x = alternating[y]
                val prec = xy[x]
                yx[y] = x
                xy[x] = y
                y = prec
            }
            if (root % 100 == 0) {
                if (cancelled()) {
                    sink(ProgressMsg.Cancelled)
                    return
                }
                sink(ProgressMsg.Progress(root.toFloat() / nx))
                val partial = IntArray(nx) { i -> if (xy[i] == -1) 0 else xy[i] }
                sink(ProgressMsg.UpdatePreview(RawImage(sidelen, sidelen, makeImageColors(sourcePixels, partial))))
            }
        }

        val assignments = IntArray(nx) { xy[it] }
        sink(ProgressMsg.Done(buildPreset(settings, sourcePixels, assignments)))
    }

    private fun buildPreset(settings: GenerationSettings, sourcePixels: IntArray, assignments: IntArray): Preset =
        Preset(
            name = settings.name,
            width = settings.sidelen,
            height = settings.sidelen,
            sourceImg = sourcePixels.copyOf(),
            assignments = assignments,
        )
}

/** Progress messages sent from generation workers — port of ProgressMsg. */
sealed interface ProgressMsg {
    data class Progress(val fraction: Float) : ProgressMsg
    data class UpdatePreview(val image: RawImage) : ProgressMsg
    data class UpdateAssignments(val assignments: IntArray) : ProgressMsg
    data class Done(val preset: Preset) : ProgressMsg
    data class Error(val message: String) : ProgressMsg
    data object Cancelled : ProgressMsg
}
