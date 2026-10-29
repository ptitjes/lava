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
 * Stateful editing session for plain-text documents backed by [TextCrdt],
 * extending [Document].
 *
 * Manages peer identity, local undo/redo history via [UndoManager] with 750ms
 * keystroke coalescing, punctuation boundary breaks, and atomic transaction batching.
 *
 * Exposes visible character coordinates only (`0..length`) with `FugueId` encapsulated
 * in [TextCrdt].
 */
public class Text(
    replicaId: ReplicaId,
    initialState: TextCrdt = TextCrdt.empty(),
    initialLamportClock: Long = 0L,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : Document<TextCrdt>(replicaId, initialState) {

    public constructor(
        replicaId: String,
        initialState: TextCrdt = TextCrdt.empty(),
        initialLamportClock: Long = 0L,
    ) : this(ReplicaId(replicaId), initialState, initialLamportClock)

    public val sequence: Fugue<Char> get() = state.sequence
    public val deletions: ReversibleDeletions<FugueId> get() = state.deletions

    public var lamportClock: Long = initialLamportClock
        private set

    private val undoManager: UndoManager<TextUndoEntry, TextEditType> = UndoManager()

    public fun undoStackDepth(): Int = undoManager.undoStackDepth()
    public fun redoStackDepth(): Int = undoManager.redoStackDepth()

    override fun canUndo(): Boolean = undoManager.canUndo()
    override fun canRedo(): Boolean = undoManager.canRedo()

    override fun flushActiveGroup() {
        undoManager.flushActiveGroup()
    }

    override fun <R> transact(block: () -> R): R = undoManager.transact(block)

    override fun text(): String = state.text()
    override val length: Int get() = state.length

    public fun length(): Int = state.length()
    public fun isEmpty(): Boolean = state.isEmpty()
    public fun isNotEmpty(): Boolean = state.isNotEmpty()
    public fun get(index: Int): Char = state.get(index)

    /**
     * Insert a character at visible position [index].
     */
    public fun insertAt(index: Int, char: Char) {
        val priorState = state
        val result = priorState.insertAt(replicaId, index, char)
        updateLocalState(result.state, result.patch)
        lamportClock = maxOf(lamportClock, result.state.maxLamport())

        undoManager.record(
            TextUndoEntry(
                editType = TextEditType.INSERT,
                fugueId = result.value,
                char = char,
                index = index,
                timestamp = clock(),
            )
        )
    }

    /**
     * Insert a character at visible position [index].
     */
    public fun insertChar(index: Int, char: Char): Unit = insertAt(index, char)

    /**
     * Insert a text string at visible position [index].
     */
    public fun insertText(index: Int, text: CharSequence) {
        if (text.isEmpty()) return
        for (i in text.indices) {
            insertAt(index + i, text[i])
        }
    }

    /**
     * Remove the visible character at position [index].
     */
    public fun removeAt(index: Int) {
        if (index < 0 || index >= length) return
        val ch = state.get(index)
        val charId = state.idAt(index) ?: return
        val priorState = state
        val result = priorState.removeAt(replicaId, index)
        if (result.value == null) return
        updateLocalState(result.state, result.patch)
        lamportClock = maxOf(lamportClock, result.state.maxLamport())

        undoManager.record(
            TextUndoEntry(
                editType = TextEditType.DELETE,
                fugueId = charId,
                char = ch,
                index = index,
                timestamp = clock(),
            )
        )
    }

    /**
     * Remove the visible character at position [index].
     */
    public fun removeChar(index: Int): Unit = removeAt(index)

    /**
     * Delete a contiguous range of visible characters `start until end`.
     */
    public fun deleteRange(start: Int, end: Int) {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s == e) return
        transact {
            for (i in (e - 1) downTo s) {
                removeAt(s)
            }
        }
    }

    /**
     * Undo the most recent local edit group.
     *
     * Inverts only the local peer's deletion marks and updates state.
     *
     * @return true if an undo group was processed, false otherwise
     */
    override fun undo(): Boolean {
        var accumulatedPatch = Patch(TextCrdt.empty())
        var modified = false

        val success = undoManager.undo { entry ->
            when (entry.editType) {
                TextEditType.INSERT -> {
                    // Invert insert by deleting the character
                    val result = state.deleteById(replicaId, entry.fugueId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    lamportClock = maxOf(lamportClock, result.state.maxLamport())
                    modified = true
                }
                TextEditType.DELETE -> {
                    // Invert delete by undeleting the character
                    val result = state.undeleteById(replicaId, entry.fugueId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    lamportClock = maxOf(lamportClock, result.state.maxLamport())
                    modified = true
                }
            }
        }

        if (success && modified) {
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(state)
        }

        return success
    }

    /**
     * Redo the most recently undone local edit group.
     *
     * Reapplies only the local peer's deletion marks and updates state.
     *
     * @return true if a redo group was processed, false otherwise
     */
    override fun redo(): Boolean {
        var accumulatedPatch = Patch(TextCrdt.empty())
        var modified = false

        val success = undoManager.redo { entry ->
            when (entry.editType) {
                TextEditType.INSERT -> {
                    // Reapply insert by undeleting the character
                    val result = state.undeleteById(replicaId, entry.fugueId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    lamportClock = maxOf(lamportClock, result.state.maxLamport())
                    modified = true
                }
                TextEditType.DELETE -> {
                    // Reapply delete by deleting the character
                    val result = state.deleteById(replicaId, entry.fugueId)
                    _stateFlow.value = result.state
                    accumulatedPatch = Patch(accumulatedPatch.delta.piece(result.patch.delta))
                    lamportClock = maxOf(lamportClock, result.state.maxLamport())
                    modified = true
                }
            }
        }

        if (success && modified) {
            _patches.tryEmit(accumulatedPatch)
            _mutations.tryEmit(state)
        }

        return success
    }

    /**
     * Compact the underlying CRDT sequence when causally stable.
     */
    public fun compact(stableCut: VersionVector, frontierMax: VersionVector, delivered: VersionVector): Boolean {
        val (compacted, patch) = state.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        _stateFlow.value = compacted
        _mutations.tryEmit(compacted)
        lamportClock = maxOf(lamportClock, state.maxLamport())
        return true
    }
}
