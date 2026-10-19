package us.tractat.kuilt.ext.richtext

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Type of local edit operation performed in a [Text] editing session.
 */
public enum class TextEditType {
    INSERT,
    DELETE,
}

/**
 * Record of a single atomic edit operation performed in a [Text] editing session.
 *
 * @param editType whether an insertion or deletion was performed
 * @param fugueId the [FugueId] of the mutated character node
 * @param char the character value at the time of the edit
 * @param index the visible index at the time of the edit
 * @param timestamp local wall-clock timestamp in milliseconds for coalescing
 */
public data class TextUndoEntry(
    public val editType: TextEditType,
    public val fugueId: FugueId,
    public val char: Char? = null,
    public val index: Int = 0,
    public val timestamp: Long = 0L,
)

/**
 * A group of [TextUndoEntry] edits that coalesce into a single logical undo step.
 */
public data class TextUndoGroup(
    public val entries: List<TextUndoEntry>,
) {
    public val editType: TextEditType = entries.first().editType
    public val timestamp: Long = entries.last().timestamp
}

/**
 * Stateful editing session for plain-text documents backed by [TextCrdt].
 *
 * Manages peer identity, automatic monotonic Lamport clock progression, local undo/redo
 * history with 750ms keystroke coalescing, and atomic transaction batching.
 *
 * Every mutation returns a structured [TextEditResult] containing a minimal delta [Patch]
 * for local broadcast or replica synchronization.
 */
