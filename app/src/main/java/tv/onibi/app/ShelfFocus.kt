package tv.onibi.app

/** The key includes its section and stable widget title so replacing or omitting other rows is harmless. */
internal data class ShelfFocus(val key: String, val row: Int, val column: Int) {
    fun resolve(rows: List<List<String>>): String? {
        rows.forEach { if (key in it) return key }
        val nearest = rows.indices.filter { rows[it].isNotEmpty() }
            .minByOrNull { kotlin.math.abs(it - row) } ?: return null
        val items = rows[nearest]
        return items[column.coerceIn(0, items.lastIndex)]
    }
}
