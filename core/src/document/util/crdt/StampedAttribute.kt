package io.github.ptitjes.lava.core.document.util.crdt

import us.tractat.kuilt.crdt.ReplicaId

/**
 * Contract for CRDT block or span attributes carrying internal [LWWRegister] Lamport clocks.
 *
 * Allows [io.github.ptitjes.lava.core.document.text.RichText] to stamp modified or restored
 * attributes with a monotonic Lamport timestamp and local [ReplicaId] during
 * [io.github.ptitjes.lava.core.document.text.RichTextEditor.updateBlock],
 * [io.github.ptitjes.lava.core.document.text.RichTextEditor.updateSpan], and local
 * [io.github.ptitjes.lava.core.document.text.RichText.undo]/[io.github.ptitjes.lava.core.document.text.RichText.redo]
 * without coupling [io.github.ptitjes.lava.core.document.text.RichText] to concrete schema types.
 */
public interface StampedAttribute<Self> {
    public val lamport: Long

    /**
     * Return a copy of this attribute where any register modified relative to [previous] (or all
     * registers when [previous] is `null`, e.g., during undo/redo restoration) is stamped with
     * [lamport] and [replicaId].
     */
    public fun stamp(previous: Self?, lamport: Long, replicaId: ReplicaId): Self

    /** Record the maximum Lamport timestamp per [ReplicaId] across this attribute's registers. */
    public fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {}

    /** Order-independent 64-bit digest of this attribute's registers. */
    public fun digest(): Long = lamport

    /**
     * Return a copy containing only registers newer than [attributeLamports] per author, or `null`
     * if no register is newer.
     */
    public fun sliceSince(attributeLamports: Map<ReplicaId, Long>): Self? = null
}