public class Text(
    public val replicaId: ReplicaId,
    initialState: TextCrdt = TextCrdt.empty(),
    initialLamportClock: Long = 0L,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    public var state: TextCrdt = initialState
        private set

    public val sequence: Fugue<Char> get() = state.sequence
    public val fullSequence: Fugue<Char> get() = state.fullSequence
    public val deletions: ReversibleDeletions<FugueId> get() = state.deletions

    public var lamportClock: Long = initialLamportClock
        private set

    private val undoStack: MutableList<TextUndoGroup> = mutableListOf()
    private val redoStack: MutableList<TextUndoGroup> = mutableListOf()
    private var activeGroup: MutableList<TextUndoEntry> = mutableListOf()

    private var batchDepth = 0
    private var batchEntries: MutableList<TextUndoEntry>? = null

    /** Current number of undo groups available in history. */
    public fun undoStackDepth(): Int = undoStack.size + if (activeGroup.isNotEmpty()) 1 else 0

    /** Current number of redo groups available in history. */
    public fun redoStackDepth(): Int = redoStack.size

    /** Whether an undo operation can be performed. */
    public fun canUndo(): Boolean = undoStack.isNotEmpty() || activeGroup.isNotEmpty()

    /** Whether a redo operation can be performed. */
    public fun canRedo(): Boolean = redoStack.isNotEmpty()

    /** Flush any in-flight keystroke group to the undo stack. */
    public fun flushActiveGroup() {
        if (activeGroup.isNotEmpty()) {
            pushUndoGroup(TextUndoGroup(activeGroup.toList()))
            activeGroup.clear()
        }
    }

    private fun pushUndoGroup(group: TextUndoGroup) {
        undoStack.add(group)
        while (undoStack.size > 200) {
            undoStack.removeAt(0)
        }
    }

    private fun recordEdit(entry: TextUndoEntry) {
        redoStack.clear()
        if (batchDepth > 0 && batchEntries != null) {
            batchEntries?.add(entry)
            return
        }

        val shouldCoalesce = activeGroup.isNotEmpty() &&
            activeGroup.last().editType == entry.editType &&
            (entry.timestamp - activeGroup.last().timestamp) <= 750L &&
            (entry.index == activeGroup.last().index || entry.index == activeGroup.last().index + 1 || entry.index == activeGroup.last().index - 1)

        if (shouldCoalesce) {
            activeGroup.add(entry)
        } else {
            if (activeGroup.isNotEmpty()) {
                pushUndoGroup(TextUndoGroup(activeGroup.toList()))
            }
            activeGroup = mutableListOf(entry)
        }
    }

    /**
     * Execute [block] within an atomic undo transaction.
     * All edits performed inside the block coalesce into a single [TextUndoGroup].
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
                    pushUndoGroup(TextUndoGroup(entries.toList()))
                }
            }
        }
    }

    /** Return visible text content. */
    public fun text(): String = state.text()

    /** Return number of visible characters. */
    public val length: Int get() = state.length

    /** Return number of visible characters. */
    public fun length(): Int = state.length()

    /** Check whether text is empty. */
    public fun isEmpty(): Boolean = state.isEmpty()

    /** Check whether text is not empty. */
    public fun isNotEmpty(): Boolean = state.isNotEmpty()

    /** Get visible character at [index]. */
    public fun get(index: Int): Char = state.get(index)

    /** Query whether character node [id] is marked as deleted by any peer. */
    public fun isDeleted(id: FugueId): Boolean = state.isDeleted(id)

    /** Query set of peers who have marked character node [id] as deleted. */
    public fun deletingPeers(id: FugueId): Set<ReplicaId> = state.deletingPeers(id)

    /** Return all character node IDs currently marked as deleted. */
    public fun allDeletedIds(): Set<FugueId> = state.allDeletedIds()

    /** Retrieve the [FugueId] of the visible character at [index]. */
    public fun idAt(index: Int): FugueId? = state.idAt(index)

    /** Return the visible index of character node [id], or -1 if deleted or missing. */
    public fun indexOf(id: FugueId): Int = state.indexOf(id)

    /**
     * Insert a character at visible position [index].
     */
    public fun insertAt(index: Int, char: Char): TextEditResult<FugueId> {
        val result = state.insertAt(replicaId, index, char)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        recordEdit(TextUndoEntry(TextEditType.INSERT, result.value, char, index, clock()))
        return result
    }

    /**
     * Insert a character at visible position [index].
     */
    public fun insertChar(index: Int, char: Char): TextEditResult<FugueId> = insertAt(index, char)

    /**
     * Insert a text string at visible position [index].
     */
    public fun insertText(index: Int, text: CharSequence): TextEditResult<List<FugueId>> {
        val result = state.insertText(replicaId, index, text)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        for (i in text.indices) {
            recordEdit(TextUndoEntry(TextEditType.INSERT, result.value[i], text[i], index + i, clock()))
        }
        return result
    }

    /**
     * Remove the visible character at position [index].
     */
    public fun removeAt(index: Int): TextEditResult<FugueId?> {
        val ch = if (index in 0 until length()) state.get(index) else null
        val result = state.removeAt(replicaId, index)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        if (result.value != null && ch != null) {
            recordEdit(TextUndoEntry(TextEditType.DELETE, result.value, ch, index, clock()))
        }
        return result
    }

    /**
     * Remove the visible character at position [index].
     */
    public fun removeChar(index: Int): TextEditResult<FugueId?> = removeAt(index)

    /**
     * Delete a contiguous range of visible characters `start until end`.
     */
    public fun deleteRange(start: Int, end: Int): TextEditResult<List<FugueId>> {
        val chars = if (start in 0..end && end <= length()) (start until end).map { state.get(it) } else emptyList()
        val result = state.deleteRange(replicaId, start, end)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        for ((i, id) in result.value.withIndex()) {
            recordEdit(TextUndoEntry(TextEditType.DELETE, id, chars.getOrNull(i), start + i, clock()))
        }
        return result
    }

    /**
     * Mark character node [id] as deleted by the local replica.
     */
    public fun deleteById(id: FugueId): TextEditResult<Boolean> {
        val result = state.deleteById(replicaId, id)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        return result
    }

    /**
     * Clear deletion mark on character node [id] for the local replica.
     */
    public fun undeleteById(id: FugueId): TextEditResult<Boolean> {
        val result = state.undeleteById(replicaId, id)
        state = result.state
        lamportClock = maxOf(lamportClock, state.maxLamport())
        return result
    }

    /**
     * Undo the most recent local edit group.
     *
     * Inverts only the local peer's deletion marks and emits a delta [Patch].
     *
     * @return structured edit result with updated state, delta patch, and list of affected IDs, or null if cannot undo
     */
    public fun undo(): TextEditResult<List<FugueId>>? {
        flushActiveGroup()
        if (undoStack.isEmpty()) return null
        val group = undoStack.removeAt(undoStack.lastIndex)
        val affectedIds = mutableListOf<FugueId>()
        var mergedDelta = TextCrdt.empty()

        for (entry in group.entries.asReversed()) {
            when (entry.editType) {
                TextEditType.INSERT -> {
                    val res = state.deleteById(replicaId, entry.fugueId)
                    state = res.state
                    mergedDelta = mergedDelta.piece(res.patch.delta)
                    affectedIds.add(entry.fugueId)
                }
                TextEditType.DELETE -> {
                    val res = state.undeleteById(replicaId, entry.fugueId)
                    state = res.state
                    mergedDelta = mergedDelta.piece(res.patch.delta)
                    affectedIds.add(entry.fugueId)
                }
            }
        }
        lamportClock = maxOf(lamportClock, state.maxLamport())
        redoStack.add(group)
        return TextEditResult(state, Patch(mergedDelta), affectedIds)
    }

    /**
     * Redo the most recently undone local edit group.
     *
     * Reapplies only the local peer's deletion marks and emits a delta [Patch].
     *
     * @return structured edit result with updated state, delta patch, and list of affected IDs, or null if cannot redo
     */
    public fun redo(): TextEditResult<List<FugueId>>? {
        if (redoStack.isEmpty()) return null
        val group = redoStack.removeAt(redoStack.lastIndex)
        val affectedIds = mutableListOf<FugueId>()
        var mergedDelta = TextCrdt.empty()

        for (entry in group.entries) {
            when (entry.editType) {
                TextEditType.INSERT -> {
                    val res = state.undeleteById(replicaId, entry.fugueId)
                    state = res.state
                    mergedDelta = mergedDelta.piece(res.patch.delta)
                    affectedIds.add(entry.fugueId)
                }
                TextEditType.DELETE -> {
                    val res = state.deleteById(replicaId, entry.fugueId)
                    state = res.state
                    mergedDelta = mergedDelta.piece(res.patch.delta)
                    affectedIds.add(entry.fugueId)
                }
            }
        }
        lamportClock = maxOf(lamportClock, state.maxLamport())
        pushUndoGroup(group)
        return TextEditResult(state, Patch(mergedDelta), affectedIds)
    }

    /**
     * Merge remote [TextCrdt] state into this editing session.
     *
     * @return true if state changed
     */
    public fun piece(other: TextCrdt): Boolean {
        val merged = state.piece(other)
        val changed = merged != state
        state = merged
        lamportClock = maxOf(lamportClock, state.maxLamport())
        return changed
    }

    /**
     * Apply a delta [Patch] to this editing session.
     */
    public fun applyPatch(patch: Patch<TextCrdt>): Boolean = piece(patch.delta)

    /**
     * Compact the underlying CRDT sequence when causally stable.
     */
    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = state.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        state = compacted
        lamportClock = maxOf(lamportClock, state.maxLamport())
        return true
    }
}
