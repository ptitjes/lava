package io.github.ptitjes.lava.core.document

import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * Common CRDT state contract for documents managed by [Document], [DocumentReplicator], and
 * [DocumentGcCoordinator].
 */
public interface DocumentCrdt<S : DocumentCrdt<S>> : Quilted<S> {
    /** Maximum Lamport clock observed across all operations in this CRDT state. */
    public fun maxLamport(): Long

    /**
     * Causally compact tombstoned operations and attributes when acknowledged across [stableCut].
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<S, Patch<S>?>
}
