package io.github.ptitjes.lava.core.crdt

/**
 * Descriptor interface for operations managed by [UndoManager].
 *
 * Provides boundaries and metadata used for burst coalescing, punctuation breaks, and caret jump
 * detection.
 */
internal interface UndoOperation<E> {
    val kind: E
    val timestamp: Long
    val index: Int
    val text: String?
}

/** A group of undo operations that are undone or redone atomically. */
internal data class UndoGroup<O : UndoOperation<*>>(
    val operations: List<O>,
) {
    init {
        require(operations.isNotEmpty()) { "UndoGroup must contain at least one operation" }
    }

    val timestamp: Long = operations.last().timestamp
}

/**
 * Generic undo/redo stack manager encapsulating:
 * - dual undo and redo stacks
 * - 200-group cap ([maxGroups])
 * - 750ms inactivity window burst coalescing ([coalesceWindowMs])
 * - punctuation boundary breaks
 * - caret jump detection
 * - operation kind transition breaks
 * - transactional grouping via [transact]
 *
 * @param O the undo operation type implementing [UndoOperation]
 * @param E the operation kind descriptor type
 * @param coalesceWindowMs the burst coalescing window in milliseconds (defaults to 750ms)
 * @param maxGroups maximum number of undo groups retained (defaults to 200)
 */
