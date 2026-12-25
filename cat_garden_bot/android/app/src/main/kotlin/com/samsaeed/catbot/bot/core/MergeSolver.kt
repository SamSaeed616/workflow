package com.samsaeed.catbot.bot.core

import kotlin.math.abs

data class MergePair(val from: Int, val to: Int, val itemId: Int)

object MergeSolver {
    /** [cells] holds an item id per cell, null for empty or excluded cells. */
    fun best(cells: List<Int?>, mapper: GridMapper, registry: SelfLearningRegistry): MergePair? {
        val groups = cells.indices.filter { cells[it] != null }.groupBy { cells[it]!! }
        val id = groups.keys
            .filter { groups.getValue(it).size >= 2 && registry.canMerge(it) }
            .maxWithOrNull(
                compareBy<Int> { if ((registry.get(it)?.validMerges ?: 0) > 0) 1 else 0 }
                    .thenBy { groups.getValue(it).size }
                    .thenByDescending { it },
            ) ?: return null
        val positions = groups.getValue(id)
        fun distance(a: Int, b: Int) =
            abs(mapper.row(a) - mapper.row(b)) + abs(mapper.col(a) - mapper.col(b))
        return positions.flatMap { a -> positions.filter { it > a }.map { b -> MergePair(a, b, id) } }
            .minByOrNull { distance(it.from, it.to) }
    }
}
