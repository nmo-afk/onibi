package tv.onibi.app

import android.view.View

/**
 * Links each horizontal row to its neighbours. Ragged rows keep the nearest
 * available column, and the edges stay on the current item.
 */
internal class TvFocus {
    private val rows = mutableListOf<List<View>>()

    fun addRow(views: List<View>) {
        if (views.isNotEmpty()) rows += views
    }

    fun apply() {
        for ((rowIndex, row) in rows.withIndex()) {
            for ((column, view) in row.withIndex()) {
                view.nextFocusLeftId = row[(column - 1).coerceAtLeast(0)].id
                view.nextFocusRightId = row[(column + 1).coerceAtMost(row.lastIndex)].id
                view.nextFocusUpId = verticalNeighbour(rowIndex, column, -1)?.id ?: view.id
                view.nextFocusDownId = verticalNeighbour(rowIndex, column, 1)?.id ?: view.id
            }
        }
    }

    private fun verticalNeighbour(row: Int, column: Int, offset: Int): View? {
        val destination = rows.getOrNull(row + offset) ?: return null
        return destination[column.coerceAtMost(destination.lastIndex)]
    }
}

// Left and Right cross a window boundary like any other adjacent card. Bound view count,
// but keep the full catalogue and re-find the focused ID after a refresh reorders it.
internal const val SHELF_WINDOW=40
internal fun shelfWindowStart(count: Int,previous: Int,target: Int): Int {
    val position=if (target in 0 until count) target else previous.coerceIn(0,(count-1).coerceAtLeast(0))
    return position/SHELF_WINDOW*SHELF_WINDOW
}
