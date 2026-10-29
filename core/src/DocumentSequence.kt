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
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.richtext.ReversibleDeletions
import us.tractat.kuilt.ext.richtext.TextCrdt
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
    initialState: TextCrdt = TextCrdt.empty(),
    private val initialLamportClock: Long = 0L,
) {
    public constructor(
        replicaId: String,
        initialFugue: Fugue<Char>,
        initialLamportClock: Long = 0L,
    ) : this(
        replicaId = replicaId,
        initialState = TextCrdt(fullSequence = initialFugue),
        initialLamportClock = initialLamportClock,
    )

    private val _state: AtomicReference<TextCrdt> = AtomicReference(initialState)

    public var state: TextCrdt
        get() = _state.load()
        private set(value) {
            _state.store(value)
        }

    public val fugue: Fugue<Char>
        get() = state.sequence

    public val baseFugue: Fugue<Char>
        get() = state.fullSequence

    public val peerDeletions: ReversibleDeletions<FugueId>
        get() = state.deletions

    public val lamportClock: Long
        get() = maxOf(initialLamportClock, state.maxLamport())

    public fun deletingPeers(id: FugueId): Set<ReplicaId> = state.deletingPeers(id)

    public fun isDeleted(id: FugueId): Boolean = state.isDeleted(id)

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    private val mutationListeners = mutableListOf<(FugueOp<Char>) -> Unit>()
    private val patchListeners = mutableListOf<(Patch<TextCrdt>) -> Unit>()

    public fun addMutationListener(listener: (FugueOp<Char>) -> Unit) {
        io.github.ptitjes.lava.core.util.lavaSynchronized(mutationListeners) {
            mutationListeners.add(listener)
        }
    }

    public fun removeMutationListener(listener: (FugueOp<Char>) -> Unit) {
        io.github.ptitjes.lava.core.util.lavaSynchronized(mutationListeners) {
            mutationListeners.remove(listener)
        }
    }

    public fun addPatchListener(listener: (Patch<TextCrdt>) -> Unit) {
        io.github.ptitjes.lava.core.util.lavaSynchronized(patchListeners) {
            patchListeners.add(listener)
        }
    }

    public fun removePatchListener(listener: (Patch<TextCrdt>) -> Unit) {
        io.github.ptitjes.lava.core.util.lavaSynchronized(patchListeners) {
            patchListeners.remove(listener)
        }
    }

    @kotlin.concurrent.Volatile
    private var suppressListenerNotifications: Boolean = false

    private fun notifyMutation(op: FugueOp<Char>) {
        if (suppressListenerNotifications) return
        val listeners = io.github.ptitjes.lava.core.util.lavaSynchronized(mutationListeners) { mutationListeners.toList() }
        for (listener in listeners) {
            listener(op)
        }
    }

    private fun notifyPatch(patch: Patch<TextCrdt>) {
        if (suppressListenerNotifications) return
        val listeners = io.github.ptitjes.lava.core.util.lavaSynchronized(patchListeners) { patchListeners.toList() }
        for (listener in listeners) {
            listener(patch)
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
    public fun text(): String = state.text()

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int = state.length()

    /**
     * Append a string of characters at the end of the document.
     *
     * Convenience method that inserts each character at the current end of the document.
     *
     * @param chars the string to insert
     */
    public fun appendText(chars: String) {
        for (ch in chars) {
            insertAt(length(), ch)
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
    public fun insertAt(index: Int, ch: Char): FugueId {
        while (true) {
            val current = _state.load()
            val result = current.insertAt(kuiltReplicaId, index, ch)
            if (_state.compareAndSet(current, result.state)) {
                undoManager.record(
                    UndoEntry(
                        editType = EditType.INSERT,
                        fugueId = result.value,
                        value = ch,
                        index = index,
                        timestamp = nowMs(),
                    ),
                )
                val insertOp = result.state.fullSequence.operations()
                    .filterIsInstance<FugueOp.Insert<Char>>()
                    .firstOrNull { it.id == result.value }
                if (insertOp != null) {
                    notifyMutation(insertOp)
                }
                notifyPatch(result.patch)
                return result.value
            }
        }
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
        val currentChar = text().getOrNull(index) ?: return null
        while (true) {
            val current = _state.load()
            val result = current.removeAt(kuiltReplicaId, index)
            val removeId = result.value ?: return null
            if (_state.compareAndSet(current, result.state)) {
                undoManager.record(
                    UndoEntry(
                        editType = EditType.DELETE,
                        fugueId = removeId,
                        value = currentChar,
                        index = index,
                        timestamp = nowMs(),
                    ),
                )
                notifyMutation(FugueOp.Remove(removeId))
                notifyPatch(result.patch)
                return removeId
            }
        }
    }

    public fun deleteText(id: FugueId, peerId: String = replicaId): Boolean {
        while (true) {
            val current = _state.load()
            val result = current.deleteById(ReplicaId(peerId), id)
            if (_state.compareAndSet(current, result.state)) {
                notifyMutation(FugueOp.Remove(id))
                notifyPatch(result.patch)
                return true
            }
        }
    }

    public fun undeleteText(id: FugueId, peerId: String = replicaId): Boolean {
        while (true) {
            val current = _state.load()
            val result = current.undeleteById(ReplicaId(peerId), id)
            if (_state.compareAndSet(current, result.state)) {
                notifyMutation(FugueOp.Compact(emptyMap()))
                notifyPatch(result.patch)
                return true
            }
        }
    }

    /**
     * Execute [block] within an atomic undo transaction.
     */
    public fun <T> transact(block: () -> T): T =
        undoManager.transact(block)

    /**
     * Atomically replace a range of text with a [replacement] string.
     * All deletions and insertions are coalesced into a single [UndoGroup].
     */
    public fun replaceRange(offset: Int, length: Int, replacement: String) {
        var didMutate = false
        transact {
            suppressListenerNotifications = true
            try {
                repeat(length) {
                    if (removeAt(offset) != null) {
                        didMutate = true
                    }
                }
                for (i in replacement.indices) {
                    insertAt(offset + i, replacement[i])
                    didMutate = true
                }
            } finally {
                suppressListenerNotifications = false
            }
        }
        if (didMutate) {
            notifyMutation(FugueOp.Compact(emptyMap()))
            notifyPatch(Patch(state))
        }
    }

    /**
     * Merge the remote [TextCrdt] state into this instance.
     */
    public fun piece(other: TextCrdt): Boolean {
        while (true) {
            val current = _state.load()
            val merged = current.piece(other)
            if (merged == current) return false
            if (_state.compareAndSet(current, merged)) {
                notifyMutation(FugueOp.Compact(emptyMap()))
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
            val current = _state.load()
            val mergedFull = current.fullSequence.piece(remoteFugue)
            if (mergedFull == current.fullSequence) return false
            val newState = TextCrdt(fullSequence = mergedFull, deletions = current.deletions)
            if (_state.compareAndSet(current, newState)) {
                notifyMutation(FugueOp.Compact(emptyMap()))
                return true
            }
        }
    }

    public fun merge(remoteSequence: DocumentSequence): Boolean =
        piece(remoteSequence.state)

    public fun merge(remoteBytes: ByteArray): Boolean {
        return try {
            val remoteState = TextCrdt.decode(remoteBytes)
            piece(remoteState)
        } catch (_: Exception) {
            try {
                val remoteFugue = decode(remoteBytes)
                merge(remoteFugue)
            } catch (_: Exception) {
                false
            }
        }
    }

    public fun mergeDeletions(otherDeletions: ReversibleDeletions<FugueId>): Boolean {
        while (true) {
            val current = _state.load()
            val mergedDeletions = current.deletions.piece(otherDeletions)
            if (mergedDeletions == current.deletions) return false
            val newState = TextCrdt(fullSequence = current.fullSequence, deletions = mergedDeletions)
            if (_state.compareAndSet(current, newState)) {
                notifyMutation(FugueOp.Compact(emptyMap()))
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
     * Apply a discrete remote [FugueOp] mutation operation to this document sequence.
     *
     * @param op the mutation operation to apply
     * @return true if the sequence state changed
     */
    internal fun apply(op: FugueOp<Char>): Boolean {
        while (true) {
            val current = _state.load()
            val (newState, changed) = current.apply(op)
            if (!changed) return false
            if (_state.compareAndSet(current, newState)) {
                notifyMutation(op)
                return true
            }
        }
    }

    /**
     * Encode this document sequence to deterministic binary CBOR bytes.
     */
    public fun encode(): ByteArray =
        TextCrdt.encode(state)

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
        while (true) {
            val current = _state.load()
            val (newState, patch) = current.compact(stableCut, frontierMax, delivered)
            if (patch == null) return false
            if (_state.compareAndSet(current, newState)) {
                notifyMutation(FugueOp.Compact(emptyMap()))
                notifyPatch(patch)
                return true
            }
        }
    }

    /**
     * Compact the underlying [Fugue] sequence using a [CutFrontier].
     */
    public fun compact(cut: CutFrontier, delivered: VersionVector): Boolean =
        compact(cut.stableCut, cut.frontierMax, delivered)

    public fun compact(maxOpsThreshold: Int = 100): Boolean {
        val current = _state.load()
        val floor = current.causalFloor()
        return compact(floor, floor, floor)
    }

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
        public fun serializer(): KSerializer<TextCrdt> =
            TextCrdt.serializer()

        /**
         * Returns a first-class [KSerializer] for [Fugue]`<Char>` using
         * Kuilt's [Fugue.wireSerializer].
         */
        public fun wireSerializer(): KSerializer<Fugue<Char>> =
            Fugue.wireSerializer(Char.serializer())

        public fun crdtSerializer(): KSerializer<TextCrdt> =
            TextCrdt.wireSerializer()

        /**
         * Returns a first-class [KSerializer] for [FugueOp]`<Char>` using
         * Kuilt's [Fugue.opSerializer].
         */
        public fun opSerializer(): KSerializer<FugueOp<Char>> =
            TextCrdt.opSerializer()

        /**
         * Encode a complete [Fugue]`<Char>` sequence to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encode(fugue: Fugue<Char>): ByteArray =
            Cbor.encodeToByteArray(wireSerializer(), fugue)

        @OptIn(ExperimentalSerializationApi::class)
        public fun encode(state: TextCrdt): ByteArray =
            TextCrdt.encode(state)

        /**
         * Decode a complete [Fugue]`<Char>` sequence from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun decode(bytes: ByteArray): Fugue<Char> =
            try {
                Cbor.decodeFromByteArray(wireSerializer(), bytes)
            } catch (_: Exception) {
                TextCrdt.decode(bytes).sequence
            }

        @OptIn(ExperimentalSerializationApi::class)
        public fun decodeCrdt(bytes: ByteArray): TextCrdt =
            TextCrdt.decode(bytes)

        /**
         * Encode a discrete [FugueOp]`<Char>` mutation operation to deterministic binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun encodeOp(op: FugueOp<Char>): ByteArray =
            TextCrdt.encodeOp(op)

        /**
         * Decode a discrete [FugueOp]`<Char>` mutation operation from binary CBOR bytes.
         */
        @OptIn(ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<Char> =
            TextCrdt.decodeOp(bytes)

        /**
         * Reconstruct a [DocumentSequence] from binary CBOR bytes.
         */
        public fun fromBytes(replicaId: String, bytes: ByteArray): DocumentSequence =
            DocumentSequence(
                replicaId = replicaId,
                initialState = TextCrdt.decode(bytes),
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
                    initialState = TextCrdt.decode(crdtBytes),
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
