package io.github.ptitjes.lava.core.text.crdt

import io.github.ptitjes.lava.core.foundation.util.deterministicHash64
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
     * Whether this register is an unmodified sentinel emitted during slicing or partial stamping.
     */
    public fun isSentinel(): Boolean = lamport == Long.MIN_VALUE && replicaId.value.isEmpty()

    /** Whether this register has never been stamped with a real author clock. */
    public fun isUnstamped(): Boolean = replicaId.value.isEmpty() && !isSentinel()

    /**
     * Stamp this register with [targetLamport] and [targetReplicaId] if [previous] is `null`, the
     * [value] changed, or this register carries a newer Lamport clock than [previous]; convert an
     * unchanged unstamped [previous] to an unmodified sentinel so it cannot clobber concurrent
     * edits; otherwise retain [previous].
     */
    public fun stampAgainst(
        previous: LWWRegister<V>?,
        targetLamport: Long,
        targetReplicaId: ReplicaId,
    ): LWWRegister<V> =
        when {
            previous == null || value != previous.value || lamport > previous.lamport ->
                LWWRegister(value, targetLamport, targetReplicaId)
            previous.isUnstamped() -> previous.asUnmodifiedSentinel()
            else -> previous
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

    /** Record this register's `(replicaId, lamport)` into [into] if it is the newest seen. */
    public fun recordAuthorLamport(into: MutableMap<ReplicaId, Long>) {
        if (isSentinel()) return
        val prev = into[replicaId]
        if (prev == null || lamport > prev) {
            into[replicaId] = lamport
        }
    }

    /**
     * Whether this register's [lamport] is strictly newer than [attributeLamports]`[replicaId]`.
     */
    public fun isNewerThan(attributeLamports: Map<ReplicaId, Long>): Boolean {
        val watermarkLamport = attributeLamports[replicaId] ?: -1L
        return lamport > watermarkLamport
    }

    /** Deterministic 64-bit digest of this register's value, lamport, and replicaId. */
    public fun digest(): Long = deterministicHash64 {
        updateValue(value)
        updateLong(lamport)
        updateReplicaId(replicaId)
    }

    /**
     * Return a sentinel register with [Long.MIN_VALUE] that loses to any real register in [piece].
     */
    public fun asUnmodifiedSentinel(): LWWRegister<V> =
        LWWRegister(value, Long.MIN_VALUE, ReplicaId(""))

    public companion object {
        public fun <V> of(
            value: V,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): LWWRegister<V> = LWWRegister(value, lamport, replicaId)
    }
}
