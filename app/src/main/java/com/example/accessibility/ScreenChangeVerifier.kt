package com.example.accessibility

import android.graphics.Bitmap
import kotlin.math.abs

/**
 * Lightweight local screen-change verifier inspired by OpenSkydive's `screen_changed`.
 * Downsamples screenshots to a tiny grayscale signature in pure Kotlin (no cloud tokens).
 */
data class ScreenSignature(
    val width: Int,
    val height: Int,
    val lumaGrid: IntArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScreenSignature) return false
        return width == other.width && height == other.height && lumaGrid.contentEquals(other.lumaGrid)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + lumaGrid.contentHashCode()
        return result
    }
}

data class ScreenDiffReport(
    val changed: Boolean,
    val meanAbsDiff: Float,
    val changedCellRatio: Float
)

object ScreenChangeVerifier {
    const val GRID_COLS = 16
    const val GRID_ROWS = 24
    private const val CELL_LUMA_DELTA_THRESHOLD = 18

    fun computeSignature(bitmap: Bitmap): ScreenSignature {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val grid = IntArray(GRID_COLS * GRID_ROWS)
        var idx = 0
        for (row in 0 until GRID_ROWS) {
            val py = (((row + 0.5f) / GRID_ROWS) * h).toInt().coerceIn(0, h - 1)
            for (col in 0 until GRID_COLS) {
                val px = (((col + 0.5f) / GRID_COLS) * w).toInt().coerceIn(0, w - 1)
                val color = bitmap.getPixel(px, py)
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                grid[idx++] = (r * 77 + g * 150 + b * 29) shr 8
            }
        }
        return ScreenSignature(width = GRID_COLS, height = GRID_ROWS, lumaGrid = grid)
    }

    fun compareSignatures(
        before: ScreenSignature,
        after: ScreenSignature,
        minMeanDiff: Float = 9.0f,
        minChangedRatio: Float = 0.12f
    ): ScreenDiffReport {
        val size = minOf(before.lumaGrid.size, after.lumaGrid.size)
        if (size == 0) return ScreenDiffReport(changed = false, meanAbsDiff = 0f, changedCellRatio = 0f)

        var totalDiff = 0L
        var changedCells = 0
        for (i in 0 until size) {
            val delta = abs(before.lumaGrid[i] - after.lumaGrid[i])
            totalDiff += delta
            if (delta >= CELL_LUMA_DELTA_THRESHOLD) {
                changedCells++
            }
        }
        val meanDiff = totalDiff.toFloat() / size.toFloat()
        val ratio = changedCells.toFloat() / size.toFloat()
        val changed = meanDiff >= minMeanDiff || ratio >= minChangedRatio
        return ScreenDiffReport(
            changed = changed,
            meanAbsDiff = meanDiff,
            changedCellRatio = ratio
        )
    }
}
