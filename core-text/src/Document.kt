package io.github.ptitjes.lava.core.text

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
 * [DocumentView] snapshot [V], and a transactional editing receiver [E].
 *
 * Provides reactive observable flows:
 * - [state]: continuously updates with the latest document CRDT state [S]
 * - [view]: continuously updates with the latest immutable [DocumentView] snapshot [V]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes transactional editing via [edit] and single-peer undo/redo operations, while
 * encapsulating internal CRDT identifiers.
 */
public abstract class Document<S : DocumentCrdt<S>, V : DocumentView, E>(
    public val replicaId: ReplicaId,
    initialState: S,
    initialView: V,
    initialLamportClock: Long = 0L,
    protected val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : AutoCloseable {

    private val _stateFlow: MutableStateFlow<S> = MutableStateFlow(initialState)
    public open val state: StateFlow<S> = _stateFlow.asStateFlow()

    public open val currentState: S
        get() = _stateFlow.value

    private val _viewFlow: MutableStateFlow<V> = MutableStateFlow(initialView)
    public open val view: StateFlow<V> = _viewFlow.asStateFlow()

    public open val currentView: V
        get() = _viewFlow.value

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

    public fun undoStackDepth(): Int = undoManager.undoStackDepth()

    public fun redoStackDepth(): Int = undoManager.redoStackDepth()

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

    /** Rebuild the view snapshot from a newly merged or compacted CRDT state [newState]. */
    protected abstract fun rebuildView(newState: S): V

    /**
     * Merge a remote state into this document. Rebuilds [view], emits the merged state to
     * [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of the merge
     */
    public open fun piece(remoteState: S): Boolean {
        while (true) {
            val prior = _stateFlow.value
            val merged = prior.piece(remoteState)
            if (merged == prior) return false
            val newView = rebuildView(merged)
            if (_stateFlow.compareAndSet(prior, merged)) {
                _viewFlow.value = newView
                _mutations.tryEmit(merged)
                lamportClock = maxOf(lamportClock, merged.maxLamport())
                return true
            }
        }
    }

    /**
     * Apply a remote delta patch to this document. Rebuilds [view], emits the merged state to
     * [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of applying the patch
     */
    public open fun applyPatch(patch: Patch<S>): Boolean {
        return piece(patch.delta)
    }

    /**
     * Compact the underlying CRDT state when causally stable, rebuilding [view] in $O(N)$
     * bottom-up.
     */
    public open fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Boolean = compactWithPatch(stableCut, frontierMax, delivered) != null

    /**
     * Compact the underlying CRDT state when causally stable, rebuilding [view] in $O(N)$
     * bottom-up, and returning the compaction [Patch] delta if compaction mutated state.
     */
    public open fun compactWithPatch(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Patch<S>? {
        while (true) {
            val prior = _stateFlow.value
            val [compacted, patch] = prior.compact(stableCut, frontierMax, delivered)
            if (patch == null) return null
            val newView = rebuildView(compacted)
            if (_stateFlow.compareAndSet(prior, compacted)) {
                _viewFlow.value = newView
                _mutations.tryEmit(compacted)
                lamportClock = maxOf(lamportClock, compacted.maxLamport())
                return patch
            }
        }
    }

    /**
     * Helper to record a local mutation: updates state, view, and lamportClock, emits patch, and
     * emits to mutations.
     */
    protected fun updateLocalState(newState: S, newView: V, patch: Patch<S>) {
        lamportClock = maxOf(lamportClock, newState.maxLamport())
        _stateFlow.value = newState
        _viewFlow.value = newView
        _patches.tryEmit(patch)
        _mutations.tryEmit(newState)
    }
}
