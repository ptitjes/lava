package io.github.ptitjes.lava.core.crdt

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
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

public class AttributeMapSerializer<K, V : Quilted<V>>(
    keySerializer: KSerializer<K>,
    valueSerializer: KSerializer<V>,
) : KSerializer<AttributeMap<K, V>> {
    private val mapSerializer = MapSerializer(keySerializer, valueSerializer)
    override val descriptor: SerialDescriptor = mapSerializer.descriptor

    override fun serialize(encoder: Encoder, value: AttributeMap<K, V>) {
        mapSerializer.serialize(encoder, value.entries)
    }

    override fun deserialize(decoder: Decoder): AttributeMap<K, V> {
        val map = mapSerializer.deserialize(decoder)
        return AttributeMap(map)
    }
}

/**
 * Trivial unit-like [Quilted] block attribute type for span-only rich-text consumers (such as MD-LD
 * tests or inline-only sequences that do not track rich block formatting).
 */
@Serializable
public data object NoBlock : Quilted<NoBlock> {
    override fun piece(other: NoBlock): NoBlock = NoBlock

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()
}
