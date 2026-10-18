package io.github.ptitjes.lava.core

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Maximum number of undo groups retained in memory.
 * Prevents unbounded memory consumption on mobile peers.
 */
public const val MAX_UNDO_GROUPS = 200

/**
 * Inactivity window in milliseconds for keystroke coalescing.
 * Rapid consecutive keystrokes within this window coalesce into a single [UndoGroup].
 */
public const val COALESCE_WINDOW_MS = 750L

/**
 * The type of edit operation performed on a document sequence.
 */
public enum class EditType {
    INSERT,
    DELETE,
    FORMAT,
    UNFORMAT,
}

/**
 * Represents a single atomic edit operation on a [DocumentSequence].
 *
 * Each operation records the [FugueId] of the affected element, the [EditType],
 * the character [value], the visible [index] at the time of the edit,
 * and a wall-clock [timestamp] for coalescing purposes.
 *
 * For formatting spans (FORMAT / UNFORMAT), it records the [spanId], [startAnchorId],
 * [endAnchorId], and [payload].
 */
public data class UndoEntry(
    public val editType: EditType,
    public val fugueId: FugueId,
    public val value: Char? = null,
    public val index: Int = 0,
    public val timestamp: Long = 0L,
    public val spanId: String? = null,
    public val startAnchorId: FugueId? = null,
    public val endAnchorId: FugueId? = null,
    public val payload: Any? = null,
    public val expand: Any? = null,
)

/**
 * A group of [UndoEntry] operations that coalesce into a single logical undo step.
 *
 * Entries are coalesced when they occur within [COALESCE_WINDOW_MS] of each other,
 * at the same caret position (no caret jump), and are of the same [EditType].
 */
public data class UndoGroup(
    public val entries: List<UndoEntry>,
) {
    init {
        require(entries.isNotEmpty()) { "UndoGroup must contain at least one entry" }
    }

    public val editType: EditType = entries.first().editType
    public val timestamp: Long = entries.last().timestamp
}

/**
 * Manages single-peer undo/redo history for a [DocumentSequence].
 *
 * Maintains an in-memory undo stack bounded at [MAX_UNDO_GROUPS] groups.
 * Rapid consecutive keystrokes coalesce into a single [UndoGroup] based on
 * a [COALESCE_WINDOW_MS] inactivity window, caret jumps, or edit type changes.
 *
 * Executing undo synthesizes forward-moving inverse CRDT operations:
 * - Undoing an insert tombstones the inserted character via [FugueOp.Remove].
 * - Undoing a delete revives the tombstoned character by re-inserting it.
 *
 * Local non-undo edits clear the redo stack.
 *
 * The [UndoManager] does not own the [Fugue] instance. It delegates the actual
 * CRDT mutations to a [UndoExecutor] callback provided at undo/redo time,
 * allowing the caller to manage the Fugue lifecycle and persistence.
 */
public class UndoManager {
    private val undoStack: MutableList<UndoGroup> = mutableListOf()
    private val redoStack: MutableList<UndoGroup> = mutableListOf()

    /**
     * The current active group being accumulated for coalescing.
     */
    private var activeGroup: MutableList<UndoEntry> = mutableListOf()

    private var batchDepth = 0
    private var batchEntries: MutableList<UndoEntry>? = null

    /**
     * Execute [block] within an atomic undo transaction.
     * All edits performed inside the block are grouped into a single [UndoGroup].
     */
    public fun <T> transact(block: () -> T): T {
        flushActiveGroup()
        if (batchDepth == 0) {
            batchEntries = mutableListOf()
        }
        batchDepth++
        return try {
            block()
        } finally {
            batchDepth--
            if (batchDepth == 0) {
                val entries = batchEntries
                batchEntries = null
                if (!entries.isNullOrEmpty()) {
                    pushUndoGroup(UndoGroup(entries))
                }
            }
        }
    }

