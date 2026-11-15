package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Compact causal watermark summarizing a peer's delivered state for incremental CRDT slicing
 * ([sliceSince]).
 */
@Serializable
public data class CausalWatermark(
    val delivered: VersionVector = VersionVector.EMPTY,
    val compactDigest: Long = 0L,
    val deletionLamports: Map<ReplicaId, Long> = emptyMap(),
    val deletionsDigest: Long = 0L,
    val attributeLamports: Map<ReplicaId, Long> = emptyMap(),
    val blockAttrsDigest: Long = 0L,
    val spanAttrsDigest: Long = 0L,
)

/** Outcome of slicing a CRDT state relative to a peer's [CausalWatermark]. */
public sealed interface SliceOutcome<out S> {
    /** Incremental delta slice sufficient to bring the requesting peer up to date. */
    public data class Delta<S>(val slice: S) : SliceOutcome<S>

    /**
     * Fallback indicating the requesting peer is behind a compaction boundary and requires a full
     * state transfer.
     */
    public data object FullState : SliceOutcome<Nothing>
}
