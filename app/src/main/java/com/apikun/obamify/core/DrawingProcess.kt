package com.apikun.obamify.core

import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Port of src/app/calculate/drawing_process.rs — the continuously running
 * background process for Draw mode. The user paints strokes onto the canvas
 * colors; this worker keeps re-assigning pixels so the canvas morphs toward
 * the obama target while keeping painted strokes coherent.
 */
object DrawingProcess {

    const val DRAWING_CANVAS_SIZE = 128
    const val STROKE_REWARD: Long = -10000000000L
    const val DRAWING_ALPHA = 0.5f

    class DrawingPixel(val srcX: Int, val srcY: Int, var h: Long)

    /** Shared mutable canvas state (guarded by [lock]). */
    class CanvasState(val n: Int, frameCount: Int) {
        val lock = Any()
        /** ARGB colors for every cell of the 128x128 canvas. */
        val colors = IntArray(n)
        /** stroke id per cell (indexed by SOURCE position). */
        val strokeIds = IntArray(n)
        /** last edited frame per cell (indexed by SOURCE position). */
        val lastEdited = IntArray(n) { frameCount }

        fun snapshotColors(): IntArray = synchronized(lock) { colors.copyOf() }
        fun snapshotStrokeIds(): IntArray = synchronized(lock) { strokeIds.copyOf() }
    }

    /**
     * Port of stroke_reward(): heavily rewards swaps that place a pixel next
     * to a neighbour painted in the same stroke (keeps strokes contiguous).
     * Returns STROKE_REWARD (negative) when a same-stroke neighbour is found.
     */
    fun strokeReward(
        newpos: Int,
        strokeIdOfMoved: Int,
        pixels: Array<DrawingPixel>,
        strokeIds: IntArray,
    ): Long {
        val size = DRAWING_CANVAS_SIZE
        val x = newpos % size
        val y = newpos / size
        // 4-connected neighbours, matching the original
        val dirs = intArrayOf(0, -1, -1, 0, 1, 0, 0, 1)
        var d = 0
        while (d < dirs.size) {
            val nx = x + dirs[d]
            val ny = y + dirs[d + 1]
            d += 2
            if (nx < 0 || nx >= size || ny < 0 || ny >= size) continue
            val npos = ny * size + nx
            val np = pixels[npos]
            if (strokeIds[np.srcY * size + np.srcX] == strokeIdOfMoved) {
                return STROKE_REWARD
            }
        }
        return 0L
    }

    /** Port of max_dist(age): starts at canvas/4 and decays 0.99^(age/30). */
    fun maxDist(age: Int): Float =
        round((DRAWING_CANVAS_SIZE / 4f) * 0.99f.pow(age / 30))

    private fun Float.pow(e: Int): Float = Math.pow(this.toDouble(), e.toDouble()).toFloat()

