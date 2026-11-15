package io.github.ptitjes.lava.core.document.util.crdt

import kotlin.collections.iterator
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Pure CRDT tracking per-element, per-replica deletion registers.
 *
 * Implements Kuilt's native [Quilted] semilattice interface. Maintains derived lookup indices
 * allowing O(1) [isDeleted] and [deletingPeers] queries.
 *
 * An element is considered deleted if and only if at least one replica has an active deletion. It
 * is restored to visible status only when all deleting replicas have undeleted it.
 *
 * @param records raw map mapping element IDs to their per-replica deletion records
 */
@Serializable(with = ReversibleDeletionsSerializer::class)
public class ReversibleDeletions<Id : Comparable<Id>>
internal constructor(
    public val records: Map<Id, Map<ReplicaId, DeletionRecord>>,
    private val activeDeleted: Set<Id>,
    private val deletingPeersMap: Map<Id, Set<ReplicaId>>,
    public val maxLamport: Long,
) : Quilted<ReversibleDeletions<Id>> {

    public constructor(
        records: Map<Id, Map<ReplicaId, DeletionRecord>> = emptyMap(),
    ) : this(
        records = records,
        activeDeleted = computeActiveDeleted(records),
        deletingPeersMap = computeDeletingPeersMap(records),
        maxLamport = computeMaxLamport(records),
    )

    public fun isEmpty(): Boolean = records.isEmpty()

    public fun isNotEmpty(): Boolean = records.isNotEmpty()

    public val size: Int
        get() = records.size

    /** Check whether an element is currently deleted in O(1) time. */
    public fun isDeleted(id: Id): Boolean = id in activeDeleted

    /** Retrieve the set of peers who have an active deletion for [id] in O(1) time. */
    public fun deletingPeers(id: Id): Set<ReplicaId> = deletingPeersMap[id] ?: emptySet()

    /** Retrieve all element IDs currently in deleted state. */
    public fun allDeleted(): Set<Id> = activeDeleted

    /**
     * Record a deletion intent for [id] authored by [replicaId] at [lamport].
     *
     * @return updated [ReversibleDeletions] state and a minimal delta [Patch]
     */
    public fun delete(
        replicaId: ReplicaId,
        lamport: Long,
        id: Id,
    ): Pair<ReversibleDeletions<Id>, Patch<ReversibleDeletions<Id>>> {
        val currentPeerMap = records[id] ?: emptyMap()
        val prevRecord = currentPeerMap[replicaId]
        if (prevRecord != null && prevRecord.deleted && prevRecord.lamport >= lamport) {
            return this to Patch(empty())
        }

        val record = DeletionRecord(deleted = true, lamport = lamport)
        val delta = of(id, replicaId, record)
        val newState = piece(delta)
        return newState to Patch(delta)
    }

    /**
     * Record deletion intent for multiple element [ids] authored by [replicaId] at [lamport].
     *
     * @return updated [ReversibleDeletions] state and a minimal delta [Patch]
     */
    public fun deleteAll(
        replicaId: ReplicaId,
        lamport: Long,
        ids: Collection<Id>,
    ): Pair<ReversibleDeletions<Id>, Patch<ReversibleDeletions<Id>>> {
        if (ids.isEmpty()) return this to Patch(empty())
        val record = DeletionRecord(deleted = true, lamport = lamport)
        val deltaRecords = HashMap<Id, Map<ReplicaId, DeletionRecord>>(ids.size)
        for (id in ids) {
            val currentPeerMap = records[id] ?: emptyMap()
            val prevRecord = currentPeerMap[replicaId]
            if (prevRecord == null || !prevRecord.deleted || prevRecord.lamport < lamport) {
                deltaRecords[id] = mapOf(replicaId to record)
            }
        }
        if (deltaRecords.isEmpty()) return this to Patch(empty())
        val delta = ofRecords(deltaRecords, lamport)
        val newState = piece(delta)
        return newState to Patch(delta)
    }

    /**
     * Clear deletion intent for [id] authored by [replicaId] at [lamport].
     *
     * @return updated [ReversibleDeletions] state and a minimal delta [Patch]
     */
    public fun undelete(
        replicaId: ReplicaId,
        lamport: Long,
        id: Id,
    ): Pair<ReversibleDeletions<Id>, Patch<ReversibleDeletions<Id>>> {
        val currentPeerMap = records[id] ?: emptyMap()
        val prevRecord = currentPeerMap[replicaId]
        if (prevRecord == null || (!prevRecord.deleted && prevRecord.lamport >= lamport)) {
            return this to Patch(empty())
        }

        val record = DeletionRecord(deleted = false, lamport = lamport)
        val delta = of(id, replicaId, record)
        val newState = piece(delta)
        return newState to Patch(delta)
    }

    /**
     * Clear deletion intent for multiple element [ids] authored by [replicaId] at [lamport].
     *
     * @return updated [ReversibleDeletions] state and a minimal delta [Patch]
     */
    public fun undeleteAll(
        replicaId: ReplicaId,
        lamport: Long,
        ids: Collection<Id>,
    ): Pair<ReversibleDeletions<Id>, Patch<ReversibleDeletions<Id>>> {
        if (ids.isEmpty()) return this to Patch(empty())
        val record = DeletionRecord(deleted = false, lamport = lamport)
        val deltaRecords = HashMap<Id, Map<ReplicaId, DeletionRecord>>(ids.size)
        for (id in ids) {
            val currentPeerMap = records[id] ?: emptyMap()
            val prevRecord = currentPeerMap[replicaId]
            if (prevRecord != null && (prevRecord.deleted || prevRecord.lamport < lamport)) {
                deltaRecords[id] = mapOf(replicaId to record)
            }
        }
        if (deltaRecords.isEmpty()) return this to Patch(empty())
        val delta = ofRecords(deltaRecords, lamport)
        val newState = piece(delta)
        return newState to Patch(delta)
    }

    /** Purge deletion records for all element IDs in [ids] (used during compaction). */
    public fun purge(ids: Set<Id>): ReversibleDeletions<Id> {
        if (ids.isEmpty() || records.isEmpty()) return this
        val newRecords = HashMap<Id, Map<ReplicaId, DeletionRecord>>(records.size)
        for ((k, v) in records) {
            if (k !in ids) newRecords[k] = v
        }
        if (newRecords.size == records.size) return this

        val newActiveDeleted = activeDeleted.filterTo(HashSet()) { it !in ids }
        val newDeletingPeersMap = HashMap<Id, Set<ReplicaId>>(deletingPeersMap.size)
        for ((k, v) in deletingPeersMap) {
            if (k !in ids) newDeletingPeersMap[k] = v
        }
        return ReversibleDeletions(
            records = newRecords,
            activeDeleted = newActiveDeleted,
            deletingPeersMap = newDeletingPeersMap,
            maxLamport = maxLamport,
        )
    }

    /** Merge another [ReversibleDeletions] state using semilattice LWW composition. */
    override fun piece(other: ReversibleDeletions<Id>): ReversibleDeletions<Id> {
        if (records.isEmpty()) return other
        if (other.records.isEmpty()) return this

        val (smaller, larger) =
            if (records.size >= other.records.size) {
                other to this
            } else {
                this to other
            }

        val updatedRecords =
            HashMap<Id, Map<ReplicaId, DeletionRecord>>(larger.records.size + smaller.records.size)
        updatedRecords.putAll(larger.records)
        val updatedActiveDeleted = HashSet<Id>(larger.activeDeleted)
        val updatedDeletingPeersMap = HashMap<Id, Set<ReplicaId>>(larger.deletingPeersMap)
        val newMaxLamport = maxOf(maxLamport, other.maxLamport)

        for ((id, smallerPeerMap) in smaller.records) {
            val largerPeerMap = larger.records[id]
            val mergedPeerMap: Map<ReplicaId, DeletionRecord> =
                if (largerPeerMap == null) {
                    smallerPeerMap
                } else {
                    val merged =
                        HashMap<ReplicaId, DeletionRecord>(largerPeerMap.size + smallerPeerMap.size)
                    merged.putAll(largerPeerMap)
                    for ((replica, record) in smallerPeerMap) {
                        val existing = merged[replica]
                        merged[replica] =
                            if (existing == null) record else mergeRecords(existing, record)
                    }
                    merged
                }
            updatedRecords[id] = mergedPeerMap

            val deletingPeers = HashSet<ReplicaId>()
            for ((replica, record) in mergedPeerMap) {
                if (record.deleted) {
                    deletingPeers.add(replica)
                }
            }

            if (deletingPeers.isNotEmpty()) {
                updatedActiveDeleted.add(id)
                updatedDeletingPeersMap[id] = deletingPeers
            } else {
                updatedActiveDeleted.remove(id)
                updatedDeletingPeersMap.remove(id)
            }
        }

        return ReversibleDeletions(
            records = updatedRecords,
            activeDeleted = updatedActiveDeleted,
            deletingPeersMap = updatedDeletingPeersMap,
            maxLamport = newMaxLamport,
        )
    }

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    /** Per-author maximum deletion Lamport timestamp across all tracked records. */
    public fun authorLamports(): Map<ReplicaId, Long> {
        if (records.isEmpty()) return emptyMap()
        val result = HashMap<ReplicaId, Long>()
        for (peerMap in records.values) {
            for ((replicaId, record) in peerMap) {
                val prev = result[replicaId]
                if (prev == null || record.lamport > prev) {
                    result[replicaId] = record.lamport
                }
            }
        }
        return result
    }

    /** Order-independent 64-bit digest of all deletion records. */
    public fun digest(): Long {
        if (records.isEmpty()) return 0L
        var acc = 0L
        for ((id, peerMap) in records) {
            val idHash = id.hashCode().toLong()
            for ((replicaId, record) in peerMap) {
                var h = idHash * 0x9E3779B97F4A7C15UL.toLong()
                h = h xor (replicaId.hashCode().toLong() * 0xBF58476D1CE4E5B9UL.toLong())
                h = h xor (record.lamport * 0x94D049BB133111EBUL.toLong())
                if (record.deleted) h = h xor 0x517CC1B727220A95L
                acc = acc xor h
            }
        }
        return acc
    }

    /**
     * Return a minimal [ReversibleDeletions] slice containing only records newer than
     * [deletionLamports] per author, or [empty] if [deletionsDigest] matches [digest].
     */
    public fun sliceSince(
        deletionLamports: Map<ReplicaId, Long>,
        deletionsDigest: Long,
    ): ReversibleDeletions<Id> {
        if (records.isEmpty() || digest() == deletionsDigest) return empty()
        val slicedRecords = HashMap<Id, Map<ReplicaId, DeletionRecord>>()
        for ((id, peerMap) in records) {
            var slicedPeerMap: HashMap<ReplicaId, DeletionRecord>? = null
            for ((replicaId, record) in peerMap) {
                val watermarkLamport = deletionLamports[replicaId] ?: -1L
                if (record.lamport > watermarkLamport) {
                    if (slicedPeerMap == null) slicedPeerMap = HashMap()
                    slicedPeerMap[replicaId] = record
                }
            }
            if (slicedPeerMap != null) {
                slicedRecords[id] = slicedPeerMap
            }
        }
        if (slicedRecords.isEmpty()) return empty()
        return ReversibleDeletions(slicedRecords)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReversibleDeletions<*>) return false
        return records == other.records
    }

    override fun hashCode(): Int = records.hashCode()

    override fun toString(): String =
        "ReversibleDeletions(activeDeleted=$activeDeleted, records=$records)"

    public companion object {
        public fun <Id : Comparable<Id>> empty(): ReversibleDeletions<Id> = ReversibleDeletions()

        public fun <Id : Comparable<Id>> of(
            id: Id,
            replicaId: ReplicaId,
            record: DeletionRecord,
        ): ReversibleDeletions<Id> {
            val records = mapOf(id to mapOf(replicaId to record))
            val activeDeleted = if (record.deleted) setOf(id) else emptySet()
            val deletingPeersMap = if (record.deleted) mapOf(id to setOf(replicaId)) else emptyMap()
            return ReversibleDeletions(
                records = records,
                activeDeleted = activeDeleted,
                deletingPeersMap = deletingPeersMap,
                maxLamport = record.lamport,
            )
        }

        public fun <Id : Comparable<Id>> of(
            id: Id,
            replicaId: ReplicaId,
            deleted: Boolean,
            lamport: Long,
        ): ReversibleDeletions<Id> =
            of(id, replicaId, DeletionRecord(deleted = deleted, lamport = lamport))

        internal fun <Id : Comparable<Id>> ofRecords(
            records: Map<Id, Map<ReplicaId, DeletionRecord>>,
            maxLamport: Long,
        ): ReversibleDeletions<Id> {
            val activeDeleted = computeActiveDeleted(records)
            val deletingPeersMap = computeDeletingPeersMap(records)
            return ReversibleDeletions(
                records = records,
                activeDeleted = activeDeleted,
                deletingPeersMap = deletingPeersMap,
                maxLamport = maxLamport,
            )
        }

        private fun mergeRecords(a: DeletionRecord, b: DeletionRecord): DeletionRecord {
            return when {
                a.lamport > b.lamport -> a
                b.lamport > a.lamport -> b
                else ->
                    if (a.deleted || b.deleted) {
                        if (a.deleted) a else b
                    } else {
                        a
                    }
            }
        }

        private fun <Id : Comparable<Id>> computeActiveDeleted(
            records: Map<Id, Map<ReplicaId, DeletionRecord>>,
        ): Set<Id> {
            val result = HashSet<Id>()
            for ((id, peerMap) in records) {
                if (peerMap.values.any { it.deleted }) {
                    result.add(id)
                }
            }
            return result
        }

        private fun <Id : Comparable<Id>> computeDeletingPeersMap(
            records: Map<Id, Map<ReplicaId, DeletionRecord>>,
        ): Map<Id, Set<ReplicaId>> {
            val result = HashMap<Id, Set<ReplicaId>>()
            for ((id, peerMap) in records) {
                val deleting = peerMap.filterValues { it.deleted }.keys
                if (deleting.isNotEmpty()) {
                    result[id] = deleting
                }
            }
            return result
        }

        private fun <Id : Comparable<Id>> computeMaxLamport(
            records: Map<Id, Map<ReplicaId, DeletionRecord>>,
        ): Long {
            var max = 0L
            for (peerMap in records.values) {
                for (rec in peerMap.values) {
                    if (rec.lamport > max) {
                        max = rec.lamport
                    }
                }
            }
            return max
        }
    }
}
