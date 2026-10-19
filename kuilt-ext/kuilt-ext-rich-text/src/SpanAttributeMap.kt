package us.tractat.kuilt.ext.richtext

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
 * A lattice-merging map of span attributes keyed by [SpanId].
 *
 * Concurrent updates to the same [SpanId] merge deterministically via [Quilted.piece].
 */
@Serializable(with = SpanAttributeMapSerializer::class)
public class SpanAttributeMap<T : Quilted<T>>(
    public val entries: Map<SpanId, T> = emptyMap(),
) : Quilted<SpanAttributeMap<T>> {

    override fun piece(other: SpanAttributeMap<T>): SpanAttributeMap<T> {
        if (entries.isEmpty()) return other
        if (other.entries.isEmpty()) return this

        val merged = HashMap<SpanId, T>(entries.size + other.entries.size)
        merged.putAll(entries)
        for ((k, v) in other.entries) {
            val existing = merged[k]
            merged[k] = if (existing != null) existing.piece(v) else v
        }
        return SpanAttributeMap(merged)
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    public operator fun get(key: SpanId): T? = entries[key]
    public fun get(key: String): T? = entries[SpanId(key)]
    public fun containsKey(key: SpanId): Boolean = entries.containsKey(key)
    public fun containsKey(key: String): Boolean = entries.containsKey(SpanId(key))
    public fun isEmpty(): Boolean = entries.isEmpty()
    public fun isNotEmpty(): Boolean = entries.isNotEmpty()
    public val size: Int get() = entries.size
    public val keys: Set<SpanId> get() = entries.keys
    public val values: Collection<T> get() = entries.values

    public fun put(key: SpanId, value: T): Pair<SpanAttributeMap<T>, SpanAttributeMap<T>> {
        val mergedValue = entries[key]?.piece(value) ?: value
        val newEntries = entries + (key to mergedValue)
        val newState = SpanAttributeMap(newEntries)
        val delta = SpanAttributeMap(mapOf(key to value))
        return newState to delta
    }

    public fun remove(key: SpanId): Pair<SpanAttributeMap<T>, SpanAttributeMap<T>> {
        if (!entries.containsKey(key)) return this to SpanAttributeMap.empty()
        val newEntries = entries - key
        return SpanAttributeMap(newEntries) to SpanAttributeMap.empty()
    }

    public fun purge(keysToPurge: Set<SpanId>): SpanAttributeMap<T> {
        if (keysToPurge.isEmpty() || entries.isEmpty()) return this
        val newEntries = entries.filterKeys { it !in keysToPurge }
        return if (newEntries.size == entries.size) this else SpanAttributeMap(newEntries)
    }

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
