package io.github.ptitjes.lava.core.crdt.fugue

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Record representing a deletion or undeletion operation authored by a replica at a Lamport
 * timestamp.
 */
@Serializable
public data class DeletionRecord(
    public val deleted: Boolean,
    public val lamport: Long,
)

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

/** Custom serializer for [ReversibleDeletions]. */
public class ReversibleDeletionsSerializer<Id : Comparable<Id>>(
    private val idSerializer: KSerializer<Id>,
) : KSerializer<ReversibleDeletions<Id>> {

    private val mapSerializer: KSerializer<Map<Id, Map<ReplicaId, DeletionRecord>>> =
        kotlinx.serialization.builtins.MapSerializer(
            idSerializer,
            kotlinx.serialization.builtins.MapSerializer(
                ReplicaId.serializer(),
                DeletionRecord.serializer(),
            ),
        )

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions") {
            element("records", mapSerializer.descriptor)
        }

    override fun serialize(encoder: Encoder, value: ReversibleDeletions<Id>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, mapSerializer, value.records)
        }
    }

    override fun deserialize(decoder: Decoder): ReversibleDeletions<Id> {
        return decoder.decodeStructure(descriptor) {
            var records: Map<Id, Map<ReplicaId, DeletionRecord>> = emptyMap()
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> records = decodeSerializableElement(descriptor, 0, mapSerializer)
                    else -> error("Unexpected index: $index")
                }
            }
            ReversibleDeletions(records)
        }
    }
}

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
