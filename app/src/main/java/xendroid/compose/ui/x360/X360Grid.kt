package xendroid.compose.ui.x360

import kotlin.math.abs

/**
 * Where a tile sits on a channel's grid, in cells: its column and row, and how many of each it
 * spans. Channels are written for the console's landscape grid (five columns, three rows).
 *
 * A channel that needs tiles a column and a half wide, or a row and a half tall (the games page),
 * counts in finer steps: [sx] steps to a column and [sy] to a row (1, 2 or 4), and every number
 * above is then in those steps.
 */
data class X360Cell(
    val col: Int, val row: Int, val w: Int = 1, val h: Int = 1,
    val sx: Int = 1, val sy: Int = 1,
) {
    init {
        require(sx > 0 && sy > 0 && FINE % sx == 0 && FINE % sy == 0) { "a cell is counted in whole, half or quarter steps" }
    }

    /** The same tile with columns and rows swapped: portrait lays the landscape grid on its side. */
    fun transposed(): X360Cell = X360Cell(row, col, h, w, sy, sx)

    /**
     * The same place counted in quarter columns and quarter rows, so tiles of channels laid on
     * different steps can be compared: moving between them, and hopping into the next channel.
     */
    fun normalized(): X360Cell {
        val fx = FINE / sx
        val fy = FINE / sy
        return X360Cell(col * fx, row * fy, w * fx, h * fy, FINE, FINE)
    }

    companion object {
        const val FINE = 4
    }
}

enum class X360Dir { LEFT, RIGHT, UP, DOWN }

/**
 * Controller movement over the dashboard's tiles, as on the console: the stick or the d-pad goes
 * to the nearest tile in that direction, preferring one that lines up with the tile it leaves.
 * Pure, so it is tested without a screen.
 */
object X360Grid {

    /** The tile [dir] of [from], or null at the channel's edge. */
    fun move(cells: List<X360Cell>, from: Int, dir: X360Dir): Int? {
        val c = cells.getOrNull(from) ?: return null
        val horizontal = dir == X360Dir.LEFT || dir == X360Dir.RIGHT
        var best: Int? = null
        var bestScore = Long.MAX_VALUE
        cells.forEachIndexed { i, t ->
            if (i == from) return@forEachIndexed
            val gap = when (dir) {
                X360Dir.RIGHT -> t.col - (c.col + c.w)
                X360Dir.LEFT -> c.col - (t.col + t.w)
                X360Dir.DOWN -> t.row - (c.row + c.h)
                X360Dir.UP -> c.row - (t.row + t.h)
            }
            if (gap < 0) return@forEachIndexed
            val score = if (horizontal) score(gap, c.row, c.h, t.row, t.h) else score(gap, c.col, c.w, t.col, t.w)
            if (score < bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    /**
     * Lines up first (spans that share a row, or a column), then the nearest, then the closest
     * centre; ties keep the earlier tile, so the channel's own order decides.
     */
    private fun score(gap: Int, a: Int, aSpan: Int, b: Int, bSpan: Int): Long {
        // 0 when the spans overlap, 1 when they only touch, more as they drift apart.
        val apart = maxOf(0, maxOf(a, b) - minOf(a + aSpan, b + bSpan) + 1)
        val centre = abs((2 * a + aSpan) - (2 * b + bSpan))
        return apart * 1_000_000L + gap * 1_000L + centre
    }

    /**
     * The tile a move lands on when it leaves a channel [dir] into the next: the new channel's
     * nearest edge (its first column going right, its last going left), at the row closest to
     * [anchor2], twice the centre row of the tile left behind.
     */
    fun enter(cells: List<X360Cell>, dir: X360Dir, anchor2: Int): Int? {
        if (cells.isEmpty()) return null
        val horizontal = dir == X360Dir.LEFT || dir == X360Dir.RIGHT
        fun edge(t: X360Cell): Int = when (dir) {
            X360Dir.RIGHT -> t.col
            X360Dir.LEFT -> -(t.col + t.w)
            X360Dir.DOWN -> t.row
            X360Dir.UP -> -(t.row + t.h)
        }
        fun centre2(t: X360Cell): Int = if (horizontal) 2 * t.row + t.h else 2 * t.col + t.w
        return cells.indices.minWithOrNull(compareBy({ edge(cells[it]) }, { abs(centre2(cells[it]) - anchor2) }))
    }

    /**
     * Movement in a scrolling list of [n] items laid in lines of [cross]: the columns of a list
     * that scrolls sideways ([horizontal], filled top to bottom), or the rows of one that scrolls
     * down. Null at an edge, where the caller decides (the filters beside it, say).
     */
    fun lattice(i: Int, n: Int, cross: Int, horizontal: Boolean, dir: X360Dir): Int? {
        if (n <= 0 || cross <= 0 || i !in 0 until n) return null
        val line = i / cross
        val pos = i % cross
        val lastLine = (n - 1) / cross
        val alongPrev = if (horizontal) X360Dir.LEFT else X360Dir.UP
        val alongNext = if (horizontal) X360Dir.RIGHT else X360Dir.DOWN
        val acrossPrev = if (horizontal) X360Dir.UP else X360Dir.LEFT
        return when (dir) {
            acrossPrev -> if (pos > 0) i - 1 else null
            alongPrev -> if (line > 0) i - cross else null
            alongNext -> if (line < lastLine) minOf(i + cross, n - 1) else null
            else -> if (pos < cross - 1 && i + 1 < n) i + 1 else null
        }
    }
}
