package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.rope.BTreeTextRope
import io.github.ptitjes.lava.core.crdt.rope.TextEntity
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId

/** Type of local edit operation performed in a [Text] editing session. */
internal enum class TextEditType {
    INSERT,
    DELETE,
}

internal data class TextUndoEntry(
    val editType: TextEditType,
    val fugueId: FugueId,
    val char: Char,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<TextEditType> {
    override val kind: TextEditType
        get() = editType

    override val text: String
        get() = char.toString()
}

/**
 * Stateful editing session for plain-text documents backed by [TextCrdt] and a persistent
 * [TextRope], extending [Document].
 *
 * Manages peer identity, local undo/redo history via [UndoManager] with 750ms keystroke coalescing,
 * punctuation boundary breaks, and atomic transaction batching via [edit].
 *
 * Exposes visible character coordinates (`0..length`), 0-based [Position] `(line, column)`, and
 * line-based [BlockRange]s via [currentRope], while encapsulating [FugueId] in [TextCrdt].
 */
public class Text(
    replicaId: ReplicaId,
    initialState: TextCrdt = TextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) :
    Document<TextCrdt, TextRope, TextEditor>(
        replicaId = replicaId,
        initialState = initialState,
        initialRope = BTreeTextRope.fromFugue(initialState.fugue),
        initialLamportClock = initialLamportClock,
        clock = clock,
    ),
    TextRope {

    public constructor(
        replicaId: String,
        initialState: TextCrdt = TextCrdt.empty(),
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, initialLamportClock)

    public val baseSequence: Fugue<Char>
        get() = currentState.baseSequence

    public val deletions: ReversibleDeletions<FugueId>
        get() = currentState.deletions

    override val undoManager: UndoManager<TextUndoEntry, TextEditType> = UndoManager()

    private val currentBTreeRope: BTreeTextRope
        get() = currentRope as BTreeTextRope

    override fun rebuildRope(newState: TextCrdt): TextRope = BTreeTextRope.fromFugue(newState.fugue)

    override fun createTransaction(
        forceAtomicGroup: Boolean,
    ): BaseEditorTransaction<TextCrdt, *, *, *> =
        TextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = forceAtomicGroup,
        )

    private inner class TextEditorTransaction(
        initialState: TextCrdt,
        initialRope: BTreeTextRope,
        forceAtomicGroup: Boolean,
    ) :
        BaseEditorTransaction<TextCrdt, BTreeTextRope, TextUndoEntry, TextEditType>(
            document = this@Text,
            undoManager = undoManager,
            workingState = initialState,
            workingRope = initialRope,
            forceAtomicGroup = forceAtomicGroup,
        ),
        TextEditor {
        var accumulatedDeltaBase: Fugue<Char> = Fugue.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()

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
                workingRope =
                    workingRope.insertEntity(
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
            insert(workingRope.positionToIndex(position), text)
        }

        override fun delete(range: IntRange) {
            editorMethodCallCount++
            if (range.isEmpty()) {
                require(range.first in 0..length) {
                    "Range $range out of bounds for length $length"
                }
                return
            }
            val start = range.first
            val endExclusive = range.last + 1
            require(start >= 0 && endExclusive <= length && start <= endExclusive) {
                "Range $range out of bounds for length $length"
            }
            val count = endExclusive - start
            val ts = clock()
            // Delete from right to left so character index of remaining items stays `start +
            // offset`
            for (offset in (count - 1) downTo 0) {
                val charIdx = start + offset
                val entityIdx = workingRope.charIndexToEntityIndex(charIdx)
                val entity = workingRope.tree[entityIdx]
                val res = workingState.deleteById(replicaId, entity.id)
                workingState = res.state
                workingRope = workingRope.setEntityDeletedAt(entityIdx, true)
                accumulatedDeltaDeletions =
                    accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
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
            deleteAtPosition(position, count) { delete(it) }
        }

        override fun replace(range: IntRange, text: CharSequence) {
            replaceRange(range, text, ::delete, ::insert)
        }

        override fun buildPatch(): Patch<TextCrdt> =
            Patch(
                TextCrdt(
                    baseSequence = accumulatedDeltaBase,
                    deletions = accumulatedDeltaDeletions,
                ),
            )
    }

    /**
     * Undo the most recent local edit group.
     *
     * Inverts only the local peer's deletion marks and updates state and rope in $O(\log N)$ per
     * operation.
     *
     * @return true if an undo group was processed, false otherwise
     */
    override fun undo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.undo { entry ->
            val result =
                when (entry.editType) {
                    TextEditType.INSERT -> workingState.deleteById(replicaId, entry.fugueId)
                    TextEditType.DELETE -> workingState.undeleteById(replicaId, entry.fugueId)
                }
            workingState = result.state
            workingRope =
                workingRope.setEntityDeleted(
                    entry.fugueId,
                    workingState.isDeleted(entry.fugueId),
                )
            accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
            modified = true
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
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
     * Reapplies only the local peer's deletion marks and updates state and rope in $O(\log N)$ per
     * operation.
     *
     * @return true if a redo group was processed, false otherwise
     */
    override fun redo(): Boolean {
        var workingState = currentState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.redo { entry ->
            val result =
                when (entry.editType) {
                    TextEditType.INSERT -> workingState.undeleteById(replicaId, entry.fugueId)
                    TextEditType.DELETE -> workingState.deleteById(replicaId, entry.fugueId)
                }
            workingState = result.state
            workingRope =
                workingRope.setEntityDeleted(
                    entry.fugueId,
                    workingState.isDeleted(entry.fugueId),
                )
            accumulatedDeletions = accumulatedDeletions.piece(result.patch.delta.deletions)
            modified = true
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
                    TextCrdt(
                        baseSequence = Fugue.empty(),
                        deletions = accumulatedDeletions,
                    ),
                )
            updateLocalState(workingState, workingRope, accumulatedPatch)
        }

        return success
    }
}
