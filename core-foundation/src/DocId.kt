package io.github.ptitjes.lava.core.foundation

import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

/** Globally unique, immutable identifier for a Document. */
@Serializable
@JvmInline
public value class DocId(public val value: String) : Comparable<DocId> {
    override fun compareTo(other: DocId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun random(): DocId = DocId("doc-${Random.nextLong().toULong().toString(16)}")

        public fun mint(replicaId: ReplicaId, seq: Long): DocId =
            DocId("doc-${replicaId.value}-$seq")

        public fun fromFugueId(id: FugueId): DocId = DocId("doc-${id.replicaId.value}-${id.seq}")
    }
}

/** Converts a string to a [DocId]. */
public fun String.toDocId(): DocId = DocId(this)
