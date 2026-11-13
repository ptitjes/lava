package io.github.ptitjes.lava.core.crdt

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Contract for CRDT block or span attributes carrying internal [LWWRegister] Lamport clocks.
 *
 * Allows [RichText] to stamp modified or restored attributes with a monotonic Lamport timestamp and
 * local [ReplicaId] during [RichTextEditor.updateBlock], [RichTextEditor.updateSpan], and local
 * [RichText.undo]/[RichText.redo] without coupling [RichText] to concrete schema types.
 */
public interface StampedAttribute<Self> {
    public val lamport: Long

    /**
     * Return a copy of this attribute where any register modified relative to [previous] (or all
     * registers when [previous] is `null`, e.g., during undo/redo restoration) is stamped with
     * [lamport] and [replicaId].
     */
    public fun stamp(previous: Self?, lamport: Long, replicaId: ReplicaId): Self
}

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