    /**
     * Port of drawing_process_genetic(). Runs forever until the caller bumps
     * [currentId] away from [myId]. Emits new assignments whenever swaps were
     * made. [frameCount] is the frozen frame counter at spawn time, matching
     * the original's behaviour.
     */
    fun run(
        settings: GenerationSettings,
        state: CanvasState,
        frameCount: Int,
        myId: Int,
        currentId: AtomicInteger,
        onAssignments: (IntArray) -> Unit,
    ) {
        val size = DRAWING_CANVAS_SIZE
        val n = size * size
        // target image cropped to the drawing canvas size
        val (_, targetPixels, weights) = ObamifyCore.getImages(
            RawImage.blank(size, 0xFFFFFFFF.toInt()), settings
        )

        val pixels: Array<DrawingPixel>
        synchronized(state.lock) {
            val colorsSnap = state.snapshotColors()
            pixels = Array(n) { i ->
                val x = i % size
                val y = i / size
                val p = DrawingPixel(x, y, 0)
                p.h = ObamifyCore.heuristicArgb(
                    x, y, x, y, colorsSnap[i], targetPixels[i], weights[i], settings.proximityImportance
                ) + STROKE_REWARD
                p
            }
        }

        val rng = Random(12345)
        val swapsPerGeneration = ObamifyCore.SWAPS_PER_GENERATION_PER_PIXEL * n

        while (true) {
            val colorsSnap: IntArray
            val strokeIds: IntArray
            synchronized(state.lock) {
                colorsSnap = state.colors.copyOf()
                strokeIds = state.strokeIds.copyOf()
            }

            var swapsMade = 0
            for (attempt in 0 until swapsPerGeneration) {
                val apos = rng.nextInt(n)
                val ax = apos % size
                val ay = apos / size

                val ageA = (frameCount - state.lastEdited[pixels[apos].srcY * size + pixels[apos].srcX]).coerceAtLeast(0)
                val maxDistA = maxDist(ageA).toInt().coerceAtLeast(0)
                val bx = (ax + rng.nextInt(-maxDistA, maxDistA + 1)).coerceIn(0, size - 1)
                val by = (ay + rng.nextInt(-maxDistA, maxDistA + 1)).coerceIn(0, size - 1)
                val bpos = by * size + bx

                val ageB = (frameCount - state.lastEdited[pixels[bpos].srcY * size + pixels[bpos].srcX]).coerceAtLeast(0)
                val maxDistB = maxDist(ageB).toInt().coerceAtLeast(0)
                if (abs(bx - ax) > maxDistB || abs(by - ay) > maxDistB) continue

                val tA = targetPixels[apos]
                val tB = targetPixels[bpos]

                val pa = pixels[apos]
                val pb = pixels[bpos]
                val aOnB = ObamifyCore.heuristicArgb(
                    pa.srcX, pa.srcY, bx, by,
                    colorsSnap[pa.srcY * size + pa.srcX], tB, weights[bpos], settings.proximityImportance
                ) + strokeReward(bpos, strokeIds[pa.srcY * size + pa.srcX], pixels, strokeIds)
                val bOnA = ObamifyCore.heuristicArgb(
                    pb.srcX, pb.srcY, ax, ay,
                    colorsSnap[pb.srcY * size + pb.srcX], tA, weights[apos], settings.proximityImportance
                ) + strokeReward(apos, strokeIds[pb.srcY * size + pb.srcX], pixels, strokeIds)

                val improvementA = pa.h - aOnB
                val improvementB = pb.h - bOnA
                if (improvementA + improvementB > 0) {
                    // pixel A (pa) moves to bpos -> gets aOnB; pixel B moves to apos -> gets bOnA
                    pixels[apos] = pb
                    pixels[bpos] = pa
                    pa.h = aOnB
                    pb.h = bOnA
                    swapsMade++
                }
            }

            if (swapsMade > 0) {
                val assignments = IntArray(n)
                for (i in 0 until n) {
                    assignments[i] = pixels[i].srcY * size + pixels[i].srcX
                }
                onAssignments(assignments)
            }

            if (myId != currentId.get()) {
                return
            }
            Thread.yield()
        }
    }

    /**
     * Port of ObamifyApp::draw() — blends a stroke into the canvas colors.
     *
     * @param colorArgb stroke color; its alpha channel carries the blend factor
     * @param thickness 30 for the eraser, 50 for normal strokes (in render space)
     */
    fun paintStroke(
        state: CanvasState,
        seeds: FloatArray,
        lastX: Float?, lastY: Float,
        x: Float, y: Float,
        colorArgb: Int,
        thickness: Float,
        strokeId: Int,
        frameCount: Int,
        sim: MorphSim,
        renderSize: Int,
    ) {
        val transition = 10f
        val cr = colorArgb shr 16 and 0xFF
        val cg = colorArgb shr 8 and 0xFF
        val cb = colorArgb and 0xFF
        val alpha = (colorArgb ushr 24 and 0xFF) / 255f
        val n = state.colors.size
        synchronized(state.lock) {
            for (i in 0 until n) {
                val sx = seeds[2 * i]
                val sy = seeds[2 * i + 1]
                val lx = lastX ?: x
                val ly = lastY
                val dist = pointToLineDist(sx, sy, lx, ly, x, y)
                if (dist < thickness + transition) {
                    val a = ((thickness + transition - dist) / transition).coerceIn(0f, 1f) * alpha
                    val c = state.colors[i]
                    val oldR = c shr 16 and 0xFF
                    val oldG = c shr 8 and 0xFF
                    val oldB = c and 0xFF
                    val newR = ((1f - a) * oldR + a * cr + 0.5f).toInt().coerceIn(0, 255)
                    val newG = ((1f - a) * oldG + a * cg + 0.5f).toInt().coerceIn(0, 255)
                    val newB = ((1f - a) * oldB + a * cb + 0.5f).toInt().coerceIn(0, 255)
                    state.colors[i] = 0xFF shl 24 or (newR shl 16) or (newG shl 8) or newB

                    sim.cells[i].age = 0
                    sim.cells[i].dstForce = 0.05f + sqrt(strokeId * 0.004f)
                    sim.cells[i].strokeId = strokeId
                    state.strokeIds[i] = strokeId
                    state.lastEdited[i] = frameCount
                }
            }
        }
    }

    fun pointToLineDist(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0
        val dy = y1 - y0
        return if (dx == 0f && dy == 0f) {
            hypot(px - x0, py - y0)
        } else {
            val t = ((px - x0) * dx + (py - y0) * dy) / (dx * dx + dy * dy)
            when {
                t < 0f -> hypot(px - x0, py - y0)
                t > 1f -> hypot(px - x1, py - y1)
                else -> hypot(px - (x0 + t * dx), py - (y0 + t * dy))
            }
        }
    }

    private fun hypot(a: Float, b: Float): Float = sqrt(a * a + b * b)
}
