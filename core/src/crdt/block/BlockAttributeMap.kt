package io.github.ptitjes.lava.core.crdt.block

import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.BlockId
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
 * A lattice-merging map of block attributes keyed by [BlockId], backed by [AttributeMap].
 *
 * Concurrent updates to the same [BlockId] merge deterministically via [Quilted.piece].
 */
@Serializable(with = BlockAttributeMapSerializer::class)
public class BlockAttributeMap<B : Quilted<B>> private constructor(
    public val delegate: AttributeMap<BlockId, B>,
) : Quilted<BlockAttributeMap<B>> {

    public constructor(entries: Map<BlockId, B> = emptyMap()) : this(AttributeMap(entries))

    public val entries: Map<BlockId, B> get() = delegate.entries

    override fun piece(other: BlockAttributeMap<B>): BlockAttributeMap<B> {
        if (entries.isEmpty()) return other
        if (other.entries.isEmpty()) return this
        return BlockAttributeMap(delegate.piece(other.delegate))
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    public operator fun get(key: BlockId): B? = delegate[key]
    public fun containsKey(key: BlockId): Boolean = delegate.containsKey(key)
    public fun isEmpty(): Boolean = delegate.isEmpty()
    public fun isNotEmpty(): Boolean = delegate.isNotEmpty()
    public val size: Int get() = delegate.size
    public val keys: Set<BlockId> get() = delegate.keys
    public val values: Collection<B> get() = delegate.values

    public fun put(key: BlockId, value: B): Pair<BlockAttributeMap<B>, BlockAttributeMap<B>> {
        val (newDelegate, deltaDelegate) = delegate.put(key, value)
        return BlockAttributeMap(newDelegate) to BlockAttributeMap(deltaDelegate)
    }

    public fun set(key: BlockId, value: B): Pair<BlockAttributeMap<B>, BlockAttributeMap<B>> {
        val (newDelegate, deltaDelegate) = delegate.set(key, value)
        return BlockAttributeMap(newDelegate) to BlockAttributeMap(deltaDelegate)
    }

    public fun delete(key: BlockId): Pair<BlockAttributeMap<B>, BlockAttributeMap<B>> {
        if (!delegate.containsKey(key)) return this to empty()
        val (newDelegate, deltaDelegate) = delegate.delete(key)
        return BlockAttributeMap(newDelegate) to BlockAttributeMap(deltaDelegate)
    }

    /**
     * Remove all entries whose [BlockId] keys are in [keys] (used during causal GC compaction).
     */
    public fun removeAll(keys: Collection<BlockId>): BlockAttributeMap<B> {
        val updated = delegate.removeAll(keys)
        return if (updated === delegate) this else BlockAttributeMap(updated)
    }

    public fun purge(keysToPurge: Set<BlockId>): BlockAttributeMap<B> = removeAll(keysToPurge)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BlockAttributeMap<*>) return false
        return entries == other.entries
    }

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "BlockAttributeMap(entries=$entries)"

    public companion object {
        public fun <B : Quilted<B>> empty(): BlockAttributeMap<B> = BlockAttributeMap()

        public fun <B : Quilted<B>> of(blockId: BlockId, attributes: B): BlockAttributeMap<B> =
            BlockAttributeMap(mapOf(blockId to attributes))
    }
}

public class BlockAttributeMapSerializer<B : Quilted<B>>(
    payloadSerializer: KSerializer<B>,
) : KSerializer<BlockAttributeMap<B>> {
    private val mapSerializer = MapSerializer(BlockId.serializer(), payloadSerializer)
    override val descriptor: SerialDescriptor = mapSerializer.descriptor

    override fun serialize(encoder: Encoder, value: BlockAttributeMap<B>) {
        mapSerializer.serialize(encoder, value.entries)
    }

    override fun deserialize(decoder: Decoder): BlockAttributeMap<B> {
        val map = mapSerializer.deserialize(decoder)
        return BlockAttributeMap(map)
    }
}
