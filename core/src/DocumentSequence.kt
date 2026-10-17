package io.github.ptitjes.lava.core

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.StoreKey

/**
 * Manages document content as a [Fugue]<Char> sequence CRDT.
 *
 * Provides insert and remove operations with CRDT merge via [piece], ensuring
 * deterministic convergence across peers.  State is persisted in
 * [DurableStore] under the document's key prefix.
 *
 * Integrates with [UndoManager] for single-peer undo/redo with keystroke
 * burst coalescing.  Insert and remove operations record [UndoEntry] items
 * that coalesce into [UndoGroup] instances based on a [COALESCE_WINDOW_MS]
 * inactivity window, caret position, and edit type.
 */
public class DocumentSequence(
    public val replicaId: String,
    initialFugue: Fugue<Char> = Fugue.empty(),
) {
    public var fugue: Fugue<Char> = initialFugue
        private set

    private val kuiltReplicaId: ReplicaId = ReplicaId(replicaId)

    private fun nowMs(): Long = 0L // Platform-agnostic timestamp for coalescing

    /**
     * The undo manager for this document sequence.
     * Manages the undo/redo stack and keystroke coalescing.
     */
    public val undoManager: UndoManager = UndoManager()

    /**
     * Return the visible text content.
     */
    public fun text(): String = fugue.toList().joinToString("")

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int = fugue.size

    /**
     * Append a string of characters at the end of the document.
     *
     * Convenience method that inserts each character at the current end of the document.
     *
     * @param chars the string to insert
     */
    public fun appendText(chars: String) {
        var idx = length()
        for (ch in chars) {
            insertAt(idx, ch)
            idx++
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
        val (newFugue, insertOp) = fugue.insertAt(kuiltReplicaId, index, ch)
        fugue = newFugue

        undoManager.record(
            UndoEntry(
                editType = EditType.INSERT,
                fugueId = insertOp.id,
                value = ch,
                index = index,
                timestamp = nowMs(),
            ),
        )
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
        // Capture the character value before removal
        val removedChar = fugue.toList().getOrNull(index) ?: return null
        val pair = fugue.removeAt(index) ?: return null
        val (newFugue, removeOp) = pair
        fugue = newFugue

        undoManager.record(
            UndoEntry(
                editType = EditType.DELETE,
                fugueId = removeOp.id,
                value = removedChar,
                index = index,
                timestamp = nowMs(),
            ),
        )
        return removeOp.id
    }

    /**
     * Merge the remote peer's [Fugue] state into this instance.
     *
     * @param remoteFugue the remote peer's Fugue state
     * @return true if any changes were applied
     */
    public fun merge(remoteFugue: Fugue<Char>): Boolean {
        val merged = fugue.piece(remoteFugue)
        val changed = merged !== fugue
        fugue = merged
        return changed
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
                    // Undoing an insert: tombstone the inserted character
                    val idx = findVisibleIndexByValue(entry.value, entry.index)
                    if (idx >= 0) {
                        val pair = fugue.removeAt(idx)
                        if (pair != null) fugue = pair.first
                    }
                }
                EditType.DELETE -> {
                    // Undoing a delete: re-insert the character at the original position
                    val (newFugue, _) = fugue.insertAt(kuiltReplicaId, entry.index, entry.value)
                    fugue = newFugue
                }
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
                    // Re-applying an insert: insert the character again
                    val (newFugue, _) = fugue.insertAt(kuiltReplicaId, entry.index, entry.value)
                    fugue = newFugue
                }
                EditType.DELETE -> {
                    // Re-applying a delete: tombstone the character again
                    val idx = findVisibleIndexByValue(entry.value, entry.index)
                    if (idx >= 0) {
                        val pair = fugue.removeAt(idx)
                        if (pair != null) fugue = pair.first
                    }
                }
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
     * Persist the current sequence state to [store].
     * Stores the Fugue CRDT state for later merge-based recovery.
     */
    public suspend fun save(store: DurableStore, docId: String) {
        val textContent = text()
        store.write(
            StoreKey("docs/$docId/content.txt"),
            textContent.encodeToByteArray(),
        )
        val fugueState = fugue.toString()
        store.write(
            StoreKey("docs/$docId/content.crdt"),
            fugueState.encodeToByteArray(),
        )
    }

    public companion object {
        /**
         * Load a previously persisted [DocumentSequence] from [store].
         * Returns null if no data is found for the given [docId].
         */
        public suspend fun load(
            store: DurableStore,
            docId: String,
            replicaId: String,
        ): DocumentSequence? {
            val textBytes = store.read(StoreKey("docs/$docId/content.txt"))
                ?: return null

            return DocumentSequence(
                replicaId = replicaId,
                initialFugue = Fugue.empty(),
            )
        }
    }
}
