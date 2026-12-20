package com.apikun.obamify.core

import kotlin.math.sqrt

/**
 * Port of src/app/morph_sim.rs — the boids-style simulation that flies every
 * source pixel from its original grid position to its obamified destination.
 * Positions live in "render space" (0..renderSize) and are stored as a flat
 * FloatArray of xy pairs.
 */
class MorphSim(val name: String) {

    class Cell(
        var srcx: Float,
        var srcy: Float,
        var dstx: Float,
        var dsty: Float,
        var dstForce: Float,
    ) {
        var velx: Float = 0f
        var vely: Float = 0f
        var accx: Float = 0f
        var accy: Float = 0f
        var age: Int = 0
        var strokeId: Int = 0

        constructor() : this(0f, 0f, 0f, 0f, 0f)
    }

    val cells = mutableListOf<Cell>()
    var reversed: Boolean = false
        private set

    fun switch() {
        for (cell in cells) {
            val tx = cell.srcx; cell.srcx = cell.dstx; cell.dstx = tx
            val ty = cell.srcy; cell.srcy = cell.dsty; cell.dsty = ty
            cell.age = 0
        }
        reversed = !reversed
    }

    fun setAssignments(assignments: IntArray, renderSize: Int) {
        val width = sqrt(cells.size.toFloat()).toInt()
        if (width == 0) return
        val pixelsize = renderSize.toFloat() / width
        for (dstIdx in assignments.indices) {
            val srcIdx = assignments[dstIdx]
            val srcX = (srcIdx % width).toFloat()
            val srcY = (srcIdx / width).toFloat()
            val dstX = (dstIdx % width).toFloat()
            val dstY = (dstIdx / width).toFloat()
            val prev = cells[srcIdx]
            cells[srcIdx] = Cell(
                (srcX + 0.5f) * pixelsize,
                (srcY + 0.5f) * pixelsize,
                (dstX + 0.5f) * pixelsize,
                (dstY + 0.5f) * pixelsize,
                prev.dstForce,
            ).apply {
                age = prev.age
                strokeId = prev.strokeId
            }
        }
    }

    fun preparePlay(positions: FloatArray, reverse: Boolean) {
        if (reversed == reverse) {
            for (i in cells.indices) {
                positions[2 * i] = cells[i].srcx
                positions[2 * i + 1] = cells[i].srcy
                cells[i].age = 0
            }
        } else {
            for (i in cells.indices) {
                positions[2 * i] = cells[i].dstx
                positions[2 * i + 1] = cells[i].dsty
            }
            switch()
        }
    }

    fun update(positions: FloatArray, renderSize: Int) {
        val n = cells.size
        if (n == 0) return
        val gridSize = sqrt(n.toFloat())
        val grid = gridSize.toInt()
        val pixelSize = renderSize.toFloat() / gridSize

        // Bucket seeds by their current grid cell (counting sort into flat arrays).
        val counts = IntArray(grid * grid + 1)
        for (i in 0 until n) {
            val x = positions[2 * i] / pixelSize
            val y = positions[2 * i + 1] / pixelSize
            val col = x.toInt().coerceIn(0, grid - 1)
            val row = y.toInt().coerceIn(0, grid - 1)
            counts[row * grid + col + 1]++
        }
        for (i in 1 until counts.size) counts[i] += counts[i - 1]
        val bucketStart = counts.copyOf()
        val order = IntArray(n)
        for (i in 0 until n) {
            val x = positions[2 * i] / pixelSize
            val y = positions[2 * i + 1] / pixelSize
            val col = x.toInt().coerceIn(0, grid - 1)
            val row = y.toInt().coerceIn(0, grid - 1)
            val idx = row * grid + col
            order[counts[idx]++] = i
        }
        // counts[idx] now == end of bucket idx; bucketStart[idx] == start.

        // Pass A: wall + destination forces
        for (i in 0 until n) {
            val cell = cells[i]
            val px = positions[2 * i]
            val py = positions[2 * i + 1]
            // wall force
            val wallSpace = pixelSize * PERSONAL_SPACE * 0.5f
            if (px < wallSpace) {
                cell.accx += (wallSpace - px) / wallSpace
            } else if (px > renderSize - wallSpace) {
                cell.accx -= (px - (renderSize - wallSpace)) / wallSpace
            }
            if (py < wallSpace) {
                cell.accy += (wallSpace - py) / wallSpace
            } else if (py > renderSize - wallSpace) {
                cell.accy -= (py - (renderSize - wallSpace)) / wallSpace
            }
            // destination force
            val elapsed = cell.age / 60f
            val factor = if (cell.dstForce == 0f) 0.1f else factorCurve(elapsed * cell.dstForce)
            val dx = cell.dstx - px
            val dy = cell.dsty - py
            val dist = sqrt(dx * dx + dy * dy)
            cell.accx += dx * dist * factor / renderSize
            cell.accy += dy * dist * factor / renderSize
        }

        // Pass B: neighbor forces + alignment (3x3 neighborhood buckets)
        for (i in 0 until n) {
            val px = positions[2 * i]
            val py = positions[2 * i + 1]
            val col = (px / pixelSize).toInt().coerceIn(0, grid - 1)
            val row = (py / pixelSize).toInt().coerceIn(0, grid - 1)
            var avgXvel = 0f
            var avgYvel = 0f
            var count = 0f
            for (dy in 0..2) {
                for (dx in 0..2) {
                    // faithful to the original's quirky bounds check
                    if (col + dx == 0 || row + dy == 0 ||
                        col + dx >= grid || row + dy >= grid
                    ) continue
                    val ncol = col + dx - 1
                    val nrow = row + dy - 1
                    val nindex = nrow * grid + ncol
                    val start = bucketStart[nindex]
                    val end = counts[nindex]
                    for (bi in start until end) {
                        val other = order[bi]
                        if (other == i) continue
                        val cell = cells[i]
                        val opx = positions[2 * other]
                        val opy = positions[2 * other + 1]
                        val weight = cell.neighbourForce(px, py, opx, opy, pixelSize)
                        if (cell.strokeId == cells[other].strokeId) {
                            cell.applyStrokeAttraction(px, py, opx, opy, weight)
                        }
                        avgXvel += cells[other].velx * weight
                        avgYvel += cells[other].vely * weight
                        count += weight
                    }
                }
            }
            if (count > 0f) {
                avgXvel /= count
                avgYvel /= count
                val cell = cells[i]
                cell.accx += (avgXvel - cell.velx) * ALIGNMENT_FACTOR
                cell.accy += (avgYvel - cell.vely) * ALIGNMENT_FACTOR
            }
        }

        // Pass C: integrate
        for (i in 0 until n) {
            val cell = cells[i]
            cell.velx += cell.accx
            cell.vely += cell.accy
            cell.accx = 0f
            cell.accy = 0f
            cell.velx *= 0.97f
            cell.vely *= 0.97f
            positions[2 * i] += cell.velx.coerceIn(-MAX_VELOCITY, MAX_VELOCITY)
            positions[2 * i + 1] += cell.vely.coerceIn(-MAX_VELOCITY, MAX_VELOCITY)
            cell.age++
        }
    }

