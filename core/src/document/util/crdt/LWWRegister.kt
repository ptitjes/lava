package io.github.ptitjes.lava.core.document.util.crdt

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

    /**
     * Stamp this register with [targetLamport] and [targetReplicaId] if [previous] is `null`, the
     * [value] changed, or this register carries a newer Lamport clock than [previous]; otherwise
     * retain [previous].
     */
    public fun stampAgainst(
        previous: LWWRegister<V>?,
        targetLamport: Long,
        targetReplicaId: ReplicaId,
    ): LWWRegister<V> =
        if (previous == null || value != previous.value || lamport > previous.lamport) {
            LWWRegister(value, targetLamport, targetReplicaId)
        } else {
            previous
        }

    override fun piece(other: LWWRegister<V>): LWWRegister<V> {
        return when {
            lamport > other.lamport -> this
            other.lamport > lamport -> other
            replicaId.value > other.replicaId.value -> this
            other.replicaId.value > replicaId.value -> other
            value == other.value -> this
            else -> {
                @Suppress("UNCHECKED_CAST")
                val cmp =
                    if (
                        value is Comparable<*> &&
                            other.value != null &&
                            value::class == other.value::class
                    ) {
                        (value as Comparable<Any>).compareTo(other.value as Any)
                    } else {
                        value.toString().compareTo(other.value.toString())
                    }
                if (cmp >= 0) this else other
            }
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
    }
}
