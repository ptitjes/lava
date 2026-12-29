package io.github.ptitjes.lava.core.foundation.sync

import io.github.ptitjes.lava.core.foundation.util.fnv1a64
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Compact causal watermark summarizing a peer's delivered state for incremental CRDT slicing. */
@Serializable
public data class CausalWatermark(
    val delivered: VersionVector = VersionVector.EMPTY,
    val compactDigest: Long = 0L,
    val deletionLamports: Map<ReplicaId, Long> = emptyMap(),
    val deletionsDigest: Long = 0L,
    val attributeLamports: Map<ReplicaId, Long> = emptyMap(),
    val blockAttrsDigest: Long = 0L,
    val spanAttrsDigest: Long = 0L,
) {
    /**
     * Compute a deterministic 64-bit state root hash over all causal watermark fields. The hash is
     * order-independent over replica maps (`delivered`, `deletionLamports`, `attributeLamports`).
     */
    public fun stateRoot(): Long = computeStateRoot(this)
}

private fun computeStateRoot(watermark: CausalWatermark): Long {
    if (
        watermark.delivered.entries.isEmpty() &&
            watermark.compactDigest == 0L &&
            watermark.deletionLamports.isEmpty() &&
            watermark.deletionsDigest == 0L &&
            watermark.attributeLamports.isEmpty() &&
            watermark.blockAttrsDigest == 0L &&
            watermark.spanAttrsDigest == 0L
    ) {
        return 0L
    }
    var h = 0x9E3779B97F4A7C15UL.toLong()
    h = splitMix64(h xor hashReplicaMap(watermark.delivered.entries, 0x1111111111111111L))
    h =
        splitMix64(
            h xor
                if (watermark.compactDigest != 0L) {
                    splitMix64(watermark.compactDigest xor 0x2222222222222222L)
                } else {
                    0L
                },
        )
    h = splitMix64(h xor hashReplicaMap(watermark.deletionLamports, 0x3333333333333333L))
    h =
        splitMix64(
            h xor
                if (watermark.deletionsDigest != 0L) {
                    splitMix64(watermark.deletionsDigest xor 0x4444444444444444L)
                } else {
                    0L
                },
        )
    h = splitMix64(h xor hashReplicaMap(watermark.attributeLamports, 0x5555555555555555L))
    h =
        splitMix64(
            h xor
                if (watermark.blockAttrsDigest != 0L) {
                    splitMix64(watermark.blockAttrsDigest xor 0x6666666666666666L)
                } else {
                    0L
                },
        )
    h =
        splitMix64(
            h xor
                if (watermark.spanAttrsDigest != 0L) {
                    splitMix64(watermark.spanAttrsDigest xor 0x7777777777777777L)
                } else {
                    0L
                },
        )
    return if (h == 0L) 1L else h
}

private fun hashReplicaMap(map: Map<ReplicaId, Long>, seed: Long): Long {
    if (map.isEmpty()) return 0L
    var acc = 0L
    for ((replicaId, seq) in map) {
        val h1 = splitMix64(fnv1a64(replicaId.value.encodeToByteArray()) xor seed)
        val h2 = splitMix64(seq)
        acc = acc xor splitMix64(h1 xor (h2 * 0x9E3779B97F4A7C15UL.toLong()))
    }
    return acc
}

private fun splitMix64(z0: Long): Long {
    var z = z0 + -7046029254386353131L // 0x9E3779B97F4A7C15L
    z = (z xor (z ushr 30)) * -4658895280553007687L // 0xBF58476D1CE4E5B9L
    z = (z xor (z ushr 27)) * -7723592293110705685L // 0x94D049BB133111EBL
    return z xor (z ushr 31)
}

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
