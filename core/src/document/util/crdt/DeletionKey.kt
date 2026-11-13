package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

/** Composite key identifying a deletion record for a specific operation and replica. */
@Serializable
public data class DeletionKey(
    public val opId: FugueId,
    public val replicaId: ReplicaId,
) : Comparable<DeletionKey> {
    override fun compareTo(other: DeletionKey): Int {
        val opCmp = opId.compareTo(other.opId)
        return if (opCmp != 0) opCmp else replicaId.value.compareTo(other.replicaId.value)
    }
}
