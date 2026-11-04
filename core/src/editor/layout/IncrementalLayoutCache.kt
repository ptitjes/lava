package io.github.ptitjes.lava.core.editor.layout

import io.github.ptitjes.lava.core.crdt.BlockId

/**
 * Generic incremental layout cache keyed by [BlockId] and layout key [K].
 *
 * Guarantees $O(1)$ layout reuse for untouched blocks when editing any single block in a
 * virtualized document.
 */
public class IncrementalLayoutCache<K : Any, V : Any> {

    private data class CachedEntry<K : Any, V : Any>(
        val key: K,
        val value: V,
    )

    private val entries = HashMap<BlockId, CachedEntry<K, V>>()
    private var _hitCount: Long = 0L
    private var _missCount: Long = 0L
    private var _invalidationCount: Long = 0L

    public val hitCount: Long get() = _hitCount
    public val missCount: Long get() = _missCount
    public val invalidationCount: Long get() = _invalidationCount
    public val size: Int get() = entries.size

    /**
     * Retrieve the cached value for [blockId] matching [key], or compute and store it on miss.
     */
    public fun getOrPut(blockId: BlockId, key: K, compute: (K) -> V): V {
        val existing = entries[blockId]
        if (existing != null && existing.key == key) {
            _hitCount++
            return existing.value
        }
        _missCount++
        val computed = compute(key)
        entries[blockId] = CachedEntry(key, computed)
        return computed
    }

    /**
     * Retrieve the cached value for [blockId] matching [key], or `null` on miss.
     */
    public fun get(blockId: BlockId, key: K): V? {
        val existing = entries[blockId]
        return if (existing != null && existing.key == key) {
            _hitCount++
            existing.value
        } else {
            _missCount++
            null
        }
    }

    /**
     * Store [value] for [blockId] and [key].
     */
    public fun put(blockId: BlockId, key: K, value: V) {
        entries[blockId] = CachedEntry(key, value)
    }

    /**
     * Explicitly invalidate the cached entry for [blockId].
     */
    public fun invalidate(blockId: BlockId): Boolean {
        val removed = entries.remove(blockId) != null
        if (removed) {
            _invalidationCount++
        }
        return removed
    }

    /**
     * Retain only entries whose [BlockId] is in [activeBlockIds], returning the set of evicted [BlockId]s.
     */
    public fun retainAll(activeBlockIds: Set<BlockId>): Set<BlockId> {
        if (entries.isEmpty()) return emptySet()
        val evicted = LinkedHashSet<BlockId>()
        val iterator = entries.keys.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            if (id !in activeBlockIds) {
                iterator.remove()
                evicted.add(id)
                _invalidationCount++
            }
        }
        return evicted
    }

    /**
     * Clear all cached entries and reset counters.
     */
    public fun clear() {
        entries.clear()
        _hitCount = 0L
        _missCount = 0L
        _invalidationCount = 0L
    }
}
