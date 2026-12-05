package com.linguacall.app.avatar.lab

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * Rows of equal cells. The web lab builds rows of three and, in the tabbed layouts, dissolves them into one CSS grid so every tile has the same
 * width (`--tile-cols`: 3 for A, 4 for B and C). Here the number of [columns] can change at any time; cells in a row share the tallest height.
 */
internal class TileGrid(context: Context, columns: Int, private val gap: Int) : ViewGroup(context) {

    var columns = columns
        set(value) { if (field != value) { field = value; requestLayout() } }

    /** True when any cell is (or can become) a preview tile; grids of plain text buttons stay three columns wide. */
    val previewTiles: Boolean get() = (0 until childCount).any { (getChildAt(it) as? TileView)?.previewCapable == true }

    private fun cellWidth(total: Int) = ((total - gap * (columns - 1)) / columns).coerceAtLeast(0)

    private fun rowsHeights(widthSpec: Int): IntArray {
        val cell = MeasureSpecUtil.cell(cellWidth(MeasureSpec.getSize(widthSpec)))
        val visible = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        return visible.chunked(columns).map { row ->
            row.maxOf { child -> child.measure(cell, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); child.measuredHeight }
        }.toIntArray()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val heights = rowsHeights(widthMeasureSpec)
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val total = heights.sum() + gap * (heights.size - 1).coerceAtLeast(0)
        // second pass: every cell takes its row's height
        val cellW = MeasureSpecUtil.cell(cellWidth(width))
        val visible = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        visible.chunked(columns).forEachIndexed { r, row ->
            row.forEach { it.measure(cellW, MeasureSpec.makeMeasureSpec(heights[r], MeasureSpec.EXACTLY)) }
        }
        setMeasuredDimension(width, total)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cellW = cellWidth(r - l)
        var y = 0
        (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }.chunked(columns).forEach { row ->
            val h = row.maxOf(View::getMeasuredHeight)
            row.forEachIndexed { i, child ->
                val x = i * (cellW + gap)
                child.layout(x, y, x + cellW, y + h)
            }
            y += h + gap
        }
    }

    private object MeasureSpecUtil {
        fun cell(width: Int) = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
    }
}
