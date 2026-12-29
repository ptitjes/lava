package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Contiguous equivalence-class identifier carried by each [MdBlockWrapper] entry (`Blockquote`,
 * `Callout`, `ListItem`) in a block's ancestor wrapper stack.
 *
 * Contiguous visible blocks sharing the same [WrapperId] at depth `d` belong to the same container
 * instance without foreign-key pointer dependencies.
 */
@Serializable
@JvmInline
public value class WrapperId(public val value: String) :
    Comparable<WrapperId>, DeterministicHashable {
    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(value)
    }

    override fun compareTo(other: WrapperId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun fromFugueId(id: FugueId): WrapperId =
            WrapperId("wrap-${id.replicaId.value}-${id.seq}")

        public fun mint(replicaId: ReplicaId, seq: Long): WrapperId =
            WrapperId("wrap-${replicaId.value}-$seq")

        public fun random(): WrapperId =
            WrapperId("wrap-${Random.nextLong().toULong().toString(16)}")
    }
}
