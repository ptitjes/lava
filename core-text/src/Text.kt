package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.internals.BTreeTextRope
import io.github.ptitjes.lava.core.text.internals.DelegatedTextRope
import io.github.ptitjes.lava.core.text.internals.TextEntity
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Stateful editing session for plain-text documents backed by [TextCrdt] and a persistent
 * [TextRope], extending [Document].
 *
 * Manages peer identity, local undo/redo history via
 * [io.github.ptitjes.lava.core.document.UndoManager] with 750ms keystroke coalescing, punctuation
 * boundary breaks, and atomic transaction batching via [edit].
 *
 * Exposes visible character coordinates (`0..length`), 0-based
 * [io.github.ptitjes.lava.core.text.base.Position] `(line, column)`, and line-based
 * [io.github.ptitjes.lava.core.text.base.BlockRange]s via [currentView], while encapsulating
 * [FugueId] in [TextCrdt].
 */
public class Text(
    replicaId: ReplicaId,
    initialState: TextCrdt = TextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) :
    Document<TextCrdt, TextRope<Unit>, TextEditor<Unit>>(
        replicaId = replicaId,
        initialState = initialState,
        initialView = BTreeTextRope.fromFugue(initialState.fugue),
        initialLamportClock = initialLamportClock,
        clock = clock,
    ) {

    public constructor(
        replicaId: String,
        initialState: TextCrdt = TextCrdt.empty(),
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, initialLamportClock)

    override val undoManager: UndoManager<TextUndoEntry, TextEditType> = UndoManager()

    private val currentBTreeRope: BTreeTextRope
        get() = currentView as BTreeTextRope

    override fun rebuildView(newState: TextCrdt): TextRope<Unit> =
        BTreeTextRope.fromFugue(newState.fugue)

    override fun createTransaction(
        forceAtomicGroup: Boolean,
    ): EditorTransaction<*, *, *, TextEditor<Unit>> =
        TextEditorTransaction(
            initialState = currentState,
            initialRope = currentBTreeRope,
            forceAtomicGroup = forceAtomicGroup,
        )

    private inner class TextEditorTransaction(
        private val initialState: TextCrdt,
        initialRope: BTreeTextRope,
        forceAtomicGroup: Boolean,
    ) :
        EditorTransaction<TextCrdt, TextRope<Unit>, TextUndoEntry, TextEditor<Unit>>(
            undoManager = undoManager,
            forceAtomicGroup = forceAtomicGroup,
        ) {
        var workingState: TextCrdt = initialState
        var workingRope: BTreeTextRope = initialRope

        var accumulatedDeltaBase: Fugue<Char> = Fugue.empty()
        var accumulatedDeltaDeletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty()

        override val editor: TextEditor<Unit> = TextEditorImpl()

        override fun applyTransaction() {
            this@Text.updateLocalState(
                newState = workingState,
                newView = workingRope,
                patch =
                    Patch(
                        TextCrdt(
                            baseSequence = accumulatedDeltaBase,
                            deletions = accumulatedDeltaDeletions,
                        ),
                    ),
                expectedPrior = initialState,
            )
        }

        private inner class TextEditorImpl :
            DelegatedTextRope<Unit>({ workingRope }), TextEditor<Unit> {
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

                val idsToDelete = ArrayList<FugueId>(count)
                val undoEntries = ArrayList<TextUndoEntry>(count)

                val startEntityIdx = workingRope.charIndexToEntityIndex(start)
                val endEntityIdx = workingRope.charIndexToEntityIndex(endExclusive - 1)

                var currentVisibleCharIdx = start
                for (entityIdx in startEntityIdx..endEntityIdx) {
                    val entity = workingRope.tree[entityIdx]
                    if (entity.deleted) continue
                    val charIdx = currentVisibleCharIdx++
                    idsToDelete.add(entity.id)
                    undoEntries.add(
                        TextUndoEntry(
                            editType = TextEditType.DELETE,
                            fugueId = entity.id,
                            char = entity.char,
                            index = charIdx,
                            timestamp = ts,
                        ),
                    )
                }

                if (idsToDelete.isNotEmpty()) {
                    val res = workingState.deleteByIds(replicaId, idsToDelete)
                    workingState = res.state
                    accumulatedDeltaDeletions =
                        accumulatedDeltaDeletions.piece(res.patch.delta.deletions)
                    val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size)
                    for (id in idsToDelete) deletionsMap[id] = true
                    workingRope = workingRope.setEntitiesDeleted(deletionsMap)
                    for (i in undoEntries.indices.reversed()) {
                        recordedEntries.add(undoEntries[i])
                    }
                }
            }
        }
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
        val initialState = currentState
        var workingState = initialState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.undoGroup { entries ->
            val (idsToDelete, idsToUndelete) =
                categorizeUndoActions(entries, workingRope.compactPositions)
            val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size + idsToUndelete.size)
            if (idsToDelete.isNotEmpty()) {
                val res = workingState.deleteByIds(replicaId, idsToDelete)
                workingState = res.state
                accumulatedDeletions = accumulatedDeletions.piece(res.patch.delta.deletions)
                for (id in idsToDelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
                modified = true
            }
            if (idsToUndelete.isNotEmpty()) {
                val res = workingState.undeleteByIds(replicaId, idsToUndelete)
                workingState = res.state
                accumulatedDeletions = accumulatedDeletions.piece(res.patch.delta.deletions)
                for (id in idsToUndelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
                modified = true
            }
            if (deletionsMap.isNotEmpty()) {
                workingRope = workingRope.setEntitiesDeleted(deletionsMap)
            }
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
                    TextCrdt(
                        baseSequence = Fugue.empty(),
                        deletions = accumulatedDeletions,
                    ),
                )
            updateLocalState(workingState, workingRope, accumulatedPatch, initialState)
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
        val initialState = currentState
        var workingState = initialState
        var workingRope = currentBTreeRope
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        var modified = false

        val success = undoManager.redoGroup { entries ->
            val (idsToDelete, idsToUndelete) =
                categorizeRedoActions(entries, workingRope.compactPositions)
            val deletionsMap = HashMap<FugueId, Boolean>(idsToDelete.size + idsToUndelete.size)
            if (idsToDelete.isNotEmpty()) {
                val res = workingState.deleteByIds(replicaId, idsToDelete)
                workingState = res.state
                accumulatedDeletions = accumulatedDeletions.piece(res.patch.delta.deletions)
                for (id in idsToDelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
                modified = true
            }
            if (idsToUndelete.isNotEmpty()) {
                val res = workingState.undeleteByIds(replicaId, idsToUndelete)
                workingState = res.state
                accumulatedDeletions = accumulatedDeletions.piece(res.patch.delta.deletions)
                for (id in idsToUndelete) {
                    deletionsMap[id] = workingState.isDeleted(id)
                }
                modified = true
            }
            if (deletionsMap.isNotEmpty()) {
                workingRope = workingRope.setEntitiesDeleted(deletionsMap)
            }
        }

        if (success && modified) {
            val accumulatedPatch =
                Patch(
                    TextCrdt(
                        baseSequence = Fugue.empty(),
                        deletions = accumulatedDeletions,
                    ),
                )
            updateLocalState(workingState, workingRope, accumulatedPatch, initialState)
        }

        return success
    }

    private fun categorizeUndoActions(
        entries: List<TextUndoEntry>,
        compactPositions: Map<FugueId, FugueId>,
    ): Pair<List<FugueId>, List<FugueId>> {
        val firstAction = LinkedHashMap<FugueId, TextEditType>()
        for (entry in entries) {
            if (!firstAction.containsKey(entry.fugueId)) {
                firstAction[entry.fugueId] = entry.editType
            }
        }
        val idsToDelete = ArrayList<FugueId>()
        val idsToUndelete = ArrayList<FugueId>()
        for ((id, editType) in firstAction) {
            if (compactPositions.containsKey(id)) {
                continue
            }
            when (editType) {
                TextEditType.INSERT -> idsToDelete.add(id)
                TextEditType.DELETE -> idsToUndelete.add(id)
            }
        }
        return Pair(idsToDelete, idsToUndelete)
    }

    private fun categorizeRedoActions(
        entries: List<TextUndoEntry>,
        compactPositions: Map<FugueId, FugueId>,
    ): Pair<List<FugueId>, List<FugueId>> {
        val lastAction = LinkedHashMap<FugueId, TextEditType>()
        for (entry in entries) {
            lastAction[entry.fugueId] = entry.editType
        }
        val idsToDelete = ArrayList<FugueId>()
        val idsToUndelete = ArrayList<FugueId>()
        for ((id, editType) in lastAction) {
            if (compactPositions.containsKey(id)) {
                continue
            }
            when (editType) {
                TextEditType.INSERT -> idsToUndelete.add(id)
                TextEditType.DELETE -> idsToDelete.add(id)
            }
        }
        return Pair(idsToDelete, idsToUndelete)
    }
}
