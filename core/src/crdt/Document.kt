package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.rope.BTreeBaseTextRope
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Common CRDT state contract for documents managed by [Document], [DocumentReplicator], and
 * [DocumentGcCoordinator].
 */
public interface DocumentCrdt<S : DocumentCrdt<S>> : Quilted<S> {
    /** Maximum Lamport clock observed across all operations in this CRDT state. */
    public fun maxLamport(): Long

    /**
     * Causally compact tombstoned operations and attributes when acknowledged across [stableCut].
     */
    public fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<S, Patch<S>?>
}

/**
 * Base reactive document abstraction managing an underlying [DocumentCrdt] state [S], an immutable
 * [TextRope] snapshot [R], and a transactional editing receiver [E].
 *
 * Provides reactive observable flows:
 * - [state]: continuously updates with the latest document CRDT state [S]
 * - [rope]: continuously updates with the latest immutable [TextRope] snapshot [R]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes transactional editing via [edit] and single-peer undo/redo operations, while
 * encapsulating internal CRDT identifiers.
 */
public abstract class Document<S : DocumentCrdt<S>, out R : TextRope, E>(
    public val replicaId: ReplicaId,
    initialState: S,
    initialRope: R,
    initialLamportClock: Long = 0L,
    protected val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : TextRope, AutoCloseable, CharSequence {

    private val _stateFlow: MutableStateFlow<S> = MutableStateFlow(initialState)
    public open val state: StateFlow<S> = _stateFlow.asStateFlow()

    public open val currentState: S
        get() = _stateFlow.value

    private val _ropeFlow: MutableStateFlow<@UnsafeVariance R> = MutableStateFlow(initialRope)
    public open val rope: StateFlow<R> = _ropeFlow.asStateFlow()

    public open val currentRope: R
        get() = _ropeFlow.value

    private val _patches: MutableSharedFlow<Patch<S>> =
        MutableSharedFlow(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    public open val patches: SharedFlow<Patch<S>> = _patches.asSharedFlow()

    private val _mutations: MutableSharedFlow<S> =
        MutableSharedFlow(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    public open val mutations: SharedFlow<S> = _mutations.asSharedFlow()

    public var lamportClock: Long = maxOf(initialLamportClock, initialState.maxLamport())
        protected set

    internal abstract val undoManager: UndoManager<*, *>

    private var activeTransaction: BaseEditorTransaction<S, *, *, *>? = null

    public open fun text(): String = currentRope.text()

    override fun text(range: IntRange): String = currentRope.text(range)

    override val length: Int
        get() = currentRope.length

    override val lineCount: Int
        get() = currentRope.lineCount

    override val blockCount: Int
        get() = currentRope.blockCount

    public fun isEmpty(): Boolean = currentRope.length == 0

    public fun isNotEmpty(): Boolean = currentRope.length > 0

    override operator fun get(index: Int): Char = currentRope[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        currentRope.subSequence(startIndex, endIndex)

    override fun indexToPosition(index: Int): Position = currentRope.indexToPosition(index)

    override fun positionToIndex(position: Position): Int = currentRope.positionToIndex(position)

    override fun lineRange(line: Int): IntRange = currentRope.lineRange(line)

    override val blocks: List<BlockRange>
        get() = currentRope.blocks

    override val blockIds: Set<BlockId>
        get() = currentRope.blockIds

    override fun blockByIndex(blockIndex: Int): BlockRange = currentRope.blockByIndex(blockIndex)

    override fun blockAt(index: Int): BlockRange = currentRope.blockAt(index)

    override fun blockAt(position: Position): BlockRange = currentRope.blockAt(position)

    override fun blockById(blockId: BlockId): BlockRange? = currentRope.blockById(blockId)

    override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
        currentRope.caretAnchorAt(index, bias)

    override fun resolveCaretAnchor(anchor: CaretAnchor): Int =
        currentRope.resolveCaretAnchor(anchor)

    override fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? =
        currentRope.resolveCaretAnchorOrNull(anchor)

    internal abstract fun createTransaction(
        forceAtomicGroup: Boolean,
    ): BaseEditorTransaction<S, *, *, *>

    @Suppress("UNCHECKED_CAST")
    public open fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T {
        val existingTx = activeTransaction
        if (existingTx != null) {
            if (!coalesce) {
                existingTx.forceAtomicGroup = true
            }
            return (existingTx as E).block()
        }

        val tx = createTransaction(forceAtomicGroup = !coalesce)
        activeTransaction = tx
        return try {
            val result = (tx as E).block()
            tx.commit()
            result
        } finally {
            activeTransaction = null
        }
    }

    internal fun undoStackDepth(): Int = undoManager.undoStackDepth()

    internal fun redoStackDepth(): Int = undoManager.redoStackDepth()

    public open fun canUndo(): Boolean = undoManager.canUndo()

    public open fun canRedo(): Boolean = undoManager.canRedo()

    public abstract fun undo(): Boolean

    public abstract fun redo(): Boolean

    public open fun flushActiveGroup() {
        undoManager.flushActiveGroup()
    }

    public open fun beginAtomicGroup() {
        undoManager.beginAtomicGroup()
    }

    public open fun endAtomicGroup() {
        undoManager.endAtomicGroup()
    }

    public open fun <T> transact(block: () -> T): T = undoManager.transact(block)

    override fun close() {
        flushActiveGroup()
    }

    /** Rebuild the rope snapshot from a newly merged or compacted CRDT state [newState]. */
    protected abstract fun rebuildRope(newState: S): @UnsafeVariance R

    /**
     * Merge a remote state into this document. Rebuilds [rope], emits the merged state to
     * [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of the merge
     */
    public open fun piece(remoteState: S): Boolean {
        val prior = currentState
        val merged = prior.piece(remoteState)
        if (merged != prior) {
            val newRope = rebuildRope(merged)
            _stateFlow.value = merged
            _ropeFlow.value = newRope
            _mutations.tryEmit(merged)
            lamportClock = maxOf(lamportClock, merged.maxLamport())
            return true
        }
        return false
    }

    /**
     * Apply a remote delta patch to this document. Rebuilds [rope], emits the merged state to
     * [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of applying the patch
     */
    public open fun applyPatch(patch: Patch<S>): Boolean {
        return piece(patch.delta)
    }

    /**
     * Compact the underlying CRDT state when causally stable, rebuilding [rope] in $O(N)$
     * bottom-up.
     */
    public open fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean {
        val (compacted, patch) = currentState.compact(stableCut, frontierMax, delivered)
        if (patch == null) return false
        val newRope = rebuildRope(compacted)
        _stateFlow.value = compacted
        _ropeFlow.value = newRope
        _mutations.tryEmit(compacted)
        lamportClock = maxOf(lamportClock, compacted.maxLamport())
        return true
    }

    /**
     * Helper to record a local mutation: updates state, rope, and lamportClock, emits patch, and
     * emits to mutations.
     */
    protected fun updateLocalState(newState: S, newRope: @UnsafeVariance R, patch: Patch<S>) {
        lamportClock = maxOf(lamportClock, newState.maxLamport())
        _stateFlow.value = newState
        _ropeFlow.value = newRope
        _patches.tryEmit(patch)
        _mutations.tryEmit(newState)
    }

    /** Helper to record a local mutation while rebuilding the rope from [newState]. */
    protected fun updateLocalState(newState: S, patch: Patch<S>) {
        updateLocalState(newState, rebuildRope(newState), patch)
    }

    @Suppress("UNCHECKED_CAST")
    internal fun commitTransactionRope(newState: S, newRope: TextRope, patch: Patch<S>) {
        updateLocalState(newState, newRope as R, patch)
    }
}

/** Shared transactional editing receiver implementation for [Text] and [RichText]. */
internal abstract class BaseEditorTransaction<
    S : DocumentCrdt<S>,
    B : BTreeBaseTextRope<*, *, *, *>,
    U : UndoOperation<K>,
    K,
>(
    private val document: Document<S, *, *>,
    private val undoManager: UndoManager<U, K>,
    var workingState: S,
    var workingRope: B,
    var forceAtomicGroup: Boolean,
) : TextRope, CharSequence {
    val recordedEntries: ArrayList<U> = ArrayList()
    var editorMethodCallCount: Int = 0

    override val length: Int
        get() = workingRope.length

    override val lineCount: Int
        get() = workingRope.lineCount

    override val blockCount: Int
        get() = workingRope.blockCount

    override fun text(range: IntRange): String = workingRope.text(range)

    override fun indexToPosition(index: Int): Position = workingRope.indexToPosition(index)

    override fun positionToIndex(position: Position): Int = workingRope.positionToIndex(position)

    override fun lineRange(line: Int): IntRange = workingRope.lineRange(line)

    override val blocks: List<BlockRange>
        get() = workingRope.blocks

    override val blockIds: Set<BlockId>
        get() = workingRope.blockIds

    override fun blockByIndex(blockIndex: Int): BlockRange = workingRope.blockByIndex(blockIndex)

    override fun blockAt(index: Int): BlockRange = workingRope.blockAt(index)

    override fun blockAt(position: Position): BlockRange = workingRope.blockAt(position)

    override fun blockById(blockId: BlockId): BlockRange? = workingRope.blockById(blockId)

    override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
        workingRope.caretAnchorAt(index, bias)

    override fun resolveCaretAnchor(anchor: CaretAnchor): Int =
        workingRope.resolveCaretAnchor(anchor)

    override fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? =
        workingRope.resolveCaretAnchorOrNull(anchor)

    override fun get(index: Int): Char = workingRope[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        workingRope.subSequence(startIndex, endIndex)

    protected fun deleteAtPosition(
        position: Position,
        count: Int,
        deleteRange: (IntRange) -> Unit,
    ) {
        require(count >= 0) { "Delete count must be non-negative, got $count" }
        val start = workingRope.positionToIndex(position)
        if (count == 0) {
            editorMethodCallCount++
            return
        }
        require(start + count <= length) {
            "Delete count $count at $position (index $start) exceeds length $length"
        }
        deleteRange(start..<(start + count))
    }

    protected fun replaceRange(
        range: IntRange,
        text: CharSequence,
        deleteRange: (IntRange) -> Unit,
        insertAt: (Int, CharSequence) -> Unit,
    ) {
        forceAtomicGroup = true
        if (!range.isEmpty()) {
            deleteRange(range)
        } else {
            require(range.first in 0..length) { "Range $range out of bounds for length $length" }
        }
        if (text.isNotEmpty()) {
            insertAt(range.first, text)
        }
    }

    protected abstract fun buildPatch(): Patch<S>

    protected open fun shouldForceAtomicGroupForEntries(): Boolean = false

    fun commit() {
        if (recordedEntries.isEmpty()) return
        document.commitTransactionRope(workingState, workingRope, buildPatch())
        val shouldGroupAtomically =
            forceAtomicGroup ||
                editorMethodCallCount > 1 ||
                recordedEntries.size > 1 ||
                shouldForceAtomicGroupForEntries()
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