internal class UndoManager<O : UndoOperation<E>, E>(
    val coalesceWindowMs: Long = 750L,
    val maxGroups: Int = 200,
) {
    private val undoStack: MutableList<UndoGroup<O>> = mutableListOf()
    private val redoStack: MutableList<UndoGroup<O>> = mutableListOf()

    private var activeGroup: MutableList<O> = mutableListOf()

    private var batchDepth = 0
    private var batchEntries: MutableList<O>? = null

    /** Check if an undo operation is available. */
    public fun canUndo(): Boolean =
        undoStack.isNotEmpty() || activeGroup.isNotEmpty() || !batchEntries.isNullOrEmpty()

    /** Check if a redo operation is available. */
    public fun canRedo(): Boolean = redoStack.isNotEmpty()

    /** Current depth of the undo stack (including any un-flushed active group or open batch). */
    public fun undoStackDepth(): Int =
        undoStack.size +
            (if (activeGroup.isNotEmpty()) 1 else 0) +
            (if (!batchEntries.isNullOrEmpty()) 1 else 0)

    /** Current depth of the redo stack. */
    public fun redoStackDepth(): Int = redoStack.size

    /** Clear all undo and redo history. */
    public fun clear() {
        undoStack.clear()
        redoStack.clear()
        activeGroup.clear()
        batchEntries = null
        batchDepth = 0
    }

    /**
     * Begin an extended atomic undo transaction across multiple edit invocations. Must be paired
     * with [endAtomicGroup].
     */
    public fun beginAtomicGroup() {
        if (batchDepth == 0) {
            flushActiveGroup()
            batchEntries = mutableListOf()
        }
        batchDepth++
    }

    /**
     * End an extended atomic undo transaction. When [batchDepth] reaches zero, all operations
     * recorded during the transaction are bundled into a single [UndoGroup].
     */
    public fun endAtomicGroup() {
        if (batchDepth > 0) {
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
     * Execute [block] within an atomic undo transaction. All edits performed inside the block are
     * grouped into a single [UndoGroup].
     */
    public fun <R> transact(block: () -> R): R {
        beginAtomicGroup()
        return try {
            block()
        } finally {
            endAtomicGroup()
        }
    }

    /**
     * Record a new edit operation for potential coalescing into the current [UndoGroup]. Local
     * non-undo edits clear the redo stack.
     */
    public fun record(operation: O) {
        // Clear redo stack on any new local edit
        redoStack.clear()

        if (batchDepth > 0) {
            batchEntries?.add(operation)
            return
        }

        val hasBoundary = hasPunctuationBoundary(operation.text)

        if (shouldCoalesce(operation)) {
            activeGroup.add(operation)
            if (hasBoundary) {
                flushActiveGroup()
            }
        } else {
            flushActiveGroup()
            activeGroup = mutableListOf(operation)
            if (hasBoundary) {
                flushActiveGroup()
            }
        }
    }

    /** Finalize the current active group by flushing it to the undo stack. */
    public fun flushActiveGroup() {
        if (batchDepth > 0) {
            val entries = batchEntries
            if (!entries.isNullOrEmpty()) {
                pushUndoGroup(UndoGroup(entries))
                batchEntries = mutableListOf()
            }
        }
        if (activeGroup.isNotEmpty()) {
            pushUndoGroup(UndoGroup(activeGroup.toList()))
            activeGroup.clear()
        }
    }

    /**
     * Execute an undo operation on the entire top [UndoGroup].
     *
     * Flushes any active group, pops the top [UndoGroup] from the undo stack, applies inversion via
     * [invertGroup], and pushes the group to the redo stack.
     *
     * @param invertGroup function that inverts all operations in the popped group
     * @return true if an undo group was processed, false if no undo group was available
     */
    public fun undoGroup(invertGroup: (List<O>) -> Unit): Boolean {
        flushActiveGroup()
        if (undoStack.isEmpty()) return false
        val group = undoStack.removeAt(undoStack.size - 1)
        invertGroup(group.operations)
        redoStack.add(group)
        return true
    }

    /**
     * Execute an undo operation.
     *
     * Flushes any active group, pops the top [UndoGroup] from the undo stack, applies inversion in
     * reverse order via [invertOperation], and pushes the group to the redo stack.
     *
     * @param invertOperation function that inverts an operation
     * @return true if an undo group was processed, false if no undo group was available
     */
    public fun undo(invertOperation: (O) -> Unit): Boolean = undoGroup { ops ->
        for (i in ops.indices.reversed()) {
            invertOperation(ops[i])
        }
    }

    /**
     * Execute a redo operation on the entire top [UndoGroup].
     *
     * Pops the top [UndoGroup] from the redo stack, applies re-execution via [reapplyGroup], and
     * pushes the group back to the undo stack.
     *
     * @param reapplyGroup function that re-applies all operations in the popped group
     * @return true if a redo group was processed, false if no redo group was available
     */
    public fun redoGroup(reapplyGroup: (List<O>) -> Unit): Boolean {
        flushActiveGroup()
        if (redoStack.isEmpty()) return false
        val group = redoStack.removeAt(redoStack.size - 1)
        reapplyGroup(group.operations)
        pushUndoGroup(group)
        return true
    }

    /**
     * Execute a redo operation.
     *
     * Pops the top [UndoGroup] from the redo stack, applies re-execution in forward order via
     * [reapplyOperation], and pushes the group back to the undo stack.
     *
     * @param reapplyOperation function that re-applies an operation
     * @return true if a redo group was processed, false if no redo group was available
     */
    public fun redo(reapplyOperation: (O) -> Unit): Boolean = redoGroup { ops ->
        for (op in ops) {
            reapplyOperation(op)
        }
    }

    private fun pushUndoGroup(group: UndoGroup<O>) {
        undoStack.add(group)
        while (undoStack.size > maxGroups) {
            undoStack.removeAt(0)
        }
    }

    private fun shouldCoalesce(op: O): Boolean {
        if (activeGroup.isEmpty()) return false
        val last = activeGroup.last()

        // Inactivity window exceeded
        if ((op.timestamp - last.timestamp) > coalesceWindowMs) return false

        // Kind transition (e.g. typing vs deleting vs formatting)
        if (op.kind != last.kind) return false

        // Caret jump check (if index is tracked)
        if (last.index >= 0 && op.index >= 0 && !isContiguousIndex(last.index, op.index)) {
            return false
        }

        return true
    }

    private fun isContiguousIndex(prevIndex: Int, curIndex: Int): Boolean {
        return curIndex == prevIndex || curIndex == prevIndex + 1 || curIndex == prevIndex - 1
    }

    private fun hasPunctuationBoundary(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        return text.any { isPunctuationOrWhitespace(it) }
    }

    private fun isPunctuationOrWhitespace(ch: Char): Boolean {
        return ch.isWhitespace() ||
            ch == '.' ||
            ch == ',' ||
            ch == '!' ||
            ch == '?' ||
            ch == ';' ||
            ch == ':'
    }
}
