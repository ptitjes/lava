package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.rope.BTreeTextRope
import io.github.ptitjes.lava.core.crdt.rope.TextEntity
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

public data class TextUndoEntry(
    public val editType: TextEditType,
    public val fugueId: FugueId,
    public val char: Char,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<TextEditType> {
    override val kind: TextEditType get() = editType
    override val text: String get() = char.toString()
}

/**
 * Stateful editing session for plain-text documents backed by [TextCrdt] and a persistent
 * [TextRope], extending [Document].
 *
 * Manages peer identity, local undo/redo history via [UndoManager] with 750ms
 * keystroke coalescing, punctuation boundary breaks, and atomic transaction batching via [edit].
 *
 * Exposes visible character coordinates (`0..length`), 0-based [Position] `(line, column)`,
 * and line-based [BlockRange]`<Unit>`s via [currentRope], while encapsulating [FugueId] in [TextCrdt].
 */
public class Text(
    replicaId: ReplicaId,
    initialState: TextCrdt = TextCrdt.empty(),
    initialLamportClock: Long = 0L,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : Document<TextCrdt, TextRope, TextEditor>(
    replicaId = replicaId,
    initialState = initialState,
    initialRope = BTreeTextRope.fromFugue(initialState.fugue),
) {

    public constructor(
        replicaId: String,
        initialState: TextCrdt = TextCrdt.empty(),
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, initialLamportClock)

    public val baseSequence: Fugue<Char> get() = currentState.baseSequence
    public val activeSequence: Fugue<Char> get() = currentState.activeSequence
    public val deletions: ReversibleDeletions<FugueId> get() = currentState.deletions

    public var lamportClock: Long = maxOf(initialLamportClock, initialState.maxLamport())
        private set

    private val undoManager: UndoManager<TextUndoEntry, TextEditType> = UndoManager()

    private var activeTransaction: TextEditorTransaction? = null

    public fun undoStackDepth(): Int = undoManager.undoStackDepth()
    public fun redoStackDepth(): Int = undoManager.redoStackDepth()

    override fun canUndo(): Boolean = undoManager.canUndo()
    override fun canRedo(): Boolean = undoManager.canRedo()

    override fun flushActiveGroup() {
        undoManager.flushActiveGroup()
    }

    private val currentBTreeRope: BTreeTextRope
        get() = currentRope as BTreeTextRope

    override fun <T> transact(block: () -> T): T = undoManager.transact(block)

    override fun rebuildRope(newState: TextCrdt): TextRope =
        BTreeTextRope.fromFugue(newState.fugue)

    override fun piece(remoteState: TextCrdt): Boolean {
        val changed = super.piece(remoteState)
        if (changed) {
            lamportClock = maxOf(lamportClock, currentState.maxLamport())
        }
        return changed
    }

    override fun text(): String = currentRope.text()
    override val length: Int get() = currentRope.length

    public fun length(): Int = currentRope.length
    public fun isEmpty(): Boolean = currentRope.length == 0
    public fun isNotEmpty(): Boolean = currentRope.length > 0
    public fun get(index: Int): Char = currentRope[index]

    /**
     * Execute a transactional edit block against [TextEditor].
     *
     * Emits a single coalesced [Patch]`<TextCrdt>` and updated [TextRope] snapshot upon completion.
     * Single-character edits with `coalesce = true` coalesce across calls within the 750ms typing
     * window and punctuation boundaries; multi-operation edits or `coalesce = false` form an atomic [UndoGroup].
     */
    override fun <T> edit(coalesce: Boolean, block: TextEditor.() -> T): T {
        val existingTx = activeTransaction
        if (existingTx != null) {
            if (!coalesce) {
                existingTx.forceAtomicGroup = true
            }
            return existingTx.block()
        }

        val tx = TextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = !coalesce,
        )
        activeTransaction = tx
        return try {
            val result = tx.block()
            tx.commit()
            result
        } finally {
            activeTransaction = null
        }
    }

    private inner class TextEditorTransaction(
        initialState: TextCrdt,
        initialRope: BTreeTextRope,
        var forceAtomicGroup: Boolean,
    ) : TextEditor {
        var workingState: TextCrdt = initialState
        var workingRope: BTreeTextRope = initialRope
        var accumulatedDeltaBase: Fugue<Char> = Fugue.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()
        val recordedEntries: ArrayList<TextUndoEntry> = ArrayList()
        var editorMethodCallCount: Int = 0

        override val length: Int get() = workingRope.length
        override val lineCount: Int get() = workingRope.lineCount
        override val blockCount: Int get() = workingRope.blockCount
        override fun get(index: Int): Char = workingRope[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            workingRope.subSequence(startIndex, endIndex)
        override fun text(range: IntRange): String = workingRope.text(range)
        override fun indexToPosition(index: Int): Position = workingRope.indexToPosition(index)
        override fun positionToIndex(position: Position): Int = workingRope.positionToIndex(position)
        override fun lineRange(line: Int): IntRange = workingRope.lineRange(line)
        override val blocks: List<BlockRange<Unit>> get() = workingRope.blocks
        override fun blockAt(blockIndex: Int): BlockRange<Unit> = workingRope.blockAt(blockIndex)
        override fun blockAtIndex(index: Int): BlockRange<Unit> = workingRope.blockAtIndex(index)
        override fun blockAtPosition(position: Position): BlockRange<Unit> = workingRope.blockAtPosition(position)
        override fun blockById(blockId: BlockId): BlockRange<Unit>? = workingRope.blockById(blockId)

        override fun insert(index: Int, text: CharSequence) {
            require(index in 0..length) { "Index $index out of bounds for length $length" }
            editorMethodCallCount++
            if (text.isEmpty()) return

            val startEntityIdx = workingRope.charIndexToInsertEntityIndex(index)
            val ts = clock()
            if (text.length == 1) {
                val ch = text[0]
                val res = workingState.insertChar(replicaId, startEntityIdx, ch)
                workingState = res.state
                workingRope = workingRope.insertEntity(
                    startEntityIdx,
                    TextEntity(id = res.value, char = ch, deleted = false),
                )
                accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
                recordedEntries.add(
                    TextUndoEntry(
                        editType = TextEditType.INSERT,
                        fugueId = res.value,
                        char = ch,
                        index = index,
                        timestamp = ts,
                    ),
                )
            } else {
                val res = workingState.insertText(replicaId, startEntityIdx, text)
                workingState = res.state
                val newEntities = ArrayList<TextEntity>(text.length)
                for (i in text.indices) {
                    val ch = text[i]
                    val id = res.value[i]
                    newEntities.add(TextEntity(id = id, char = ch, deleted = false))
                    recordedEntries.add(
                        TextUndoEntry(
                            editType = TextEditType.INSERT,
                            fugueId = id,
                            char = ch,
                            index = index + i,
                            timestamp = ts,
                        ),
                    )
                }
                workingRope = workingRope.insertEntities(startEntityIdx, newEntities)
                accumulatedDeltaBase = accumulatedDeltaBase.piece(res.patch.delta.baseSequence)
            }
        }

        override fun insert(position: Position, text: CharSequence) {
            val idx = workingRope.positionToIndex(position)
            insert(idx, text)
        }

        override fun delete(range: IntRange) {
            editorMethodCallCount++
            if (range.isEmpty()) {
                require(range.first in 0..length) { "Range $range out of bounds for length $length" }
                return
            }
            val start = range.first
            val endExclusive = range.last + 1
            require(start >= 0 && endExclusive <= length && start <= endExclusive) {
                "Range $range out of bounds for length $length"
            }
            val count = endExclusive - start
            val ts = clock()
            // Delete from right to left so character index of remaining items stays `start + offset`
            for (offset in (count - 1) downTo 0) {
                val charIdx = start + offset
                val entityIdx = workingRope.charIndexToEntityIndex(charIdx)
                val entity = workingRope.tree[entityIdx]
                val res = workingState.deleteById(replicaId, entity.id)
                workingState = res.state
                workingRope = workingRope.setEntityDeletedAt(entityIdx, true)
                accumulatedDeltaDeletions = accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
                recordedEntries.add(
                    TextUndoEntry(
                        editType = TextEditType.DELETE,
                        fugueId = entity.id,
                        char = entity.char,
                        index = charIdx,
                        timestamp = ts,
                    ),
                )
            }
        }

        override fun delete(position: Position, count: Int) {
            require(count >= 0) { "Delete count must be non-negative, got $count" }
            val start = workingRope.positionToIndex(position)
            if (count == 0) {
                editorMethodCallCount++
                return
            }
            require(start + count <= length) {
                "Delete count $count at $position (index $start) exceeds length $length"
            }
            delete(start..<(start + count))
        }

        override fun replace(range: IntRange, text: CharSequence) {
            forceAtomicGroup = true
            if (!range.isEmpty()) {
                delete(range)
            } else {
                require(range.first in 0..length) { "Range $range out of bounds for length $length" }
            }
            if (text.isNotEmpty()) {
                insert(range.first, text)
            }
        }

        fun commit() {
            if (recordedEntries.isEmpty()) return
            lamportClock = maxOf(lamportClock, workingState.maxLamport())
            val patch = Patch(
                TextCrdt(
                    baseSequence = accumulatedDeltaBase,
                    deletions = accumulatedDeltaDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, patch)

            val shouldGroupAtomically =
                forceAtomicGroup || editorMethodCallCount > 1 || recordedEntries.size > 1
            if (shouldGroupAtomically) {
                undoManager.transact {
                    for (entry in recordedEntries) {
                        undoManager.record(entry)
                    }
                }
            } else {
                undoManager.record(recordedEntries[0])
            }
        }
    }

    /**
     * Insert a character at visible position [index].
     */
    public fun insertChar(index: Int, char: Char) {
        edit(coalesce = true) {
            insert(index, char.toString())
        }
    }

    /**
     * Insert a text string at visible position [index].
     */
    public fun insertText(index: Int, text: CharSequence) {
        if (text.isEmpty()) return
        edit(coalesce = true) {
            insert(index, text)
        }
    }

    /**
     * Delete the visible character at position [index].
     */
    public fun deleteChar(index: Int) {
        if (index < 0 || index >= length) return
        edit(coalesce = true) {
            delete(index..index)
        }
    }

    /**
     * Delete a contiguous range of visible characters `start until end`.
     */
    public fun deleteRange(start: Int, end: Int) {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s == e) return
        edit(coalesce = false) {
            delete(s..<e)
        }
    }

    /**
     * Undo the most recent local edit group.
     *
     * Inverts only the local peer's deletion marks and updates state and rope in $O(\log N)$ per operation.
     *
     * @return true if an undo group was processed, false otherwise
     */
    override fun undo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.undo { entry ->
            when (entry.editType) {
                TextEditType.INSERT -> {
                    // Invert insert by deleting the character
                    val result = workingState.deleteById(replicaId, entry.fugueId)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(
                        entry.fugueId,
                        workingState.isDeleted(entry.fugueId),
                    )
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                TextEditType.DELETE -> {
                    // Invert delete by undeleting the character
                    val result = workingState.undeleteById(replicaId, entry.fugueId)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(
                        entry.fugueId,
                        workingState.isDeleted(entry.fugueId),
                    )
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
            }
        }

        if (success && modified) {
            val accumulatedPatch = Patch(
                TextCrdt(
                    baseSequence = Fugue.empty(),
                    deletions = accumulatedDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, accumulatedPatch)
        }

        return success
    }

    /**
     * Redo the most recently undone local edit group.
     *
     * Reapplies only the local peer's deletion marks and updates state and rope in $O(\log N)$ per operation.
     *
     * @return true if a redo group was processed, false otherwise
     */
    override fun redo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.redo { entry ->
            when (entry.editType) {
                TextEditType.INSERT -> {
                    // Reapply insert by undeleting the character
                    val result = workingState.undeleteById(replicaId, entry.fugueId)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(
                        entry.fugueId,
                        workingState.isDeleted(entry.fugueId),
                    )
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
                TextEditType.DELETE -> {
                    // Reapply delete by deleting the character
                    val result = workingState.deleteById(replicaId, entry.fugueId)
                    workingState = result.state
                    workingRope = workingRope.setEntityDeleted(
                        entry.fugueId,
                        workingState.isDeleted(entry.fugueId),
                    )
                    accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
                    lamportClock = maxOf(lamportClock, workingState.maxLamport())
                    modified = true
                }
            }
        }

        if (success && modified) {
            val accumulatedPatch = Patch(
                TextCrdt(
                    baseSequence = Fugue.empty(),
                    deletions = accumulatedDeletions,
                ),
            )
            updateLocalState(workingState, workingRope, accumulatedPatch)
        }

        return success
    }

    /**
     * Compact the underlying CRDT sequence when causally stable, rebuilding the rope in $O(N)$ bottom-up.
     */
    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = currentState.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        val newRope = rebuildRope(compacted)
        _stateFlow.value = compacted
        setRopeSnapshot(newRope)
        _mutations.tryEmit(compacted)
        lamportClock = maxOf(lamportClock, currentState.maxLamport())
        return true
    }
}
