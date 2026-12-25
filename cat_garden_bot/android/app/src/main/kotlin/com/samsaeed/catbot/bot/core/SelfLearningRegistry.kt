package com.samsaeed.catbot.bot.core

import java.io.File

data class ItemProfile(
    val id: Int,
    val features: Features,
    var observations: Int = 1,
    var validMerges: Int = 0,
    var failStreak: Int = 0,
    var unmergeable: Boolean = false,
)

enum class MergeOutcome { SUCCESS, FAILED, AMBIGUOUS }

/** Online clustering of cell images into item ids, with merge outcomes remembered per id. */
class SelfLearningRegistry(
    private val file: File? = null,
    var threshold: Double = 0.90,
    private val maxItems: Int = 600,
) {
    private val items = LinkedHashMap<Int, ItemProfile>()
    private var nextId = 1
    private var dirty = false

    init { load() }

    @get:Synchronized val size get() = items.size
    @Synchronized fun get(id: Int) = items[id]
    @Synchronized fun all(): List<ItemProfile> = items.values.map { it.copy() }

    /** Returns the matching item id, registering a new one if needed. Null when the registry is full. */
    @Synchronized
    fun classify(f: Features): Int? {
        var best: ItemProfile? = null
        var bestScore = 0.0
        for (item in items.values) {
            val s = Similarity.score(f, item.features)
            if (s > bestScore) { bestScore = s; best = item }
        }
        if (best != null && bestScore >= threshold) {
            best.observations++
            return best.id
        }
        if (items.size >= maxItems) return null
        val id = nextId++
        items[id] = ItemProfile(id, f)
        dirty = true
        return id
    }

    @Synchronized fun canMerge(id: Int) = items[id]?.unmergeable == false

    @Synchronized
    fun clearFailures() { items.values.forEach { it.failStreak = 0 } }

    @Synchronized
    fun clearTemporaryBlocks() { items.values.forEach { it.failStreak = 0; it.unmergeable = false } }

    /** Returns true if this outcome newly blocked the item for this play session. */
    @Synchronized
    fun recordMerge(id: Int, outcome: MergeOutcome): Boolean {
        val item = items[id] ?: return false
        var blacklisted = false
        when (outcome) {
            MergeOutcome.SUCCESS -> { item.validMerges++; clearFailures(); dirty = true }
            MergeOutcome.FAILED -> {
                items.values.forEach { if (it.id != id) it.failStreak = 0 }
                item.failStreak++
                if (item.failStreak >= FAIL_LIMIT && !item.unmergeable) {
                    item.unmergeable = true
                    blacklisted = true
                }
            }
            MergeOutcome.AMBIGUOUS -> clearFailures()
        }
        return blacklisted
    }

    @Synchronized
    fun unblock(id: Int) {
        items[id]?.apply { unmergeable = false; failStreak = 0; dirty = true }
    }

    @Synchronized
    fun reset() {
        items.clear(); nextId = 1; dirty = true
        save()
    }

    /** Writes atomically so a kill mid-write cannot corrupt the learned memory. */
    @Synchronized
    fun save() {
        val f = file ?: return
        if (!dirty) return
        val data = mapOf("version" to 2, "nextId" to nextId, "items" to items.values.map {
            mapOf(
                "id" to it.id, "obs" to it.observations, "merges" to it.validMerges,
                "f" to it.features.toMap(),
            )
        })
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(Json.encode(data))
        if (!tmp.renameTo(f)) { f.delete(); check(tmp.renameTo(f)) { "could not save learned memory" } }
        dirty = false
    }

    private fun load() {
        val f = file?.takeIf { it.exists() } ?: return
        try {
            val root = Json.decode(f.readText()) as Map<*, *>
            for (raw in root["items"] as List<*>) {
                val m = raw as Map<*, *>
                val features = Features.fromMap(m["f"] as Map<*, *>) ?: continue
                val id = m.int("id", 0)
                if (id <= 0) continue
                items[id] = ItemProfile(
                    id, features, m.int("obs", 1), m.int("merges", 0),
                )
            }
            nextId = maxOf(root.int("nextId", 1), (items.keys.maxOrNull() ?: 0) + 1)
        } catch (e: RuntimeException) {
            items.clear()
            f.copyTo(File(f.path + ".corrupt"), overwrite = true)
        }
    }

    companion object { const val FAIL_LIMIT = 3 }
}
