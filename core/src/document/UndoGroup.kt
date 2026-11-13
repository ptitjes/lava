package io.github.ptitjes.lava.core.document

/** A group of undo operations that are undone or redone atomically. */
internal data class UndoGroup<O : UndoOperation<*>>(
    val operations: List<O>,
) {
    init {
        require(operations.isNotEmpty()) { "UndoGroup must contain at least one operation" }
    }

    val timestamp: Long = operations.last().timestamp
}
