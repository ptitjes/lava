package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.rope.BTreeBaseTextRope
import io.github.ptitjes.lava.core.crdt.span.SpanId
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
 * [BlockRope] snapshot [R], and a transactional editing receiver [E].
 *
 * Provides reactive observable flows:
 * - [state]: continuously updates with the latest document CRDT state [S]
 * - [rope]: continuously updates with the latest immutable [BlockRope] snapshot [R]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes transactional editing via [edit] and single-peer undo/redo operations, while
 * encapsulating internal CRDT identifiers.
 */
public abstract class Document<S : DocumentCrdt<S>, out R : BlockRope<*>, E>(
    public val replicaId: ReplicaId,
    initialState: S,
    initialRope: R,
    initialLamportClock: Long = 0L,
    protected val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : AutoCloseable {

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

    private var activeTransaction: EditorTransaction<E>? = null

    internal abstract fun createTransaction(
        forceAtomicGroup: Boolean,
    ): EditorTransaction<E>

    public open fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T {
        val existingTx = activeTransaction
        if (existingTx != null) {
            if (!coalesce) {
                existingTx.forceAtomicGroup = true
            }
            return existingTx.editor.block()
        }

        val tx = createTransaction(forceAtomicGroup = !coalesce)
        activeTransaction = tx
        return try {
            val result = tx.editor.block()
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
    internal fun commitTransactionRope(newState: S, newRope: BlockRope<*>, patch: Patch<S>) {
        updateLocalState(newState, newRope as R, patch)
    }
}

/** Transactional lifecycle coordinator for document edits. */
internal interface EditorTransaction<out E> {
    val editor: E
    var forceAtomicGroup: Boolean

    fun commit()
}

/** A [BlockRope] view that dynamically forwards queries to a delegate provider. */
internal open class DynamicBlockRope<Block>(
    private val ropeProvider: () -> BlockRope<Block>,
) : BlockRope<Block> {
    override val length: Int
        get() = ropeProvider().length

    override val lineCount: Int
        get() = ropeProvider().lineCount

    override val blockCount: Int
        get() = ropeProvider().blockCount

    override fun text(range: IntRange): String = ropeProvider().text(range)

    override fun indexToPosition(index: Int): Position = ropeProvider().indexToPosition(index)

    override fun positionToIndex(position: Position): Int = ropeProvider().positionToIndex(position)

    override fun lineRange(line: Int): IntRange = ropeProvider().lineRange(line)

    override val blocks: List<BlockRange<Block>>
        get() = ropeProvider().blocks

    override val blockIds: Set<BlockId>
        get() = ropeProvider().blockIds

    override fun blockByIndex(blockIndex: Int): BlockRange<Block> =
        ropeProvider().blockByIndex(blockIndex)

    override fun blockAt(index: Int): BlockRange<Block> = ropeProvider().blockAt(index)

    override fun blockById(blockId: BlockId): BlockRange<Block>? = ropeProvider().blockById(blockId)

    override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor =
        ropeProvider().caretAnchorAt(index, bias)

    override fun resolveCaretAnchor(anchor: CaretAnchor): Int =
        ropeProvider().resolveCaretAnchor(anchor)

    override fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? =
        ropeProvider().resolveCaretAnchorOrNull(anchor)

    override fun get(index: Int): Char = ropeProvider()[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        ropeProvider().subSequence(startIndex, endIndex)
}

/** A [RichTextRope] view that dynamically forwards queries to a delegate provider. */
internal open class DynamicRichTextRope<Block, Span>(
    private val ropeProvider: () -> RichTextRope<Block, Span>,
) : DynamicBlockRope<Block>(ropeProvider), RichTextRope<Block, Span> {
    override val spans: List<RichSpanRange<Span>>
        get() = ropeProvider().spans

    override fun spanById(spanId: SpanId): RichSpanRange<Span>? = ropeProvider().spanById(spanId)

    override fun spansAt(index: Int): List<RichSpanRange<Span>> = ropeProvider().spansAt(index)

    override fun spansIn(range: IntRange): List<RichSpanRange<Span>> = ropeProvider().spansIn(range)
}

/** Shared transactional editing coordinator for [Text] and [RichText]. */
internal abstract class BaseEditorTransaction<
    S : DocumentCrdt<S>,
    Block,
    B : BTreeBaseTextRope<*, *, Block, *>,
    U : UndoOperation<K>,
    K,
    E,
>(
    private val document: Document<S, *, *>,
    private val undoManager: UndoManager<U, K>,
    var workingState: S,
    var workingRope: B,
    override var forceAtomicGroup: Boolean,
) : EditorTransaction<E> {
    val recordedEntries: ArrayList<U> = ArrayList()
    var editorMethodCallCount: Int = 0

    protected abstract fun buildPatch(): Patch<S>

    protected open fun shouldForceAtomicGroupForEntries(): Boolean = false

    override fun commit() {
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
