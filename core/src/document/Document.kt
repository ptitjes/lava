package io.github.ptitjes.lava.core.document

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Base reactive document abstraction managing an underlying [DocumentCrdt] state [S], an immutable
 * [DocumentView] snapshot [R], and a transactional editing receiver [E].
 *
 * Provides reactive observable flows:
 * - [state]: continuously updates with the latest document CRDT state [S]
 * - [rope]: continuously updates with the latest immutable [DocumentView] snapshot [R]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes transactional editing via [edit] and single-peer undo/redo operations, while
 * encapsulating internal CRDT identifiers.
 */
public abstract class Document<S : DocumentCrdt<S>, R : DocumentView, E>(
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

    private var activeTransaction: EditorTransaction<*, *, *, E>? = null

    internal abstract fun createTransaction(
        forceAtomicGroup: Boolean,
    ): EditorTransaction<*, *, *, E>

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
        val [compacted, patch] = currentState.compact(stableCut, frontierMax, delivered)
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
    protected fun updateLocalState(newState: S, newRope: R, patch: Patch<S>) {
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
    internal fun commitTransaction(newState: S, newRope: R, patch: Patch<S>) {
        updateLocalState(newState, newRope, patch)
    }
}
