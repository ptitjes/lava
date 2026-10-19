package us.tractat.kuilt.ext.richtext

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * A Last-Write-Wins (LWW) register wrapper implementing [Quilted] for scalar values.
 *
 * Merges concurrent updates by comparing Lamport timestamps with [ReplicaId] tie-breaking.
 */
@Serializable
public data class LWWRegister<V>(
    public val value: V,
    public val lamport: Long = 0L,
    public val replicaId: ReplicaId = ReplicaId(""),
) : Quilted<LWWRegister<V>> {

    override fun piece(other: LWWRegister<V>): LWWRegister<V> {
        return when {
            lamport > other.lamport -> this
            other.lamport > lamport -> other
            replicaId.value > other.replicaId.value -> this
            other.replicaId.value > replicaId.value -> other
            else -> this
        }
    }

    override fun causalDots(): Set<Dot> = emptySet()
    override fun causalFloor(): VersionVector = VersionVector()

    public companion object {
        public fun <V> of(
            value: V,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): LWWRegister<V> = LWWRegister(value, lamport, replicaId)

        public fun <V> of(
            value: V,
            lamport: Long,
            peerId: String,
        ): LWWRegister<V> = LWWRegister(value, lamport, ReplicaId(peerId))
    }
}
