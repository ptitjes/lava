package io.github.ptitjes.lava.core.text.crdt

import io.github.ptitjes.lava.core.foundation.util.deterministicHash64
import io.github.ptitjes.lava.core.foundation.util.splitMix64
import kotlin.collections.iterator
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * A generic lattice-merging map of CRDT attributes keyed by [K].
 *
 * Concurrent updates to the same key [K] merge deterministically via [Quilted.piece].
 */
@Serializable(with = AttributeMapSerializer::class)
public class AttributeMap<K, V : Quilted<V>>(
    public val entries: Map<K, V> = emptyMap(),
) : Quilted<AttributeMap<K, V>> {

    override fun piece(other: AttributeMap<K, V>): AttributeMap<K, V> {
        if (entries.isEmpty()) return other
        if (other.entries.isEmpty()) return this

        val merged = LinkedHashMap<K, V>(entries.size + other.entries.size)
        merged.putAll(entries)
        for ((k, v) in other.entries) {
            val existing = merged[k]
            merged[k] = if (existing != null) existing.piece(v) else v
        }
        return AttributeMap(merged)
    }

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    /** Maximum Lamport timestamp across all [StampedAttribute] values in this map. */
    public fun maxLamport(): Long {
        var max = 0L
        for (v in entries.values) {
            if (v is StampedAttribute<*>) {
                if (v.lamport > max) max = v.lamport
            }
        }
        return max
    }

    /**
     * Record the maximum Lamport timestamp per [ReplicaId] across all [StampedAttribute] values.
     */
    public fun collectAuthorLamports(into: MutableMap<us.tractat.kuilt.crdt.ReplicaId, Long>) {
        for (v in entries.values) {
            if (v is StampedAttribute<*>) {
                v.collectAuthorLamports(into)
            }
        }
    }

    /** Order-independent deterministic 64-bit digest of all entries in this map. */
    public fun digest(): Long {
        if (entries.isEmpty()) return 0L
        var acc = 0L
        for ((k, v) in entries) {
            val kh = splitMix64(deterministicHash64(k))
            val vh =
                splitMix64(
                    if (v is StampedAttribute<*>) v.digest() else deterministicHash64(v),
                )
            acc += splitMix64(kh xor (vh * 0x9E3779B97F4A7C15UL.toLong()))
        }
        return acc
    }

    /**
     * Return a minimal [AttributeMap] slice containing only registers newer than
     * [attributeLamports] per author, or [empty] if [attrsDigest] matches [digest].
     */
    @Suppress("UNCHECKED_CAST")
    public fun sliceSince(
        attributeLamports: Map<us.tractat.kuilt.crdt.ReplicaId, Long>,
        attrsDigest: Long,
    ): AttributeMap<K, V> {
        if (entries.isEmpty() || digest() == attrsDigest) return empty()
        val sliced = LinkedHashMap<K, V>()
        for ((k, v) in entries) {
            if (v is StampedAttribute<*>) {
                val slicedAttr = (v as StampedAttribute<V>).sliceSince(attributeLamports)
                if (slicedAttr != null) {
                    sliced[k] = slicedAttr
                }
            } else {
                sliced[k] = v
            }
        }
        return if (sliced.isEmpty()) empty() else AttributeMap(sliced)
    }

    public operator fun get(key: K): V? = entries[key]

    public fun containsKey(key: K): Boolean = entries.containsKey(key)

    public fun isEmpty(): Boolean = entries.isEmpty()

    public fun isNotEmpty(): Boolean = entries.isNotEmpty()

    public val size: Int
        get() = entries.size

    public val keys: Set<K>
        get() = entries.keys

    public val values: Collection<V>
        get() = entries.values

    /**
     * Insert or update [key] with [value], merging with any existing entry via [Quilted.piece].
     *
     * @return pair of `(newState, delta)`
     */
    public fun put(key: K, value: V): Pair<AttributeMap<K, V>, AttributeMap<K, V>> {
        val mergedValue = entries[key]?.piece(value) ?: value
        val newEntries = entries + (key to mergedValue)
        val newState = AttributeMap(newEntries)
        val delta = AttributeMap(mapOf(key to value))
        return newState to delta
    }

    /**
     * Insert or update multiple entries in a single allocation, merging each value with any
     * existing entry via [Quilted.piece].
     *
     * @return pair of `(newState, delta)`
     */
    public fun putAll(newEntries: Map<K, V>): Pair<AttributeMap<K, V>, AttributeMap<K, V>> {
        if (newEntries.isEmpty()) return this to empty()
        if (newEntries.size == 1) {
            val (k, v) = newEntries.entries.first()
            return put(k, v)
        }
        val merged = LinkedHashMap<K, V>(entries.size + newEntries.size)
        merged.putAll(entries)
        val deltaMap = LinkedHashMap<K, V>(newEntries.size)
        for ((k, v) in newEntries) {
            val existing = merged[k]
            merged[k] = if (existing != null) existing.piece(v) else v
            val existingDelta = deltaMap[k]
            deltaMap[k] = if (existingDelta != null) existingDelta.piece(v) else v
        }
        return AttributeMap(merged) to AttributeMap(deltaMap)
    }

    /**
     * Overwrite [key] with [value] directly without merging with the prior value (used for local
     * undo/redo restoration).
     */
    public fun set(key: K, value: V): Pair<AttributeMap<K, V>, AttributeMap<K, V>> {
        val newEntries = entries + (key to value)
        val newState = AttributeMap(newEntries)
        val delta = AttributeMap(mapOf(key to value))
        return newState to delta
    }

    public fun delete(key: K): Pair<AttributeMap<K, V>, AttributeMap<K, V>> {
        if (!entries.containsKey(key)) return this to empty()
        val newEntries = entries - key
        return AttributeMap(newEntries) to empty()
    }

    /** Remove all entries whose keys are in [keysToRemove] (used during causal GC compaction). */
    public fun removeAll(keysToRemove: Collection<K>): AttributeMap<K, V> {
        if (keysToRemove.isEmpty() || entries.isEmpty()) return this
        val keySet = keysToRemove as? Set<K> ?: keysToRemove.toSet()
        val newEntries = entries.filterKeys { it !in keySet }
        return if (newEntries.size == entries.size) this else AttributeMap(newEntries)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AttributeMap<*, *>) return false
        return entries == other.entries
    }

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "AttributeMap(entries=$entries)"

    public companion object {
        public fun <K, V : Quilted<V>> empty(): AttributeMap<K, V> = AttributeMap()

        public fun <K, V : Quilted<V>> of(key: K, value: V): AttributeMap<K, V> =
            AttributeMap(mapOf(key to value))
    }
}
