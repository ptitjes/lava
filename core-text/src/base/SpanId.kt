package io.github.ptitjes.lava.core.text.base

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

/** Type-safe identifier for rich text spans and paired anchor regions. */
@Serializable
@JvmInline
public value class SpanId(public val value: String) : Comparable<SpanId>, DeterministicHashable {
    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(value)
    }

    override fun compareTo(other: SpanId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun fromAnchorId(id: FugueId): SpanId =
            SpanId("span-${id.replicaId.value}-${id.seq}")

        public fun mint(replicaId: ReplicaId, seq: Long): SpanId =
            SpanId("span-${replicaId.value}-$seq")

        public fun random(): SpanId = SpanId(Random.nextLong().toString(16))
    }
}
