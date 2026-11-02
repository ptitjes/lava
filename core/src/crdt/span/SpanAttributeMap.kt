package io.github.ptitjes.lava.core.crdt.span

import io.github.ptitjes.lava.core.crdt.AttributeMap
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
 * A lattice-merging map of span attributes keyed by [SpanId], backed by [AttributeMap].
 *
 * Concurrent updates to the same [SpanId] merge deterministically via [Quilted.piece].
 */
@Serializable(with = SpanAttributeMapSerializer::class)
public class SpanAttributeMap<T : Quilted<T>> private constructor(
    public val delegate: AttributeMap<SpanId, T>,
) : Quilted<SpanAttributeMap<T>> {

    public constructor(entries: Map<SpanId, T> = emptyMap()) : this(AttributeMap(entries))

    public val entries: Map<SpanId, T> get() = delegate.entries

    override fun piece(other: SpanAttributeMap<T>): SpanAttributeMap<T> {
        if (entries.isEmpty()) return other
        if (other.entries.isEmpty()) return this
        return SpanAttributeMap(delegate.piece(other.delegate))
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    public operator fun get(key: SpanId): T? = delegate[key]
    public fun containsKey(key: SpanId): Boolean = delegate.containsKey(key)
    public fun isEmpty(): Boolean = delegate.isEmpty()
    public fun isNotEmpty(): Boolean = delegate.isNotEmpty()
    public val size: Int get() = delegate.size
    public val keys: Set<SpanId> get() = delegate.keys
    public val values: Collection<T> get() = delegate.values

    public fun put(key: SpanId, value: T): Pair<SpanAttributeMap<T>, SpanAttributeMap<T>> {
        val (newDelegate, deltaDelegate) = delegate.put(key, value)
        return SpanAttributeMap(newDelegate) to SpanAttributeMap(deltaDelegate)
    }

    public fun set(key: SpanId, value: T): Pair<SpanAttributeMap<T>, SpanAttributeMap<T>> {
        val (newDelegate, deltaDelegate) = delegate.set(key, value)
        return SpanAttributeMap(newDelegate) to SpanAttributeMap(deltaDelegate)
    }

    public fun delete(key: SpanId): Pair<SpanAttributeMap<T>, SpanAttributeMap<T>> {
        if (!delegate.containsKey(key)) return this to empty()
        val (newDelegate, deltaDelegate) = delegate.delete(key)
        return SpanAttributeMap(newDelegate) to SpanAttributeMap(deltaDelegate)
    }

    /**
     * Remove all entries whose [SpanId] keys are in [keys] (used during causal GC compaction).
     */
    public fun removeAll(keys: Collection<SpanId>): SpanAttributeMap<T> {
        val updated = delegate.removeAll(keys)
        return if (updated === delegate) this else SpanAttributeMap(updated)
    }

    public fun purge(keysToPurge: Set<SpanId>): SpanAttributeMap<T> = removeAll(keysToPurge)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpanAttributeMap<*>) return false
        return entries == other.entries
    }

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "SpanAttributeMap(entries=$entries)"

    public companion object {
        public fun <T : Quilted<T>> empty(): SpanAttributeMap<T> = SpanAttributeMap()
        public fun <T : Quilted<T>> of(spanId: SpanId, payload: T): SpanAttributeMap<T> =
            SpanAttributeMap(mapOf(spanId to payload))
    }
}

public class SpanAttributeMapSerializer<T : Quilted<T>>(
    payloadSerializer: KSerializer<T>,
) : KSerializer<SpanAttributeMap<T>> {
    private val mapSerializer = MapSerializer(SpanId.serializer(), payloadSerializer)
    override val descriptor: SerialDescriptor = mapSerializer.descriptor

    override fun serialize(encoder: Encoder, value: SpanAttributeMap<T>) {
        mapSerializer.serialize(encoder, value.entries)
    }

    override fun deserialize(decoder: Decoder): SpanAttributeMap<T> {
        val map = mapSerializer.deserialize(decoder)
        return SpanAttributeMap(map)
    }
}