    /**
     * Record a new edit operation for potential coalescing into the current [UndoGroup].
     *
     * If the new edit falls within the coalescing window of the last entry, at the same
     * caret position, and is of the same edit type, it is appended to the active group.
     * Otherwise, the active group is flushed to the undo stack and a new group begins.
     *
     * A new local edit clears the redo stack.
     *
     * @param entry the new edit operation to record
     */
    public fun record(entry: UndoEntry) {
        // Clear redo stack on any new local edit
        redoStack.clear()

        if (batchDepth > 0) {
            batchEntries?.add(entry)
            return
        }

        val isFormatting = entry.editType == EditType.FORMAT || entry.editType == EditType.UNFORMAT
        if (isFormatting) {
            if (activeGroup.isNotEmpty()) {
                pushUndoGroup(UndoGroup(activeGroup.toList()))
                activeGroup.clear()
            }
            pushUndoGroup(UndoGroup(listOf(entry)))
            return
        }

        val shouldCoalesce = activeGroup.isNotEmpty() &&
            activeGroup.last().editType != EditType.FORMAT &&
            activeGroup.last().editType != EditType.UNFORMAT &&
            (entry.timestamp - activeGroup.last().timestamp) <= COALESCE_WINDOW_MS &&
            entry.editType == activeGroup.last().editType &&
            isContiguousIndex(activeGroup.last().index, entry.index)

        if (shouldCoalesce) {
            activeGroup.add(entry)
        } else {
            // Flush the active group to the undo stack
            if (activeGroup.isNotEmpty()) {
                pushUndoGroup(UndoGroup(activeGroup.toList()))
            }
            activeGroup = mutableListOf(entry)
        }
    }

    /**
     * Check if two indices represent contiguous typing (no caret jump).
     * Typing at the end of a document produces incrementing indices (0, 1, 2, ...).
     * A caret jump is detected when the new index is not the same as or one past
     * the previous index.
     */
    private fun isContiguousIndex(previous: Int, current: Int): Boolean {
        return current == previous || current == previous + 1
    }

    /**
     * Finalize the current active group by flushing it to the undo stack.
     * Call this after a typing burst is expected to end (e.g., before an undo command).
     */
    public fun flushActiveGroup() {
        if (activeGroup.isNotEmpty()) {
            pushUndoGroup(UndoGroup(activeGroup.toList()))
            activeGroup.clear()
        }
    }

    private fun pushUndoGroup(group: UndoGroup) {
        undoStack.add(group)
        // Enforce the stack bound by removing oldest groups first
        while (undoStack.size > MAX_UNDO_GROUPS) {
            undoStack.removeAt(0)
        }
    }

    /**
     * Check if there are undo groups available.
     */
    public fun canUndo(): Boolean = undoStack.isNotEmpty() || activeGroup.isNotEmpty()

    /**
     * Check if there are redo groups available.
     */
    public fun canRedo(): Boolean = redoStack.isNotEmpty()

    /**
     * Execute an undo operation.
     *
     * Pops the most recent [UndoGroup] and invokes [executor] for each entry
     * in reverse order, synthesizing forward-moving inverse CRDT operations.
     * The undone group is pushed to the redo stack for potential redo.
     *
     * @param executor callback that applies the inverse of an [UndoEntry] to the current Fugue
     * @return true if an undo group was processed, false if the stack was empty
     */
    public fun undo(executor: (UndoEntry) -> Unit): Boolean {
        if (undoStack.isEmpty()) return false
        val group = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(group)
        for (entry in group.entries.asReversed()) {
            executor(entry)
        }
        return true
    }

    /**
     * Execute a redo operation.
     *
     * Pops the most recent [UndoGroup] from the redo stack and invokes [executor]
     * for each entry in forward order, re-applying the original operations.
     * The redone group is pushed back to the undo stack.
     *
     * @param executor callback that re-applies an [UndoEntry] to the current Fugue
     * @return true if a redo group was processed, false if the stack was empty
     */
    public fun redo(executor: (UndoEntry) -> Unit): Boolean {
        if (redoStack.isEmpty()) return false
        val group = redoStack.removeAt(redoStack.size - 1)
        undoStack.add(group)
        for (entry in group.entries) {
            executor(entry)
        }
        return true
    }

    /**
     * Return the number of undo groups in the stack.
     */
    public fun undoStackDepth(): Int = undoStack.size

    /**
     * Return the number of redo groups in the stack.
     */
    public fun redoStackDepth(): Int = redoStack.size

    /**
     * Clear all undo and redo history.
     */
    public fun clear() {
        undoStack.clear()
        redoStack.clear()
        activeGroup.clear()
    }
}