    private fun factorCurve(x: Float): Float =
        (x * x * x).coerceAtMost(1000f)

    private fun Cell.neighbourForce(
        px: Float, py: Float,
        ox: Float, oy: Float,
        pixelSize: Float,
    ): Float {
        val dx = ox - px
        val dy = oy - py
        val dist = sqrt(dx * dx + dy * dy)
        val personalSpace = pixelSize * PERSONAL_SPACE
        val weight = (1f / dist) * (personalSpace - dist) / personalSpace
        if (dist > 0f && dist < personalSpace) {
            accx -= dx * weight
            accy -= dy * weight
        } else if (dist == 0f) {
            // deterministic nudge when exactly overlapping
            accx += 0.025f
            accy -= 0.025f
        }
        return weight.coerceAtLeast(0f)
    }

    private fun Cell.applyStrokeAttraction(
        px: Float, py: Float,
        ox: Float, oy: Float,
        weight: Float,
    ) {
        accx += (ox - px) * weight * 0.8f
        accy += (oy - py) * weight * 0.8f
    }

    companion object {
        private const val PERSONAL_SPACE = 0.95f
        private const val MAX_VELOCITY = 6f
        private const val ALIGNMENT_FACTOR = 0.8f

        class SimInit(
            val seedCount: Int,
            val seeds: FloatArray,
            val colors: IntArray,
            val sim: MorphSim,
        )

        /** Port of init_colors(). */
        fun initColors(renderSize: Int, source: RawImage): Pair<FloatArray, IntArray> {
            val width = source.width
            val height = source.height
            require(width == height)
            val n = width * height
            val pixelsize = renderSize.toFloat() / width
            val seeds = FloatArray(2 * n)
            val colors = IntArray(n)
            for (y in 0 until width) {
                for (x in 0 until width) {
                    val i = y * width + x
                    seeds[2 * i] = (x + 0.5f) * pixelsize
                    seeds[2 * i + 1] = (y + 0.5f) * pixelsize
                    colors[i] = source.pixels[i] or (0xFF shl 24)
                }
            }
            return seeds to colors
        }

        /** Port of init_image(): build sim from a finished preset. */
        fun initImage(renderSize: Int, source: Preset): SimInit {
            val img = RawImage(source.width, source.height, source.sourceImg)
            val (seeds, colors) = initColors(renderSize, img)
            val sim = MorphSim(source.name)
            repeat(seeds.size / 2) { sim.cells.add(Cell()) }
            sim.setAssignments(source.assignments, renderSize)
            for (cell in sim.cells) cell.dstForce = 0.13f
            return SimInit(seeds.size / 2, seeds, colors, sim)
        }

        /** Port of init_canvas(): blank identity canvas for draw mode. */
        fun initCanvas(renderSize: Int, source: RawImage, name: String): SimInit {
            val n = source.width * source.height
            val (seeds, colors) = initColors(renderSize, source)
            val sim = MorphSim(name)
            repeat(n) { sim.cells.add(Cell()) }
            val assignments = IntArray(n) { it }
            sim.setAssignments(assignments, renderSize)
            return SimInit(seeds.size / 2, seeds, colors, sim)
        }
    }
}
