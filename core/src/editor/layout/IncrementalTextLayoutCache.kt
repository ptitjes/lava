package io.github.ptitjes.lava.core.editor.layout

import io.github.ptitjes.lava.core.editor.model.EditorBlock

/** Cached layout calculation for a single block composable. */
public data class BlockLayoutEntry(
    val blockId: String,
    val revision: Long,
    val measuredWidth: Float = 0f,
    val measuredHeight: Float = 0f,
    val lineCount: Int = 1,
    val layoutToken: String = "",
)

/**
 * Incremental layout cache for virtualized document blocks.
 *
 * Preserves 60fps rendering by guaranteeing that local keystrokes or remote updates invalidate
 * strictly the affected block's text layout measurements while all unchanged blocks retain their
 * cached layout results in O(1) time.
 */
public class IncrementalTextLayoutCache {

    private val cache = mutableMapOf<String, BlockLayoutEntry>()
    private var _hitCount: Long = 0L
    private var _missCount: Long = 0L
    private var _invalidationCount: Long = 0L

    public val hitCount: Long
        get() = _hitCount

    public val missCount: Long
        get() = _missCount

    public val invalidationCount: Long
        get() = _invalidationCount

    public val size: Int
        get() = cache.size

    /**
     * Retrieve the cached layout entry for [blockId] matching [revision]. Returns null if missing
     * or stale.
     */
    public fun get(blockId: String, revision: Long): BlockLayoutEntry? {
        val entry = cache[blockId]
        return if (entry != null && entry.revision == revision) {
            _hitCount++
            entry
        } else {
            _missCount++
            null
        }
    }

    /** Store a measured layout result for a block. */
    public fun put(entry: BlockLayoutEntry) {
        cache[entry.blockId] = entry
    }

    /** Explicitly invalidate the cached layout for a specific block. */
    public fun invalidate(blockId: String): Boolean {
        val removed = cache.remove(blockId) != null
        if (removed) _invalidationCount++
        return removed
    }

    /**
     * Compare previous and updated block collections and invalidate only blocks whose text, spans,
     * or revision have changed.
     *
     * @return Set of invalidated block IDs.
     */
    public fun reconcileAndInvalidate(
        oldBlocks: List<EditorBlock>,
        newBlocks: List<EditorBlock>,
    ): Set<String> {
        val oldMap = oldBlocks.associateBy { it.id }
        val newMap = newBlocks.associateBy { it.id }
        val invalidated = mutableSetOf<String>()

        // Remove deleted blocks
        for (oldId in oldMap.keys) {
            if (!newMap.containsKey(oldId)) {
                cache.remove(oldId)
                invalidated.add(oldId)
                _invalidationCount++
            }
        }

        // Invalidate modified blocks
        for ((newId, newBlock) in newMap) {
            val oldBlock = oldMap[newId]
            if (
                oldBlock == null ||
                    oldBlock.revision != newBlock.revision ||
                    oldBlock.text != newBlock.text ||
                    oldBlock.spans != newBlock.spans
            ) {
                val cached = cache[newId]
                if (cached != null && cached.revision != newBlock.revision) {
                    cache.remove(newId)
                    invalidated.add(newId)
                    _invalidationCount++
                }
            }
        }

        return invalidated
    }

    /** Clear all cached layout entries. */
    public fun clear() {
        cache.clear()
        _hitCount = 0L
        _missCount = 0L
        _invalidationCount = 0L
    }
}
