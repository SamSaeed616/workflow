package com.samsaeed.catbot.bot.core

import kotlin.math.roundToInt

data class PointN(val x: Float, val y: Float)
data class PointPx(val x: Float, val y: Float)
data class RectPx(val left: Int, val top: Int, val width: Int, val height: Int)

/** Board bounds in normalised [0,1] screen coordinates, so one calibration works at any resolution. */
data class Calibration(
    val rows: Int = 9,
    val cols: Int = 7,
    val left: Float = 0.04f,
    val top: Float = 0.26f,
    val right: Float = 0.96f,
    val bottom: Float = 0.84f,
) {
    init {
        require(rows in 1..20 && cols in 1..20) { "rows and cols must be 1..20" }
        require(left >= 0f && top >= 0f && right <= 1f && bottom <= 1f) { "bounds must be within 0..1" }
        require(right > left && bottom > top) { "bottom-right must be below and right of top-left" }
    }
}

class GridMapper(val cal: Calibration, private val innerFraction: Float = 0.7f) {
    val cellCount get() = cal.rows * cal.cols

    fun index(row: Int, col: Int) = row * cal.cols + col
    fun row(index: Int) = index / cal.cols
    fun col(index: Int) = index % cal.cols

    private fun cellW() = (cal.right - cal.left) / cal.cols
    private fun cellH() = (cal.bottom - cal.top) / cal.rows

    fun centerN(index: Int): PointN {
        require(index in 0 until cellCount) { "cell $index out of range" }
        return PointN(cal.left + (col(index) + 0.5f) * cellW(), cal.top + (row(index) + 0.5f) * cellH())
    }

    fun center(index: Int, screenW: Int, screenH: Int): PointPx =
        centerN(index).let { PointPx(it.x * screenW, it.y * screenH) }

    /** Central part of a cell: ignores borders and most sparkle effects. */
    fun innerRect(index: Int, screenW: Int, screenH: Int): RectPx {
        val c = center(index, screenW, screenH)
        val w = (cellW() * screenW * innerFraction).roundToInt().coerceAtLeast(1)
        val h = (cellH() * screenH * innerFraction).roundToInt().coerceAtLeast(1)
        return RectPx((c.x - w / 2f).roundToInt(), (c.y - h / 2f).roundToInt(), w, h)
    }

    /** Flat is necessary, not sufficient: compare the centre with the cell's own tile corners. */
    fun isEmpty(frame: Frame, index: Int, feature: Features, limit: Double): Boolean {
        if (feature.contrast >= limit) return false
        val center = centerN(index)
        val dx = cellW() * 0.42f
        val dy = cellH() * 0.42f
        return listOf(-dx, dx).all { x ->
            listOf(-dy, dy).all { y ->
                val rgb = frame.pixel(((center.x + x) * frame.width).toInt(), ((center.y + y) * frame.height).toInt())
                kotlin.math.abs((rgb shr 16 and 255) - feature.r) <= limit &&
                    kotlin.math.abs((rgb shr 8 and 255) - feature.g) <= limit &&
                    kotlin.math.abs((rgb and 255) - feature.b) <= limit
            }
        }
    }

    /** Cell containing a normalised point, or null when the point is off the board. */
    fun cellAt(p: PointN): Int? {
        if (p.x < cal.left || p.x >= cal.right || p.y < cal.top || p.y >= cal.bottom) return null
        val col = ((p.x - cal.left) / cellW()).toInt().coerceIn(0, cal.cols - 1)
        val row = ((p.y - cal.top) / cellH()).toInt().coerceIn(0, cal.rows - 1)
        return index(row, col)
    }
}
