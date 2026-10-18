package io.github.ptitjes.lava.core

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.richtext.DeletionRecord
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.StoreKey
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Manages document content as a [Fugue]<Char> sequence CRDT.
 *
 * Provides insert and remove operations with CRDT merge via [piece], ensuring
 * deterministic convergence across peers.  State is persisted in
 * [DurableStore] under the document's key prefix.
 *
 * Integrates with [UndoManager] for single-peer undo/redo with keystroke
 * burst coalescing and forward-moving topological inversion.
 */
@OptIn(ExperimentalAtomicApi::class)
public class DocumentSequence(
    public val replicaId: String,
    initialFugue: Fugue<Char> = Fugue.empty(),
) {
    private val _fugue: AtomicReference<Fugue<Char>> = AtomicReference(initialFugue)
    private val _baseFugue: AtomicReference<Fugue<Char>> = AtomicReference(initialFugue)
    private val _peerDeletions: AtomicReference<Map<FugueId, Map<String, DeletionRecord>>> = AtomicReference(emptyMap())

    public var fugue: Fugue<Char>
        get() = _fugue.load()
        private set(value) {
            _fugue.store(value)
        }

    public val baseFugue: Fugue<Char>
        get() = _baseFugue.load()

    public val peerDeletions: Map<FugueId, Map<String, DeletionRecord>>
        get() = _peerDeletions.load()

    public var lamportClock: Long = 0L
        private set

    public fun deletingPeers(id: FugueId): Set<String> =
        peerDeletions[id]?.filterValues { it.deleted }?.keys ?: emptySet()

    public fun isDeleted(id: FugueId): Boolean = deletingPeers(id).isNotEmpty()

    private fun recomputeActiveFugue(base: Fugue<Char>, deletions: Map<FugueId, Map<String, DeletionRecord>>): Fugue<Char> {
        val activeDeleted = deletions.filterValues { map -> map.values.any { it.deleted } }.keys
        return if (activeDeleted.isEmpty()) {
            base
        } else {
            activeDeleted.fold(base) { f, id -> f.apply(FugueOp.Remove(id)) }
        }
    }

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    private val mutationListeners = mutableListOf<(FugueOp<Char>) -> Unit>()

    public fun addMutationListener(listener: (FugueOp<Char>) -> Unit) {
        mutationListeners.add(listener)
    }

    public fun removeMutationListener(listener: (FugueOp<Char>) -> Unit) {
        mutationListeners.remove(listener)
    }

    private fun notifyMutation(op: FugueOp<Char>) {
        for (listener in mutationListeners.toList()) {
            listener(op)
        }
    }

    private fun nowMs(): Long = 0L // Platform-agnostic timestamp for coalescing

    /**
     * The undo manager for this document sequence.
     * Manages the undo/redo stack and keystroke coalescing.
     */
    public val undoManager: UndoManager = UndoManager()

    public fun flushActiveGroup() {
        undoManager.flushActiveGroup()
    }

    /**
     * Return the visible text content.
     */
    public fun text(): String =
        fugue.toList().joinToString("")

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int =
        fugue.size

    /**
     * Append a string of characters at the end of the document.
     *
     * Convenience method that inserts each character at the current end of the document.
     *
     * @param chars the string to insert
     */
    public fun appendText(chars: String) {
        for (ch in chars) {
            insertAtInternal(fugue.size, ch)
        }
    }

    /**
     * Insert a character at the given visible [index].
     *
     * Records the operation for undo tracking. The character is inserted
     * into the [Fugue] sequence and the edit is recorded in the [undoManager].
     *
     * @param index the visible position to insert at (0-based, must be in `0..length()`)
     * @param ch the character to insert
     * @return the [FugueId] of the newly inserted element
     * @throws IllegalArgumentException if [index] is out of bounds
     */
    public fun insertAt(index: Int, ch: Char): FugueId =
        insertAtInternal(index, ch)

    private fun insertAtInternal(index: Int, ch: Char): FugueId {
        val currentBase = _baseFugue.load()
        val (newBase, insertOp) = currentBase.insertAt(kuiltReplicaId, index, ch)
        _baseFugue.store(newBase)
        fugue = recomputeActiveFugue(newBase, _peerDeletions.load())

        undoManager.record(
            UndoEntry(
                editType = EditType.INSERT,
                fugueId = insertOp.id,
                value = ch,
                index = index,
                timestamp = nowMs(),
            ),
        )
        notifyMutation(insertOp)
        return insertOp.id
    }

    /**
     * Remove (tombstone) the visible character at the given [index].
     *
     * Records the operation for undo tracking. The character is tombstoned
     * in the [Fugue] sequence and the edit is recorded in the [undoManager].
     *
     * @param index the visible position to remove (0-based)
     * @return the [FugueId] of the tombstoned element, or null if [index] is out of bounds
     */
    public fun removeAt(index: Int): FugueId? {
        val currentFugue = fugue
        val removedChar = currentFugue.toList().getOrNull(index) ?: return null
        val pair = currentFugue.removeAt(index) ?: return null
        val removeId = pair.second.id

        deleteText(removeId, replicaId)

        undoManager.record(
            UndoEntry(
                editType = EditType.DELETE,
                fugueId = removeId,
                value = removedChar,
                index = index,
                timestamp = nowMs(),
            ),
        )
        return removeId
    }

    public fun deleteText(id: FugueId, peerId: String = replicaId): Boolean {
        lamportClock++
        while (true) {
            val current = _peerDeletions.load()
            val nodeMap = current[id]?.toMutableMap() ?: mutableMapOf()
            nodeMap[peerId] = DeletionRecord(deleted = true, lamport = lamportClock)
            val updated = current + (id to nodeMap)
            if (_peerDeletions.compareAndSet(current, updated)) {
                fugue = recomputeActiveFugue(_baseFugue.load(), updated)
                notifyMutation(FugueOp.Remove(id))
                return true
            }
        }
    }

    public fun undeleteText(id: FugueId, peerId: String = replicaId): Boolean {
        lamportClock++
        while (true) {
            val current = _peerDeletions.load()
            val nodeMap = current[id]?.toMutableMap() ?: mutableMapOf()
            nodeMap[peerId] = DeletionRecord(deleted = false, lamport = lamportClock)
            val updated = current + (id to nodeMap)
            if (_peerDeletions.compareAndSet(current, updated)) {
                fugue = recomputeActiveFugue(_baseFugue.load(), updated)
                return true
            }
        }
    }

    /**
     * Merge the remote peer's [Fugue] state into this instance.
     *
     * @param remoteFugue the remote peer's Fugue state
     * @return true if any changes were applied
     */
    public fun merge(remoteFugue: Fugue<Char>): Boolean {
        while (true) {
            val currentBase = _baseFugue.load()
            val mergedBase = currentBase.piece(remoteFugue)
            if (mergedBase == currentBase) {
                fugue = recomputeActiveFugue(mergedBase, _peerDeletions.load())
                return false
            }
            if (_baseFugue.compareAndSet(currentBase, mergedBase)) {
                fugue = recomputeActiveFugue(mergedBase, _peerDeletions.load())
                return true
            }
        }
    }

    public fun merge(remoteSequence: DocumentSequence): Boolean {
        val baseMerged = merge(remoteSequence.baseFugue)
        val deletionsMerged = mergeDeletions(remoteSequence.peerDeletions)
        return baseMerged || deletionsMerged
    }

    public fun mergeDeletions(otherDeletions: Map<FugueId, Map<String, DeletionRecord>>): Boolean {
        while (true) {
            val current = _peerDeletions.load()
            val allIds = current.keys + otherDeletions.keys
            val merged = mutableMapOf<FugueId, Map<String, DeletionRecord>>()
            for (id in allIds) {
                val mapA = current[id] ?: emptyMap()
                val mapB = otherDeletions[id] ?: emptyMap()
                val allPeers = mapA.keys + mapB.keys
                val mergedPeers = mutableMapOf<String, DeletionRecord>()
                for (peer in allPeers) {
                    val recA = mapA[peer]
                    val recB = mapB[peer]
                    mergedPeers[peer] = when {
                        recA == null -> recB!!
                        recB == null -> recA
                        recA.lamport > recB.lamport -> recA
                        recB.lamport > recA.lamport -> recB
                        recA.deleted == recB.deleted -> recA
                        else -> if (recA.deleted) recA else recB
                    }
                }
                merged[id] = mergedPeers
            }
            if (merged == current) return false
            if (_peerDeletions.compareAndSet(current, merged)) {
                fugue = recomputeActiveFugue(_baseFugue.load(), merged)
                return true
            }
        }
    }

    /**
     * Undo the most recent undo group.
     *
     * Synthesizes forward-moving inverse CRDT operations to invert the effect
     * of the last group of edits. Returns true if an undo was performed.
     */
    public fun undo(): Boolean {
        undoManager.flushActiveGroup()
        return undoManager.undo { entry ->
            when (entry.editType) {
                EditType.INSERT -> {
                    deleteText(entry.fugueId, replicaId)
                }
                EditType.DELETE -> {
                    undeleteText(entry.fugueId, replicaId)
                }
                else -> {}
            }
        }
    }

    /**
     * Redo the most recent undone group.
     *
     * Re-applies the original operations, restoring the text to its pre-undo state.
     * Returns true if a redo was performed.
     */
    public fun redo(): Boolean {
        return undoManager.redo { entry ->
            when (entry.editType) {
                EditType.INSERT -> {
                    undeleteText(entry.fugueId, replicaId)
                }
                EditType.DELETE -> {
                    deleteText(entry.fugueId, replicaId)
                }
                else -> {}
            }
        }
    }

    /**
     * Find the visible index of a character [value] near the expected [hintIndex].
     *
     * For single-peer undo, the element should be near the recorded insertion index.
     * Searches forward from [hintIndex] for the matching character value.
     *
     * Returns -1 if the character is not found.
     */
    private fun findVisibleIndexByValue(value: Char, hintIndex: Int): Int {
        val visible = fugue.toList()
        val startIdx = hintIndex.coerceIn(0, visible.size)
        for (i in startIdx until visible.size) {
            if (visible[i] == value) {
                return i
            }
        }
        return -1
    }

    /**
     * Apply a discrete remote [FugueOp] mutation operation to this document sequence.
     *
     * @param op the mutation operation to apply
     * @return true if the sequence state changed
     */
    public fun apply(op: FugueOp<Char>): Boolean {
        val updated = fugue.apply(op)
        val changed = updated !== fugue
        fugue = updated
        return changed
    }

    /**
     * Encode this document sequence to deterministic binary CBOR bytes.
     */
    public fun encode(): ByteArray =
        encode(fugue)

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable
     * across active peers.
     *
     * Purges tombstoned character tokens from operational memory.
     *
     * @param stableCut the minimum version vector acknowledged by all active peers
     * @param frontierMax the maximum known frontier version vector
     * @param delivered the delivered version vector
     * @return true if the sequence was compacted
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        val result = fugue.compact(stableCut, frontierMax, delivered) ?: return false
        val (compactedFugue, _) = result
        fugue = compactedFugue
        return true
    }

    /**
     * Compact the underlying [Fugue] sequence using a [CutFrontier].
     */
    public fun compact(cut: CutFrontier, delivered: VersionVector): Boolean =
        compact(cut.stableCut, cut.frontierMax, delivered)

    /**
     * Persist the current sequence state to [store].
     * Stores the Fugue CRDT state as deterministic binary CBOR for zero-data-loss recovery.
     */
    public suspend fun save(store: DurableStore, docId: String) {
        val textContent = text()
        store.writeAtomically(
            DurableStoreKeys.docText(docId),
            textContent.encodeToByteArray(),
        )
        val binaryCrdt = encode()
        store.writeAtomically(
            DurableStoreKeys.docContent(docId),
            binaryCrdt,
        )
    }

    public companion object {
        /**
         * Returns a first-class [KSerializer] for [Fugue]`<Char>` using
         * Kuilt's [Fugue.wireSerializer].
         */
        public fun wireSerializer(): KSerializer<Fugue<Char>> =
            Fugue.wireSerializer(Char.serializer())

        /**
         * Returns a first-class [KSerializer] for [FugueOp]`<Char>` using
         * Kuilt's [Fugue.opSerializer].
         */
        public fun opSerializer(): KSerializer<FugueOp<Char>> =
            Fugue.opSerializer(Char.serializer())

        /**
         * Encode a complete [Fugue]`<Char>` sequence to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encode(fugue: Fugue<Char>): ByteArray =
            Cbor.encodeToByteArray(wireSerializer(), fugue)

        /**
         * Decode a complete [Fugue]`<Char>` sequence from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun decode(bytes: ByteArray): Fugue<Char> =
            Cbor.decodeFromByteArray(wireSerializer(), bytes)

        /**
         * Encode a discrete [FugueOp]`<Char>` mutation operation to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encodeOp(op: FugueOp<Char>): ByteArray =
            Cbor.encodeToByteArray(opSerializer(), op)

        /**
         * Decode a discrete [FugueOp]`<Char>` mutation operation from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<Char> =
            Cbor.decodeFromByteArray(opSerializer(), bytes)

        /**
         * Reconstruct a [DocumentSequence] from binary CBOR bytes.
         */
        public fun fromBytes(replicaId: String, bytes: ByteArray): DocumentSequence =
            DocumentSequence(
                replicaId = replicaId,
                initialFugue = decode(bytes),
            )

        /**
         * Load a previously persisted [DocumentSequence] from [store].
         * Returns null if no data is found for the given [docId].
         */
        public suspend fun load(
            store: DurableStore,
            docId: String,
            replicaId: String,
        ): DocumentSequence? {
            val crdtBytes = store.read(DurableStoreKeys.docContent(docId))
                ?: store.read(StoreKey("docs/$docId/content.crdt"))
            if (crdtBytes != null) {
                return DocumentSequence(
                    replicaId = replicaId,
                    initialFugue = decode(crdtBytes),
                )
            }

            val textBytes = store.read(DurableStoreKeys.docText(docId))
                ?: store.read(StoreKey("docs/$docId/content.txt"))
                ?: return null

            val doc = DocumentSequence(replicaId = replicaId)
            doc.appendText(textBytes.decodeToString())
            return doc
        }
    }
}
