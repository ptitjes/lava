package io.github.ptitjes.lava.core.editor.layout

import io.github.ptitjes.lava.core.crdt.BlockId
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

/**
 * Generic incremental layout cache keyed by [BlockId] and layout key [K].
 *
 * Guarantees $O(1)$ layout reuse for untouched blocks when editing any single block in a
 * virtualized document. Thread-safe for concurrent reads, writes, and evictions across
 * UI and background threads.
 */
@OptIn(ExperimentalAtomicApi::class)
public class IncrementalLayoutCache<K : Any, V : Any> {

    private data class CachedEntry<K : Any, V : Any>(
        val key: K,
        val value: V,
    )

    private val entriesRef = AtomicReference<Map<BlockId, CachedEntry<K, V>>>(emptyMap())
    private val _hitCount = AtomicLong(0L)
    private val _missCount = AtomicLong(0L)
    private val _invalidationCount = AtomicLong(0L)

    public val hitCount: Long get() = _hitCount.load()
    public val missCount: Long get() = _missCount.load()
    public val invalidationCount: Long get() = _invalidationCount.load()
    public val size: Int get() = entriesRef.load().size

    /**
     * Retrieve the cached value for [blockId] matching [key], or compute and store it on miss.
     */
    public fun getOrPut(blockId: BlockId, key: K, compute: (K) -> V): V {
        val current = entriesRef.load()
        val existing = current[blockId]
        if (existing != null && existing.key == key) {
            val _ = _hitCount.addAndFetch(1L)
            return existing.value
        }
        val _ = _missCount.addAndFetch(1L)
        val computed = compute(key)
        val newEntry = CachedEntry(key, computed)
        entriesRef.update { prev ->
            prev + (blockId to newEntry)
        }
        return computed
    }

    /**
     * Retrieve the cached value for [blockId] matching [key], or `null` on miss.
     */
    public fun get(blockId: BlockId, key: K): V? {
        val existing = entriesRef.load()[blockId]
        return if (existing != null && existing.key == key) {
            val _ = _hitCount.addAndFetch(1L)
            existing.value
        } else {
            val _ = _missCount.addAndFetch(1L)
            null
        }
    }

    /**
     * Store [value] for [blockId] and [key].
     */
    public fun put(blockId: BlockId, key: K, value: V) {
        val newEntry = CachedEntry(key, value)
        entriesRef.update { prev ->
            prev + (blockId to newEntry)
        }
    }

    /**
     * Explicitly invalidate the cached entry for [blockId].
     */
    public fun invalidate(blockId: BlockId): Boolean {
        var removed = false
        entriesRef.update { prev ->
            if (blockId in prev) {
                removed = true
                prev - blockId
            } else {
                prev
            }
        }
        if (removed) {
            val _ = _invalidationCount.addAndFetch(1L)
        }
        return removed
    }

    /**
     * Retain only entries whose [BlockId] is in [activeBlockIds], returning the set of evicted [BlockId]s.
     */
    public fun retainAll(activeBlockIds: Set<BlockId>): Set<BlockId> {
        var evicted: Set<BlockId> = emptySet()
        entriesRef.update { prev ->
            if (prev.isEmpty()) {
                evicted = emptySet()
                prev
            } else {
                val toEvict = prev.keys.filter { it !in activeBlockIds }.toSet()
                evicted = toEvict
                if (toEvict.isEmpty()) {
                    prev
                } else {
                    prev - toEvict
                }
            }
        }
        if (evicted.isNotEmpty()) {
            val _ = _invalidationCount.addAndFetch(evicted.size.toLong())
        }
        return evicted
    }

    /**
     * Clear all cached entries and reset counters.
     */
    public fun clear() {
        entriesRef.store(emptyMap())
        _hitCount.store(0L)
        _missCount.store(0L)
        _invalidationCount.store(0L)
    }
}
