package io.github.ptitjes.lava.core.text

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

private data class DocumentSnapshot<S, V>(val state: S, val view: V)

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class ProjectedStateFlow<T, R>(
    private val source: StateFlow<T>,
    private val transform: (T) -> R,
) : StateFlow<R> {
    override val value: R
        get() = transform(source.value)

    override val replayCache: List<R>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        source.map(transform).distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}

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
@OptIn(ExperimentalAtomicApi::class)
public abstract class Document<S : DocumentCrdt<S>, V : DocumentView, E>(
    public val replicaId: ReplicaId,
    initialState: S,
    initialView: V,
    initialLamportClock: Long = 0L,
    protected val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : AutoCloseable {

    private val _snapshotFlow: MutableStateFlow<DocumentSnapshot<S, V>> =
        MutableStateFlow(DocumentSnapshot(initialState, initialView))

    public open val state: StateFlow<S> = ProjectedStateFlow(_snapshotFlow) { it.state }

    public open val currentState: S
        get() = _snapshotFlow.value.state

    public open val view: StateFlow<V> = ProjectedStateFlow(_snapshotFlow) { it.view }

    public open val currentView: V
        get() = _snapshotFlow.value.view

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

    private val _lamportClock = AtomicLong(maxOf(initialLamportClock, initialState.maxLamport()))

    public var lamportClock: Long
        get() = _lamportClock.load()
        protected set(value) {
            _lamportClock.store(value)
        }

    private fun advanceLamportClock(candidate: Long) {
        while (true) {
            val current = _lamportClock.load()
            if (candidate <= current) return
            if (_lamportClock.compareAndSet(current, candidate)) return
        }
    }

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
            val prior = _snapshotFlow.value
            val merged = prior.state.piece(remoteState)
            if (merged == prior.state) return false
            val newView = rebuildView(merged)
            if (_snapshotFlow.compareAndSet(prior, DocumentSnapshot(merged, newView))) {
                advanceLamportClock(merged.maxLamport())
                _mutations.tryEmit(merged)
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
            val prior = _snapshotFlow.value
            val (compacted, patch) = prior.state.compact(stableCut, frontierMax, delivered)
            if (patch == null) return null
            val newView = rebuildView(compacted)
            if (_snapshotFlow.compareAndSet(prior, DocumentSnapshot(compacted, newView))) {
                advanceLamportClock(compacted.maxLamport())
                _mutations.tryEmit(compacted)
                return patch
            }
        }
    }

    /**
     * Helper to record a local mutation: updates state, view, and lamportClock, emits patch, and
     * emits to mutations.
     */
    protected fun updateLocalState(
        newState: S,
        newView: V,
        patch: Patch<S>,
        expectedPrior: S? = null,
    ) {
        var finalState = newState
        while (true) {
            val prior = _snapshotFlow.value
            val candidateState =
                if (expectedPrior != null && prior.state === expectedPrior) {
                    newState
                } else {
                    val merged = prior.state.piece(patch.delta)
                    if (merged == newState) newState else merged
                }
            val candidateView =
                if (candidateState === newState) newView else rebuildView(candidateState)
            if (
                _snapshotFlow.compareAndSet(
                    prior,
                    DocumentSnapshot(candidateState, candidateView),
                )
            ) {
                finalState = candidateState
                break
            }
        }
        advanceLamportClock(finalState.maxLamport())
        _patches.tryEmit(patch)
        _mutations.tryEmit(finalState)
    }
}
